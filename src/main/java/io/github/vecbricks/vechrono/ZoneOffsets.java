/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.Instant;
import java.time.zone.ZoneRules;
import jdk.incubator.vector.LongVector;

/**
 * How one call finds the offsets of its instants: it looks at the zone and at the range of the
 * instants once, and takes the first {@link Form} that serves them. A thread has one, in its {@link
 * Rows.Workspace}, and a call allocates nothing where the zone is the last one's and is served.
 */
final class ZoneOffsets {

  private static final boolean NINE_CHANGES = Faults.is("offsets.nineChanges");
  private static final boolean TABLE_UNCOVERED = Faults.is("offsets.tableUncovered");
  private static final boolean FAR_UNSEARCHED = Faults.is("offsets.farUnsearched");
  private static final boolean FIRST_BITMAP = Faults.is("offsets.firstBitmap");
  private static final boolean FEW_NEAR_UNWRITTEN = Faults.is("offsets.fewNearUnwritten");
  private static final boolean ZONE_KEPT = Faults.is("offsets.zoneKept");

  private static final int MOST_CHANGES = NINE_CHANGES ? ZoneSteps.MOST + 1 : ZoneSteps.MOST;

  /** The rows that {@link Form#BLOCKS} does at a time, a whole number of vectors and of 64. */
  static final int BLOCK = 1024;

  /**
   * A block that goes past the table's years takes a loop over vectors only where at least one row
   * in this many is a valid row inside them: the loop and the passes before it run over every row,
   * and save the searches of those rows alone. In {@code
   * bench/results/array-types-release-*-2026-12-26.txt} the search of a value costs from about 6
   * to 9 times what the table's loop does.
   */
  static final int NEAR_SHARE = 4;

  /** A shorter block that goes past the table's years is searched for whole. */
  static final int SHORTEST_LOOP = 32;

  /** The ways to find an offset, the fastest first. */
  enum Form {
    /** {@link ZoneSteps}, for a range with at most 8 changes. */
    STEPS,
    /** {@link ZoneTable}, for a range inside 1900 to 2100, if the zone has one. */
    TABLE,
    /**
     * A block of rows at a time, for a range that goes past 1900 to 2100 and meets it, if the zone
     * has a table: the rows inside the years by the steps or the table, the others a row at a time.
     */
    BLOCKS,
    /** A row at a time, for the rest. */
    ROWS
  }

  private ZoneRules rules;
  private ZoneData zone;
  private Form form;
  private ZoneTable table;
  private final ZoneSteps steps = new ZoneSteps();
  private final long[] args = new long[ZoneSteps.NUMBERS];
  private final int[] scratch = new int[2 * Rows.LANES];
  /** What {@link Form#BLOCKS} works in, made by the first call that takes it. */
  private Blocks blocks;

  /** A copy of one block of a call, whose arrays may be those of its result, and its results. */
  private static final class Blocks {
    final long[] second = new long[BLOCK];
    final long[] result = new long[BLOCK];
    final long[] nano = new long[BLOCK];
    final long[] valid = new long[BLOCK / Long.SIZE];
    /** The valid rows of the block that are outside the table's years. */
    final int[] far = new int[BLOCK];
    /** The number of those inside them, where there are some outside. */
    int near;
  }

  /** The entry of {@code of}, which the thread keeps until it asks for another. */
  ZoneData zone(ZoneRules of) {
    if (rules == null || of != rules && !of.equals(rules) && !ZONE_KEPT) {
      zone = Zones.of(of);
      rules = of;
    }
    return zone;
  }

  /** Prepares for the instants from {@code least} to {@code greatest}, which are not crossed. */
  void choose(ZoneRules of, long least, long greatest) {
    zone(of);
    int changes = zone.served() ? zone.changes(least, greatest) : ZoneData.MANY;
    if (changes <= MOST_CHANGES) {
      steps.fill(zone, least, greatest, ZoneSteps.stepsFor(changes), args);
      form = Form.STEPS;
    } else if (zone.served() && (ZoneTable.coversSeconds(least, greatest) || TABLE_UNCOVERED)
        && ZoneTable.has(zone)) {
      table = ZoneTable.of(zone);
      form = Form.TABLE;
    } else if (zone.served() && ZoneTable.meetsSeconds(least, greatest) && ZoneTable.has(zone)) {
      form = Form.BLOCKS;
    } else {
      form = Form.ROWS;
    }
  }

  /** The form of the last call. */
  Form form() {
    return form;
  }

  /** Writes the local time of each valid row of {@code second}, and every nanosecond as it is. */
  void toLocal(long[] second, long[] nano, long[] valid, long[] toSecond, long[] toNano,
      Rows.Workspace w) {
    if (form == Form.STEPS || form == Form.TABLE) {
      vectors(second, nano, toSecond, toNano, second.length, w);
      return;
    }
    if (form == Form.BLOCKS) {
      blocks(second, valid, toSecond, w);
    } else {
      rows(second, valid, toSecond, second.length);
    }
    Rows.copy(nano, toNano);
  }

  /** The loop over vectors of the steps or the table, whichever the form is. */
  private void vectors(long[] second, long[] nano, long[] toSecond, long[] toNano, int rows,
      Rows.Workspace w) {
    w.start(second, nano, null, toSecond, toNano, rows);
    for (boolean more = true; more; more = w.again()) {
      if (form == Form.STEPS) {
        Loops.bySteps(w.words[0], w.words[1], steps, w.words[3], w.words[4], w.end);
      } else {
        Loops.byTable(w.words[0], w.words[1], table, scratch, w.words[3], w.words[4], w.end);
      }
    }
  }

  /** A search for each valid row of the first {@code rows}, each read before it is written. */
  private void rows(long[] second, long[] valid, long[] toSecond, int rows) {
    for (int i = 0; i < rows; i++) {
      if (Rows.isValid(valid, i)) {
        toSecond[i] = second[i] + secondsAt(second[i]);
      }
    }
  }

  private void blocks(long[] second, long[] valid, long[] toSecond, Rows.Workspace w) {
    if (blocks == null) {
      blocks = new Blocks();
    }
    int rows;
    // Not by BLOCK, which would take from past the greatest int near the end of a longest array.
    for (int from = 0; from < second.length; from += rows) {
      rows = Math.min(BLOCK, second.length - from);
      block(from, rows, second, valid, toSecond, blocks, w);
    }
    form = Form.BLOCKS;
  }

  /**
   * The rows of one block. Its valid rows inside 1900 to 2100 take the steps or the table, as their
   * own range says. The loop runs over every row, so the valid rows outside those years are then
   * searched for, from the copy of the block, which the loop does not write even where the result
   * shares the input's array. A block that goes past those years is searched for whole, from the
   * copy too, where it is short or few of its rows are valid rows inside them ({@link #NEAR_SHARE}).
   */
  private void block(int from, int rows, long[] second, long[] valid, long[] toSecond, Blocks b,
      Rows.Workspace w) {
    long[] in = b.second;
    System.arraycopy(second, from, in, 0, rows);
    long[] live = null;
    if (valid != null) {
      live = b.valid;
      System.arraycopy(valid, FIRST_BITMAP ? 0 : from / Long.SIZE, live, 0, Rows.words(rows));
    }
    Rows.range(in, live, null, rows, w);
    long least = w.least;
    long greatest = w.greatest;
    if (least > greatest) {
      return;
    }
    if (!ZoneTable.meetsSeconds(least, greatest)) {
      searched(in, live, b.result, rows, from, toSecond);
      return;
    }
    int far = 0;
    if (!ZoneTable.coversSeconds(least, greatest)) {
      far = split(in, live, rows, b, w);
      if (rows < SHORTEST_LOOP || b.near * NEAR_SHARE < rows) {
        if (!FEW_NEAR_UNWRITTEN) {
          searched(in, live, b.result, rows, from, toSecond);
        }
        return;
      }
      least = w.least;
      greatest = w.greatest;
    }
    choose(rules, least, greatest);
    vectors(in, b.nano, b.result, b.nano, rows, w);
    for (int k = 0; k < far && !FAR_UNSEARCHED; k++) {
      int i = b.far[k];
      b.result[i] = in[i] + secondsAt(in[i]);
    }
    System.arraycopy(b.result, 0, toSecond, from, rows);
  }

  /**
   * Writes the valid rows outside 1900 to 2100 into {@code b.far} and returns their number, leaves
   * the number of the others in {@code b.near}, and their range in {@code w}, crossed if there is
   * none.
   */
  private static int split(long[] in, long[] live, int rows, Blocks b, Rows.Workspace w) {
    long least = Long.MAX_VALUE;
    long greatest = Long.MIN_VALUE;
    int near = 0;
    int far = 0;
    for (int i = 0; i < rows; i++) {
      if (Rows.isValid(live, i)) {
        long s = in[i];
        if (ZoneTable.coversSeconds(s, s)) {
          least = Math.min(least, s);
          greatest = Math.max(greatest, s);
          near++;
        } else {
          b.far[far++] = i;
        }
      }
    }
    b.near = near;
    w.least = least;
    w.greatest = greatest;
    return far;
  }

  /** All of a block searched for, read from its copy. */
  private void searched(
      long[] in, long[] live, long[] result, int rows, int from, long[] toSecond) {
    rows(in, live, result, rows);
    System.arraycopy(result, 0, toSecond, from, rows);
  }

  /** An entry that is served equals the rules, and asking it makes no {@code Instant}. */
  private int secondsAt(long second) {
    return zone.served() ? zone.offsetSecondsAt(second)
        : rules.getOffset(Instant.ofEpochSecond(second)).getTotalSeconds();
  }

  /** The loops over whole vectors, as in {@link InstantVector}. */
  @SuppressWarnings("serial")
  private static final class Loops extends NotInlined {

    static void bySteps(long[] second, long[] nano, ZoneSteps steps,
        long[] toSecond, long[] toNano, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        LongVector n = LongVector.fromArray(Rows.SPECIES, nano, i);
        LongVector local = VChrono.toLocal(LongVector.fromArray(Rows.SPECIES, second, i), steps);
        local.intoArray(toSecond, i);
        n.intoArray(toNano, i);
      }
    }

    static void byTable(long[] second, long[] nano, ZoneTable table, int[] scratch,
        long[] toSecond, long[] toNano, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        LongVector n = LongVector.fromArray(Rows.SPECIES, nano, i);
        LongVector local =
            VChrono.toLocal(LongVector.fromArray(Rows.SPECIES, second, i), table, scratch);
        local.intoArray(toSecond, i);
        n.intoArray(toNano, i);
      }
    }
  }
}

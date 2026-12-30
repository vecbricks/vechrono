/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import io.github.vecbricks.vechrono.ZoneOffsets.Form;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import jdk.incubator.vector.LongVector;

/**
 * How one call puts its local times in a zone, as {@link ZoneOffsets} does for instants: by the
 * steps, for a range that meets at most 8 changes; by the table, for a range inside 1900 to 2100,
 * if the zone has one; by blocks, for a range that also goes past those years; and else a row at a
 * time.
 */
final class ZoneInstants {

  private static final boolean NINE_CHANGES = Faults.is("instants.nineChanges");
  private static final boolean CLOSE_BY_STEPS = Faults.is("instants.closeBySteps");
  private static final boolean PREFERRED_IN_GAP = Faults.is("instants.preferredInGap");

  private static final boolean TABLE_UNCOVERED = Faults.is("instants.tableUncovered");
  private static final boolean FAR_UNSEARCHED = Faults.is("instants.farUnsearched");

  private static final int MOST_CHANGES = NINE_CHANGES ? ZoneSteps.MOST + 1 : ZoneSteps.MOST;

  /** The longest gap there can be, in seconds. */
  private static final long LONGEST_GAP =
      ZoneOffset.MAX.getTotalSeconds() - ZoneOffset.MIN.getTotalSeconds();

  /** The rows that {@link #ofLocal} by steps and {@link #blocks} do at a time, whole vectors. */
  static final int BLOCK = 256;

  private ZoneRules rules;
  private ZoneData zone;
  private Form form;
  private LocalTable table;
  private final int[] scratch = new int[2 * Rows.LANES];
  private final LocalSteps steps = new LocalSteps();
  /** The steps of {@link #ofLocal} for the later offset of an overlap. */
  private final LocalSteps laterSteps = new LocalSteps();
  private final long[] args = new long[LocalSteps.NUMBERS];
  private final long[] widest = new long[LocalSteps.WIDEST];

  // A block of rows, whose inputs may all be the arrays of its result.
  private final long[] local = new long[BLOCK];
  private final long[] earlier = new long[BLOCK];
  private final long[] later = new long[BLOCK];
  private final long[] wanted = new long[BLOCK];
  private final long[] offset = new long[BLOCK];
  private final long[] unused = new long[BLOCK];

  /**
   * Prepares for the local times from {@code least} to {@code greatest}, which are not crossed.
   *
   * @param entry the entry of {@code of}
   * @param preferred whether for {@link #ofLocal}, and not for {@link #atZone}
   */
  void choose(
      ZoneData entry, ZoneRules of, boolean preferred, long least, long greatest) {
    zone = entry;
    rules = of;
    int changes = zone.served() ? zone.localChanges(least, greatest) : ZoneData.MANY;
    if (changes <= MOST_CHANGES) {
      int count = ZoneSteps.stepsFor(changes);
      steps.fill(zone, Resolve.GAP_END, least, greatest, count, args, widest);
      if (preferred) {
        laterSteps.fill(zone, Resolve.LATER, least, greatest, count, args, widest);
      }
      form = Form.STEPS;
    } else {
      form = pastTheSteps(least, greatest);
    }
  }

  /** The form for more changes than the steps hold. */
  private Form pastTheSteps(long least, long greatest) {
    if (!zone.served() || !ZoneTable.meetsSeconds(least, greatest)) {
      return Form.ROWS;
    }
    table = zone.localTable();
    boolean covered = ZoneTable.coversSeconds(least, greatest) || TABLE_UNCOVERED;
    return !table.complete ? Form.ROWS : covered ? Form.TABLE : Form.BLOCKS;
  }

  /**
   * Prepares to give the local times of date-times the offset of {@code rule}, {@code EARLIER} or
   * {@code LATER}, in an overlap.
   *
   * <p>A gap may have moved a date-time past the start of the next change, if that is nearer than
   * the gap is long. It then holds an offset that its local time does not have, and {@code
   * java.time} keeps it, so such a zone takes the rows. No zone of tzdb is known to.
   */
  void chooseAtOverlap(ZoneData entry, ZoneRules of, Resolve rule, long least, long greatest) {
    zone = entry;
    rules = of;
    boolean apart = zone.served()
        && (zone.check().closestWindowsSeconds() >= LONGEST_GAP || CLOSE_BY_STEPS);
    int changes = apart ? zone.localChanges(least, greatest) : ZoneData.MANY;
    if (changes <= MOST_CHANGES) {
      steps.fill(zone, rule, least, greatest, ZoneSteps.stepsFor(changes), args, widest);
      form = Form.STEPS;
    } else {
      form = apart ? pastTheSteps(least, greatest) : Form.ROWS;
    }
  }

  /** The form of the last call. */
  Form form() {
    return form;
  }

  /**
   * Writes the instant and the offset that {@code LocalDateTime.atZone} gives each valid row of
   * {@code second}, and every nanosecond as it is. {@code toSecond} may be {@code second}.
   */
  void atZone(long[] second, long[] nano, long[] valid, long[] toSecond, long[] toNano,
      long[] toOffset, Rows.Workspace w) {
    if (form == Form.ROWS) {
      rows(second, nano, null, valid, toSecond, toOffset);
      Rows.copy(nano, toNano);
      return;
    }
    if (answered(Resolve.EARLIER, second, null, valid, toSecond, toOffset, w)) {
      Rows.copy(nano, toNano);
      return;
    }
    // Two loops, since one that follows both values is more than C2 takes at two lanes.
    toOffsets(second, toOffset, second.length, w);
    toInstants(second, nano, steps, toSecond, toNano, second.length, w);
  }

  /** Whether the form is one of the two that read the table; if so, the answer by it. */
  private boolean answered(Resolve rule, long[] local, long[] preferred, long[] valid,
      long[] toSecond, long[] toOffset, Rows.Workspace w) {
    if (form == Form.TABLE) {
      byTable(rule, local, preferred, toSecond, toOffset, local.length, w);
    } else if (form == Form.BLOCKS) {
      blocks(rule, local, preferred, valid, toSecond, toOffset, w);
    } else {
      return false;
    }
    return true;
  }

  /** By loads for two lanes, since C2 compiles no gather of two on x86 and allocates. */
  private void byTable(Resolve rule, long[] local, long[] preferred, long[] toSecond,
      long[] toOffset, int rows, Rows.Workspace w) {
    if (Rows.LANES == 2) {
      table.rows(rule, local, preferred, toSecond, toOffset, rows);
    } else {
      byGathers(rule, table, scratch, local, preferred, toSecond, toOffset, rows, w);
    }
  }

  /**
   * A block at a time by the table, which gives some answer to a row outside its years, and then a
   * search for each valid one of those. The search reads the copy of the block, since a result may
   * be the array of an input.
   */
  private void blocks(Resolve rule, long[] second, long[] preferred, long[] valid,
      long[] toSecond, long[] toOffset, Rows.Workspace w) {
    int rows;
    for (int from = 0; from < second.length; from += rows) {
      rows = Math.min(BLOCK, second.length - from);
      System.arraycopy(second, from, local, 0, rows);
      if (preferred != null) {
        System.arraycopy(preferred, from, wanted, 0, rows);
      }
      byTable(rule, local, preferred == null ? null : wanted, earlier, offset, rows, w);
      for (int i = 0; i < rows; i++) {
        long x = local[i];
        if (!ZoneTable.coversSeconds(x, x) && Rows.isValid(valid, from + i) && !FAR_UNSEARCHED) {
          search(rule, x, wanted[i], earlier, offset, i);
        }
      }
      System.arraycopy(earlier, 0, toSecond, from, rows);
      System.arraycopy(offset, 0, toOffset, from, rows);
    }
  }

  /**
   * As {@link LocalTable#rows}: the one place that runs the loops over the table. Each reads a
   * vector of rows before it writes them, so a result may be an input.
   */
  static void byGathers(Resolve rule, LocalTable table, int[] scratch, long[] local,
      long[] preferred, long[] toSecond, long[] toOffset, int rows, Rows.Workspace w) {
    w.start(local, preferred, null, toSecond, toOffset, rows);
    for (boolean more = true; more; more = w.again()) {
      if (rule == Resolve.KEPT) {
        Loops.kept(w.words[0], w.words[1], table, scratch, w.words[3], w.words[4], w.end);
      } else if (rule == Resolve.LATER) {
        Loops.later(w.words[0], table, scratch, w.words[3], w.words[4], w.end);
      } else {
        Loops.earlier(w.words[0], table, scratch, w.words[3], w.words[4], w.end);
      }
    }
  }

  /** The one place that runs the loop of the offsets. */
  private void toOffsets(long[] second, long[] toOffset, int rows, Rows.Workspace w) {
    w.start(second, null, null, toOffset, null, rows);
    for (boolean more = true; more; more = w.again()) {
      Loops.offsets(w.words[0], steps, w.words[3], w.end);
    }
  }

  /**
   * Writes the instant and the offset that {@code rule}, the one of {@link #chooseAtOverlap}, gives
   * each valid row, and every nanosecond as it is. The results may be the arrays of the same words.
   */
  void atOverlap(Resolve rule, long[] second, long[] nano, long[] offset, long[] valid,
      long[] toSecond, long[] toNano, long[] toOffset, Rows.Workspace w) {
    if (form == Form.ROWS) {
      for (int i = 0; i < second.length; i++) {
        if (Rows.isValid(valid, i)) {
          long local = second[i] + offset[i];
          long to = zone.served() ? zone.offsetAtOverlap(rule, local, offset[i])
              : offsetAtOverlap(rule, local, nano[i], offset[i]);
          toOffset[i] = to;
          toSecond[i] = local - to;
        }
      }
      Rows.copy(nano, toNano);
      return;
    }
    // The local seconds, until the last loop. They are not in toSecond, which may be second.
    for (int i = 0; i < toOffset.length; i++) {
      toOffset[i] = second[i] + offset[i];
    }
    if (answered(rule, toOffset, null, valid, toSecond, toOffset, w)) {
      Rows.copy(nano, toNano);
      return;
    }
    toInstants(toOffset, nano, steps, toSecond, toNano, toOffset.length, w);
    for (int i = 0; i < toOffset.length; i++) {
      toOffset[i] -= toSecond[i];
    }
  }

  /** As {@link ZoneData#offsetAtOverlap}, from the rules of a zone that is not served. */
  private long offsetAtOverlap(Resolve rule, long local, long nano, long held) {
    ZoneOffsetTransition change =
        rules.getTransition(LocalDateTime.ofEpochSecond(local, (int) nano, ZoneOffset.UTC));
    if (change == null || change.isGap() && rule == Resolve.EARLIER) {
      return held;
    }
    return (rule == Resolve.LATER ? change.getOffsetAfter() : change.getOffsetBefore())
        .getTotalSeconds();
  }

  /** The one place that runs the loop of the instants, under the rule of the steps. */
  private static void toInstants(long[] second, long[] nano, LocalSteps by, long[] toSecond,
      long[] toNano, int rows, Rows.Workspace w) {
    w.start(second, nano, null, toSecond, toNano, rows);
    for (boolean more = true; more; more = w.again()) {
      Loops.instants(w.words[0], w.words[1], by, w.words[3], w.words[4], w.end);
    }
  }

  /**
   * As {@link #atZone}, for {@code ZonedDateTime.ofLocal} with the offsets of {@code preferred},
   * which may be {@code toOffset}.
   */
  void ofLocal(long[] second, long[] nano, long[] preferred, long[] valid, long[] toSecond,
      long[] toNano, long[] toOffset, Rows.Workspace w) {
    if (form == Form.ROWS) {
      rows(second, nano, preferred, valid, toSecond, toOffset);
    } else if (!answered(Resolve.KEPT, second, preferred, valid, toSecond, toOffset, w)) {
      int rows;
      // Not by BLOCK, which would take from past the greatest int near the end of a longest array.
      for (int from = 0; from < second.length; from += rows) {
        rows = Math.min(BLOCK, second.length - from);
        block(from, rows, second, preferred, toSecond, toOffset, w);
      }
    }
    Rows.copy(nano, toNano);
  }

  /**
   * The rows of one block: what {@code atZone} gives them, but in an overlap the later offset if it
   * is the one preferred. The later rule moves the instant in an overlap alone, since no local time
   * is in the windows of two changes, which {@link ZoneData} checks. So each loop of vectors
   * follows one value.
   */
  private void block(int from, int rows, long[] second, long[] preferred, long[] toSecond,
      long[] toOffset, Rows.Workspace w) {
    System.arraycopy(second, from, local, 0, rows);
    toOffsets(local, offset, rows, w);
    toInstants(local, local, steps, earlier, unused, rows, w);
    toInstants(local, local, laterSteps, later, unused, rows, w);
    for (int i = 0; i < rows; i++) {
      long wanted = preferred[from + i];
      boolean taken = (later[i] != earlier[i] || PREFERRED_IN_GAP)
          && local[i] - wanted == later[i];
      toOffset[from + i] = taken ? wanted : offset[i];
      toSecond[from + i] = taken ? later[i] : earlier[i];
    }
  }

  /** The answer a row at a time, for {@code atZone} if {@code preferred} is null. */
  private void rows(long[] second, long[] nano, long[] preferred, long[] valid, long[] toSecond,
      long[] toOffset) {
    boolean served = zone.served();
    Resolve rule = preferred == null ? Resolve.EARLIER : Resolve.KEPT;
    for (int i = 0; i < second.length; i++) {
      if (!Rows.isValid(valid, i)) {
        continue;
      }
      long local = second[i];
      long kept = preferred == null ? 0 : preferred[i];
      if (served) {
        search(rule, local, kept, toSecond, toOffset, i);
        continue;
      }
      // The nanosecond counts here: where the windows of two changes overlap, ZoneRules compares
      // a local time with the end of the first before it looks at the second.
      LocalDateTime at = LocalDateTime.ofEpochSecond(local, (int) nano[i], ZoneOffset.UTC);
      ZoneOffsetTransition change = rules.getTransition(at);
      long before = rules.getOffset(at).getTotalSeconds();
      long after = change == null ? before : change.getOffsetAfter().getTotalSeconds();
      write(rule, local, kept, before, after, toSecond, toOffset, i);
    }
  }

  /** The answer for one local time, from the entry of a zone that is served. */
  private void search(
      Resolve rule, long local, long preferred, long[] toSecond, long[] toOffset, int i) {
    long r = zone.localRank(local);
    write(rule, local, preferred, zone.secondsOf(r), zone.secondsAfterWindow(r, local), toSecond,
        toOffset, i);
  }

  /**
   * Writes row {@code i} from the offsets on both sides of the gap or the overlap that a local time
   * is in, which are equal outside of one. The instant has the offset before it, but in an overlap
   * the later offset if the rule takes it. In a gap the local time moves, and has the offset after.
   */
  private static void write(Resolve rule, long local, long preferred, long before, long after,
      long[] toSecond, long[] toOffset, int i) {
    boolean later = after < before
        && (rule == Resolve.LATER || rule == Resolve.KEPT && preferred == after);
    toOffset[i] = later ? after : Math.max(before, after);
    toSecond[i] = local - (later ? after : before);
  }

  /**
   * The loops over whole vectors, as in {@link InstantVector}. They are for one rule, since C2
   * stops inlining in a loop that chooses the rule for each vector.
   */
  @SuppressWarnings("serial")
  private static final class Loops extends NotInlined {

    static void offsets(long[] second, LocalSteps steps, long[] toOffset, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        LongVector offset =
            ToInstant.offset(LongVector.fromArray(Rows.SPECIES, second, i), steps);
        offset.intoArray(toOffset, i);
      }
    }

    static void instants(long[] second, long[] nano, LocalSteps steps, long[] toSecond,
        long[] toNano, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        LongVector n = LongVector.fromArray(Rows.SPECIES, nano, i);
        LongVector instant =
            ToInstant.earlier(LongVector.fromArray(Rows.SPECIES, second, i), steps);
        instant.intoArray(toSecond, i);
        n.intoArray(toNano, i);
      }
    }

    static void earlier(long[] local, LocalTable table, int[] scratch, long[] toSecond,
        long[] toOffset, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        TableLookup.earlier(
            LongVector.fromArray(Rows.SPECIES, local, i), table, scratch, toSecond, toOffset, i);
      }
    }

    static void later(long[] local, LocalTable table, int[] scratch, long[] toSecond,
        long[] toOffset, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        TableLookup.later(
            LongVector.fromArray(Rows.SPECIES, local, i), table, scratch, toSecond, toOffset, i);
      }
    }

    static void kept(long[] local, long[] preferred, LocalTable table, int[] scratch,
        long[] toSecond, long[] toOffset, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        LongVector wanted = LongVector.fromArray(Rows.SPECIES, preferred, i);
        TableLookup.kept(LongVector.fromArray(Rows.SPECIES, local, i), wanted, table, scratch,
            toSecond, toOffset, i);
      }
    }
  }
}

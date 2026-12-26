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
  private static final boolean ZONE_KEPT = Faults.is("offsets.zoneKept");

  private static final int MOST_CHANGES = NINE_CHANGES ? ZoneSteps.MOST + 1 : ZoneSteps.MOST;

  /** The ways to find an offset, the fastest first. */
  enum Form {
    /** {@link ZoneSteps}, for a range with at most 8 changes. */
    STEPS,
    /** {@link ZoneTable}, for a range inside 1900 to 2100, if the zone has one. */
    TABLE,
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
    if (form == Form.ROWS) {
      for (int i = 0; i < second.length; i++) {
        if (Rows.isValid(valid, i)) {
          toSecond[i] = second[i] + secondsAt(second[i]);
        }
      }
      Rows.copy(nano, toNano);
      return;
    }
    w.start(second, nano, null, toSecond, toNano);
    for (boolean more = true; more; more = w.again()) {
      if (form == Form.STEPS) {
        Loops.bySteps(w.words[0], w.words[1], steps, w.words[3], w.words[4], w.end);
      } else {
        Loops.byTable(w.words[0], w.words[1], table, scratch, w.words[3], w.words[4], w.end);
      }
    }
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

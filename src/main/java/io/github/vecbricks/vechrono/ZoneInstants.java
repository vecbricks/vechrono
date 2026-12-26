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
 * How one call puts its local times in a zone, as {@link ZoneOffsets} does for instants. There is
 * no table of the local line yet, so a range that meets more than 8 changes is done a row at a
 * time.
 */
final class ZoneInstants {

  private static final boolean NINE_CHANGES = Faults.is("instants.nineChanges");

  private static final int MOST_CHANGES = NINE_CHANGES ? ZoneSteps.MOST + 1 : ZoneSteps.MOST;

  private ZoneRules rules;
  private ZoneData zone;
  private Form form;
  private final LocalSteps steps = new LocalSteps();
  private final long[] args = new long[LocalSteps.NUMBERS];
  private final long[] widest = new long[LocalSteps.WIDEST];

  /**
   * Prepares for the local times from {@code least} to {@code greatest}, which are not crossed.
   *
   * @param entry the entry of {@code of}
   */
  void choose(ZoneData entry, ZoneRules of, long least, long greatest) {
    zone = entry;
    rules = of;
    int changes = zone.served() ? zone.localChanges(least, greatest) : ZoneData.MANY;
    if (changes <= MOST_CHANGES) {
      steps.fill(zone, Resolve.GAP_END, least, greatest, ZoneSteps.stepsFor(changes), args, widest);
      form = Form.STEPS;
    } else {
      form = Form.ROWS;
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
      for (int i = 0; i < second.length; i++) {
        if (Rows.isValid(valid, i)) {
          long local = second[i];
          toOffset[i] = offsetOf(local, nano[i]);
          toSecond[i] = instantOf(local, nano[i]);
        }
      }
      Rows.copy(nano, toNano);
      return;
    }
    // Two loops, since one that follows both values is more than C2 takes at two lanes.
    w.start(second, null, null, toOffset, null);
    for (boolean more = true; more; more = w.again()) {
      offsets(w.words[0], steps, w.words[3], w.end);
    }
    w.start(second, nano, null, toSecond, toNano);
    for (boolean more = true; more; more = w.again()) {
      instants(w.words[0], w.words[1], steps, w.words[3], w.words[4], w.end);
    }
  }

  // The nanosecond counts for rules that are not served: where the windows of two changes overlap,
  // ZoneRules compares a local time with the end of the first before it looks at the second.

  private long offsetOf(long local, long nano) {
    if (zone.served()) {
      return zone.offsetOf(local);
    }
    LocalDateTime at = LocalDateTime.ofEpochSecond(local, (int) nano, ZoneOffset.UTC);
    ZoneOffsetTransition change = rules.getTransition(at);
    ZoneOffset offset =
        change != null && change.isGap() ? change.getOffsetAfter() : rules.getOffset(at);
    return offset.getTotalSeconds();
  }

  /** {@code ZoneRules.getOffset} of a local time is the offset before the change in both cases. */
  private long instantOf(long local, long nano) {
    return zone.served() ? zone.instantOf(Resolve.EARLIER, local, 0)
        : local - rules.getOffset(LocalDateTime.ofEpochSecond(local, (int) nano, ZoneOffset.UTC))
            .getTotalSeconds();
  }

  // The loops over whole vectors, as in InstantVector. They are for one rule, since C2 stops
  // inlining in a loop that chooses the rule for each vector.

  private static void offsets(long[] second, LocalSteps steps, long[] toOffset, int end) {
    for (int i = 0; i < end; i += Rows.LANES) {
      LongVector offset =
          ToInstant.offset(LongVector.fromArray(Rows.SPECIES, second, i), steps);
      offset.intoArray(toOffset, i);
    }
  }

  private static void instants(long[] second, long[] nano, LocalSteps steps,
      long[] toSecond, long[] toNano, int end) {
    for (int i = 0; i < end; i += Rows.LANES) {
      LongVector n = LongVector.fromArray(Rows.SPECIES, nano, i);
      LongVector instant =
          ToInstant.earlier(LongVector.fromArray(Rows.SPECIES, second, i), steps);
      instant.intoArray(toSecond, i);
      n.intoArray(toNano, i);
    }
  }
}

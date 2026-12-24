/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.util.Objects;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;

/**
 * The conversions of {@code java.time} over the lanes of a vector, for a caller that knows the
 * range its values are in. Each live lane equals {@code java.time}'s answer for that lane.
 *
 * <p>A value is two words, the seconds since 1970-01-01T00:00 and the nanosecond of the second. An
 * offset is a whole number of seconds, so a conversion changes the first word alone: these methods
 * take that word, and the caller keeps the second as it is. A method whose name ends in {@code
 * Micros} takes a first word of microseconds.
 *
 * <p>A vector of any species of 128 bits or more is taken, and one of the same species returned.
 * A lane outside the range that its steps were made for has an unspecified value; nothing is
 * checked. A lane that is not set in {@code live} keeps its input.
 */
public final class VChrono {

  private static final boolean MASKED_LANE_TOUCHED = Faults.is("toLocal.maskedLaneTouched");

  private VChrono() {}

  /**
   * The local time of each instant, as {@code LocalDateTime.ofInstant(instant, zone)} gives it.
   *
   * @throws IllegalArgumentException if {@code steps} is not in seconds
   */
  public static LongVector toLocal(LongVector epochSecond, ZoneSteps steps) {
    Objects.requireNonNull(epochSecond, "epochSecond");
    requireUnit(steps, ZoneSteps.Unit.SECONDS);
    return epochSecond.add(ToLocal.offset(epochSecond, steps));
  }

  /** As {@link #toLocal(LongVector, ZoneSteps)}, for the lanes set in {@code live}. */
  public static LongVector toLocal(
      LongVector epochSecond, ZoneSteps steps, VectorMask<Long> live) {
    Objects.requireNonNull(epochSecond, "epochSecond");
    requireUnit(steps, ZoneSteps.Unit.SECONDS);
    return addWhere(epochSecond, ToLocal.offset(epochSecond, steps), live);
  }

  /** As {@link #toLocal(LongVector, ZoneSteps)}, for instants and steps in microseconds. */
  public static LongVector toLocalMicros(LongVector epochMicro, ZoneSteps steps) {
    Objects.requireNonNull(epochMicro, "epochMicro");
    requireUnit(steps, ZoneSteps.Unit.MICROS);
    return epochMicro.add(ToLocal.offset(epochMicro, steps));
  }

  /** As {@link #toLocalMicros(LongVector, ZoneSteps)}, for the lanes set in {@code live}. */
  public static LongVector toLocalMicros(
      LongVector epochMicro, ZoneSteps steps, VectorMask<Long> live) {
    Objects.requireNonNull(epochMicro, "epochMicro");
    requireUnit(steps, ZoneSteps.Unit.MICROS);
    return addWhere(epochMicro, ToLocal.offset(epochMicro, steps), live);
  }

  /** The local time of one instant in seconds, for the values left after a loop over vectors. */
  public static long toLocal(long epochSecond, ZoneData zone) {
    return epochSecond + zone.offsetSecondsAt(epochSecond);
  }

  /** The local time of one instant in microseconds. */
  public static long toLocalMicros(long epochMicro, ZoneData zone) {
    return epochMicro + zone.offsetSecondsAt(Math.floorDiv(epochMicro, 1_000_000L)) * 1_000_000L;
  }

  private static void requireUnit(ZoneSteps steps, ZoneSteps.Unit unit) {
    Objects.requireNonNull(steps, "steps");
    if (steps.unit() != unit) {
      throw new IllegalArgumentException("the steps are in " + steps.unit() + ", not " + unit);
    }
  }

  private static LongVector addWhere(LongVector input, LongVector offset, VectorMask<Long> live) {
    Objects.requireNonNull(live, "live");
    return MASKED_LANE_TOUCHED ? input.add(offset) : input.add(offset, live);
  }
}

/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorOperators;

/**
 * A count of milliseconds or microseconds since the epoch as seconds and the nanosecond of the
 * second, and back.
 *
 * <p><b>Splitting.</b> A count {@code x}, any long, is a floor division by {@code d}, 1,000 or
 * 1,000,000. The quotient of milliseconds reaches 9.2 * 10^15, past the 2^51 up to which {@link
 * SplitNanos} holds a quotient in a double, so the division is made in two. {@code SplitNanos}
 * gives {@code b}, the floor of {@code x / 10^9}, and the rest {@code r = x - b 10^9}, from 0 to
 * 999,999,999. Then {@code floor(x / d) = b (10^9 / d) + floor(r / d)}, and {@code 10^9 / d} is a
 * whole number. The second division is of a small number that is never negative. The quotient of
 * microseconds is small enough to be made by the estimate of {@code SplitNanos} with another shift
 * and divisor; one way serves both units here, and leaves that class as it is.
 *
 * <p><b>The small divisions.</b> {@code d} is {@code 2^t D} with an odd {@code D}, and {@code
 * floor(r / d) = floor(n / D)} with {@code n = r >> t}. With {@code M} the least whole number at or
 * above {@code 2^k / D} and {@code e = M D - 2^k}, {@code n M / 2^k} is {@code n / D} and {@code
 * n e / (D 2^k)} more. The fraction of {@code n / D} is at most {@code (D - 1) / D}, so the floor
 * of the sum is that of {@code n / D} where {@code n e < 2^k}. So it is here, for every {@code r}
 * below 10^9, and {@code n M} is a long:
 *
 * <table>
 *   <caption>The bounds of the multiply and shift</caption>
 *   <tr><th>{@code d}</th><th>{@code D}, {@code t}</th><th>{@code k}, {@code M}</th>
 *       <th>{@code e}</th><th>{@code n} below</th><th>{@code n e} below</th>
 *       <th>{@code n M} below</th></tr>
 *   <tr><td>1,000</td><td>125, 3</td><td>34, 137,438,954</td><td>66</td>
 *       <td>125,000,000</td><td>2^33</td><td>2^54</td></tr>
 *   <tr><td>1,000,000</td><td>15,625, 6</td><td>38, 17,592,187</td><td>14,931</td>
 *       <td>15,625,000</td><td>2^38</td><td>2^49</td></tr>
 * </table>
 *
 * <p><b>Joining.</b> The count is {@code second (10^9 / d') + floor(nano / d')}, where {@code d'}
 * is the nanoseconds of one unit, 1,000,000 or 1,000: the same two small divisions. The product and
 * the sum wrap, so a lane is the count modulo 2^64. That is the count wherever it is a long, also
 * where the product alone is not, as beside {@code Long.MIN_VALUE}.
 */
final class EpochUnits {

  private static final boolean MAGIC_SHORT = Faults.is("epochUnits.magicShort");

  private static final long MILLIS_PER_SECOND = 1000;
  private static final long MICROS_PER_SECOND = 1_000_000;

  /** {@code M} of {@code d} = 1,000 and of {@code d} = 1,000,000. */
  private static final long BY_125 = MAGIC_SHORT ? 137_438_953 : 137_438_954;
  private static final long BY_15625 = 17_592_187;

  private EpochUnits() {}

  /** The seconds of a count of milliseconds. */
  static LongVector secondOfMillis(LongVector millis) {
    LongVector billions = SplitNanos.second(millis);
    return billions.mul(MICROS_PER_SECOND).add(over1000(SplitNanos.nano(millis, billions)));
  }

  /** The nanosecond of the second of a count of milliseconds, from its seconds. */
  static LongVector nanoOfMillis(LongVector millis, LongVector second) {
    return millis.sub(second.mul(MILLIS_PER_SECOND)).mul(MICROS_PER_SECOND);
  }

  /** The seconds of a count of microseconds. */
  static LongVector secondOfMicros(LongVector micros) {
    LongVector billions = SplitNanos.second(micros);
    return billions.mul(MILLIS_PER_SECOND).add(over1000000(SplitNanos.nano(micros, billions)));
  }

  /** The nanosecond of the second of a count of microseconds, from its seconds. */
  static LongVector nanoOfMicros(LongVector micros, LongVector second) {
    return micros.sub(second.mul(MICROS_PER_SECOND)).mul(MILLIS_PER_SECOND);
  }

  /** The count of milliseconds, rounded down, modulo 2^64. */
  static LongVector millis(LongVector second, LongVector nano) {
    return second.mul(MILLIS_PER_SECOND).add(over1000000(nano));
  }

  /** The count of microseconds, rounded down, modulo 2^64. */
  static LongVector micros(LongVector second, LongVector nano) {
    return second.mul(MICROS_PER_SECOND).add(over1000(nano));
  }

  /** {@code r / 1000}, rounded down, for {@code r} from 0 to 999,999,999. */
  private static LongVector over1000(LongVector r) {
    return r.lanewise(VectorOperators.ASHR, 3).mul(BY_125).lanewise(VectorOperators.ASHR, 34);
  }

  /** {@code r / 1000000}, rounded down, for {@code r} from 0 to 999,999,999. */
  private static LongVector over1000000(LongVector r) {
    return r.lanewise(VectorOperators.ASHR, 6).mul(BY_15625).lanewise(VectorOperators.ASHR, 38);
  }
}

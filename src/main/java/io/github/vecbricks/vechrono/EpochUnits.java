/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorOperators;

/**
 * A count of milliseconds or microseconds since the epoch as seconds and the nanosecond of the
 * second, and back.
 *
 * <p><b>Splitting microseconds.</b> The second of a count {@code x}, any long, is {@code floor(x /
 * 10^6)}, under 2^44 either way, so it is estimated in a double as {@link SplitNanos} estimates its
 * own. With {@code v = x >> 6}, the quotient {@code x / 10^6} is {@code v / 15625} and less than
 * 0.0001 more. {@code v} is at most 2^57 either way, so its double is off by at most 8, which is
 * less than 0.001 of 15625, and the two roundings that follow, of {@code 1.0 / 15625} and of the
 * product, leave less than 0.01. The estimate is therefore within 0.02 of {@code x / 10^6}, and
 * its nearest whole number is the floor or one more. It is one more where that many seconds leave
 * a negative rest, which is computed modulo 2^64 and is right, being under 10^6 either way.
 *
 * <p><b>Splitting milliseconds.</b> The quotient reaches 9.2 * 10^15, past the 2^51 up to which a
 * double holds it here, so the division is made in two. {@code SplitNanos} gives {@code b}, the
 * floor of {@code x / 10^9}, and the rest {@code r = x - b 10^9}, from 0 to 999,999,999. Then
 * {@code floor(x / 1000) = b 10^6 + floor(r / 1000)}, and the second division is of a small number
 * that is never negative.
 *
 * <p><b>The small divisions</b> are of a number {@code r} from 0 to 999,999,999 by {@code d}, 1,000
 * or 1,000,000. {@code d} is {@code 2^t D} with an odd {@code D}, and {@code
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
  private static final boolean MICROS_ROUNDED = Faults.is("epochUnits.microsRounded");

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
    LongVector v = micros.lanewise(VectorOperators.ASHR, 6);
    DoubleVector high = SplitNanos.toDouble(v.lanewise(VectorOperators.ASHR, 28));
    DoubleVector low = SplitNanos.toDouble(v.and((1L << 28) - 1));
    LongVector rounded = high.mul(0x1p28).add(low).mul(1.0 / 15_625).add(SplitNanos.SHIFT)
        .reinterpretAsLongs().sub(SplitNanos.SHIFT_BITS);
    LongVector rest = micros.sub(rounded.mul(MICROS_PER_SECOND));
    return MICROS_ROUNDED ? rounded : rounded.add(rest.lanewise(VectorOperators.ASHR, 63));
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

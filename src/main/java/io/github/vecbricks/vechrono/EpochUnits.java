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
 * <p><b>The products.</b> AVX2 has no instruction for a product of 64-bit lanes, and C2 makes one
 * of several. Where it sees that the upper half of both inputs is zero, it makes one {@code
 * vpmuludq}. So every product here of two numbers below 2^32 is {@code mulHalves}, of a lane that
 * is masked or shifted and a constant made by a shift. The joins' product of the second and the
 * units in it is left as a 64-bit product, the second being any long.
 *
 * <p><b>Splitting.</b> The second of a count {@code x}, any long, is {@code floor(x / d)},
 * {@code d} being 1,000 or 1,000,000, and {@code d = D 2^t} with an odd {@code D}. Let {@code v}
 * be {@code (x + 2^63) >>> t}, which is {@code floor(x / 2^t) + 2^(63 - t)}, and cut it into
 * {@code h = v >>> 32} and its low 32 bits {@code l}. With {@code 2^32 = A D + B} and
 * {@code 2^(63 - t) = C D + E}, the rests {@code B} and {@code E} below {@code D},
 *
 * <pre>floor(x / d) = floor((v - 2^(63 - t)) / D) = h A - C + floor((h B + l - E) / D)</pre>
 *
 * <p>The last quotient is of {@code s = h B + l - E}, which a double holds, being from {@code -D}
 * to below 2^40. With {@code f} the fraction of {@code s / D}, a multiple of {@code 1 / D} at most
 * {@code (D - 1) / D}, the number {@code s / D - (D - 1) / (2 D)} is {@code floor(s / D)} plus
 * {@code f - (D - 1) / (2 D)}, which is within {@code 1 / 2 - 1 / (2 D)} of zero. The nearest
 * whole number to it is therefore the floor, and the margin {@code 1 / (2 D)}, at least 0.00003,
 * is far above the error of the three roundings, below 0.000001. So no correction follows.
 *
 * <table>
 *   <caption>The bounds of the floor</caption>
 *   <tr><th>{@code d}</th><th>{@code D}, {@code t}</th><th>{@code A}, {@code B}</th>
 *       <th>{@code h} below</th><th>{@code s} below</th></tr>
 *   <tr><td>1,000</td><td>125, 3</td><td>34,359,738, 46</td><td>2^29</td><td>2^35</td></tr>
 *   <tr><td>1,000,000</td><td>15,625, 6</td><td>274,877, 14,171</td><td>2^26</td><td>2^40</td></tr>
 * </table>
 *
 * <p>The rest {@code x - d floor(x / d)} is from 0 to {@code d - 1}, so it is the low 32 bits of
 * the difference, and those depend only on the low 32 bits of the second.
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
  private static final boolean QUOTIENT_ROUNDED = Faults.is("epochUnits.quotientRounded");

  private static final long MILLIS_PER_SECOND = 1000;
  private static final long MICROS_PER_SECOND = 1_000_000;
  private static final long LOW32 = 0xFFFF_FFFFL;

  /** {@code M} of {@code d} = 1,000 and of {@code d} = 1,000,000. */
  private static final long BY_125 = MAGIC_SHORT ? 137_438_953 : 137_438_954;
  private static final long BY_15625 = 17_592_187;

  private EpochUnits() {}

  /** The seconds of a count of milliseconds. */
  static LongVector secondOfMillis(LongVector millis) {
    return floorDivide(millis, 3, 125);
  }

  /** The nanosecond of the second of a count of milliseconds, from its seconds. */
  static LongVector nanoOfMillis(LongVector millis, LongVector second) {
    LongVector rest = millis.sub(mulHalves(second.and(LOW32), MILLIS_PER_SECOND));
    return mulHalves(rest.and(LOW32), MICROS_PER_SECOND);
  }

  /** The seconds of a count of microseconds. */
  static LongVector secondOfMicros(LongVector micros) {
    return floorDivide(micros, 6, 15_625);
  }

  /** The nanosecond of the second of a count of microseconds, from its seconds. */
  static LongVector nanoOfMicros(LongVector micros, LongVector second) {
    LongVector rest = micros.sub(mulHalves(second.and(LOW32), MICROS_PER_SECOND));
    return mulHalves(rest.and(LOW32), MILLIS_PER_SECOND);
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
    LongVector n = r.lanewise(VectorOperators.LSHR, 3).and(LOW32);
    return mulHalves(n, BY_125).lanewise(VectorOperators.LSHR, 34);
  }

  /** {@code r / 1000000}, rounded down, for {@code r} from 0 to 999,999,999. */
  private static LongVector over1000000(LongVector r) {
    LongVector n = r.lanewise(VectorOperators.LSHR, 6).and(LOW32);
    return mulHalves(n, BY_15625).lanewise(VectorOperators.LSHR, 38);
  }

  /** {@code floor(x / (odd * 2^shift))}, for any long, as the class comment shows. */
  private static LongVector floorDivide(LongVector x, int shift, long odd) {
    long bias = 1L << (63 - shift);
    LongVector v = x.lanewise(VectorOperators.XOR, Long.MIN_VALUE)
        .lanewise(VectorOperators.LSHR, shift);
    LongVector high = v.lanewise(VectorOperators.LSHR, 32);
    LongVector small = mulHalves(high, (1L << 32) % odd).add(v.and(LOW32)).sub(bias % odd);
    double offset = (odd - 1) / (2.0 * odd);
    LongVector floor = SplitNanos.toDouble(small).mul(1.0 / odd)
        .sub(QUOTIENT_ROUNDED ? 0 : offset)
        .add(SplitNanos.SHIFT).reinterpretAsLongs().sub(SplitNanos.SHIFT_BITS);
    return mulHalves(high, (1L << 32) / odd).add(floor).sub(bias / odd);
  }

  /**
   * The product of each lane by {@code c}, both below 2^32. The caller passes a lane that C2 can
   * see is such a half, masked or shifted by 32. {@code c} is made one by two calls of the Vector
   * API and not three: with a mask here and one on every lane, C2 reached its limit on the size of
   * a graph in a caller's loop of a split and a join, and put vectors on the heap.
   */
  private static LongVector mulHalves(LongVector half, long c) {
    return half.mul(half.broadcast(c << 32).lanewise(VectorOperators.LSHR, 32));
  }
}

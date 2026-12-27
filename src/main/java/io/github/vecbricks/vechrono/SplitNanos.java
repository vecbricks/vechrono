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
 * The split of a count of nanoseconds, any long, into whole seconds and the nanosecond of the
 * second: {@code Math.floorDiv} and {@code Math.floorMod} by 10^9.
 *
 * <p>No vector instruction divides longs, so the quotient is estimated in doubles and corrected.
 * With {@code v = nanos >> 9}, the quotient is {@code v / 1953125} and less than a millionth more,
 * since 10^9 is 1953125 times 2^9. {@code v} has 55 bits, two more than a double holds, so its
 * double is off by at most 2, and the estimate by less than a hundred-thousandth. Rounded to a
 * whole number, the estimate is therefore the floor or one more. It is one more where that many
 * seconds leave a negative rest.
 *
 * <p>The rest is a form that takes the seconds. With both words made from the count alone, C2 makes
 * the estimate twice, reaches its limit on the size of a graph, and puts vectors on the heap.
 *
 * <p>A long becomes a double, and back, by adding a number whose lowest bit stands for 1: the
 * conversion instructions exist only with AVX-512.
 */
final class SplitNanos {

  private static final boolean ROUNDED = Faults.is("splitNanos.rounded");
  private static final boolean LOW_BITS_LOST = Faults.is("splitNanos.lowBitsLost");

  private static final long NANOS_PER_SECOND = 1_000_000_000;

  /** 1.5 * 2^52. Added to a whole number under 2^51 either way, it leaves it in the low bits. */
  static final double SHIFT = 0x1.8p52;
  static final long SHIFT_BITS = Double.doubleToRawLongBits(SHIFT);

  private SplitNanos() {}

  static LongVector second(LongVector nanos) {
    LongVector rounded = rounded(nanos);
    return ROUNDED ? rounded
        : rounded.add(nano(nanos, rounded).lanewise(VectorOperators.ASHR, 63));
  }

  /** What {@code second} seconds leave of {@code nanos}. */
  static LongVector nano(LongVector nanos, LongVector second) {
    return nanos.sub(second.mul(NANOS_PER_SECOND));
  }

  /** The seconds, or one more. */
  private static LongVector rounded(LongVector nanos) {
    LongVector v = nanos.lanewise(VectorOperators.ASHR, 9);
    DoubleVector high = toDouble(v.lanewise(VectorOperators.ASHR, 28));
    DoubleVector low = toDouble(v.and((1L << 28) - 1));
    DoubleVector whole = high.mul(0x1p28);
    return (LOW_BITS_LOST ? whole : whole.add(low)).mul(1.0 / 1_953_125).add(SHIFT)
        .reinterpretAsLongs().sub(SHIFT_BITS);
  }

  /** A whole number under 2^51 either way, as a double. */
  static DoubleVector toDouble(LongVector whole) {
    return whole.add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT);
  }
}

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
 * A value of two words plus a count of nanoseconds, by one division: the forms {@link Form#NARROW}
 * and {@link Form#PLAIN} of {@code plusNanos} with a delta for each row.
 *
 * <p>With a delta {@code x}, any long, and {@code n}, the nanosecond of the value, the seconds to
 * add are {@code floor((x + n) / 10^9)}, and the new nanosecond is what they leave of the sum. The
 * sum may not fit a long. 10^9 is {@code D 2^9} with {@code D} = 1,953,125, so with
 * {@code t = (x mod 512) + n} the seconds are {@code floor(p / D)} of
 * {@code p = floor(x / 512) + floor(t / 512)}, which is from {@code -2^54} to under
 * {@code 2^54 + 2^21}. So there is one division, and no carry after it. What the seconds leave is
 * from 0 to 999,999,999, so it is right in arithmetic that wraps.
 *
 * <p><b>The plain loop</b> adds {@code 2^34 D}, which is over 2^54, before it divides, so that the
 * quotient, which Java rounds toward zero, is the floor.
 *
 * <p><b>The vectors</b> divide as {@link EpochUnits} does, with products of two numbers below 2^32
 * alone and shifts that bring in zeros. {@code v = (x + 2^63) >>> 9} is {@code floor(x / 512) +
 * 2^54}. Its upper part {@code h = v >>> 32} is below 2^23, and {@code l} is its low 32 bits. With
 * {@code 2^32 = A D + B}, {@code A} = 2,199 and {@code B} = 45,421, and {@code 2^54 = C D + E},
 *
 * <pre>floor(p / D) = h A - C + floor((h B + l + floor(t / 512) - E) / D)</pre>
 *
 * <p>The last dividend {@code s} is a whole number from {@code -D} to under 2^39, which a double
 * holds. {@code s / D - (D - 1) / (2 D)} is {@code floor(s / D)} and at most {@code 1 / 2 - 1 / (2
 * D)} either way, so the nearest whole number to it is the floor. The margin {@code 1 / (2 D)} is
 * over 2 10^-7, and the three roundings, each of a number under 2^18, are off by under 10^-10.
 */
final class SumNanos {

  private static final boolean PLAIN_TRUNCATES = Faults.is("plusNanos.plainTruncates");
  private static final boolean LOW_BITS_LOST = Faults.is("plusNanos.lowBitsLost");

  private static final long UNIT = 1_000_000_000;
  private static final long D = 1_953_125;
  private static final long LOW32 = 0xFFFF_FFFFL;

  private static final long BIAS = 1L << 54;
  private static final double INVERSE = 1.0 / D;
  private static final double HALF = (D - 1) / (2.0 * D);

  /** {@code 2^34}, the seconds that the plain loop adds before it divides. */
  private static final long SECONDS_ADDED = PLAIN_TRUNCATES ? 0 : 1L << 34;

  private SumNanos() {}

  /** The seconds that {@code delta} and {@code nano} make together, rounded down. */
  private static LongVector seconds(LongVector delta, LongVector nano) {
    LongVector v = delta.lanewise(VectorOperators.XOR, Long.MIN_VALUE)
        .lanewise(VectorOperators.LSHR, 9);
    LongVector high = v.lanewise(VectorOperators.LSHR, 32);
    LongVector t = LOW_BITS_LOST ? nano : delta.and(511).add(nano);
    LongVector small = EpochUnits.mulHalves(high, (1L << 32) % D).add(v.and(LOW32))
        .add(t.lanewise(VectorOperators.LSHR, 9)).sub(BIAS % D);
    LongVector floor = SplitNanos.toDouble(small).mul(INVERSE).sub(HALF)
        .add(SplitNanos.SHIFT).reinterpretAsLongs().sub(SplitNanos.SHIFT_BITS);
    return EpochUnits.mulHalves(high, (1L << 32) / D).add(floor).sub(BIAS / D);
  }

  /** What {@code seconds} leave of {@code delta} and {@code nano}: under 2^32, so its low half. */
  private static LongVector rest(LongVector delta, LongVector nano, LongVector seconds) {
    return delta.add(nano).sub(EpochUnits.mulHalves(seconds.and(LOW32), UNIT)).and(LOW32);
  }

  /** The loops. A result may be the array of a word, so a row is read before it is written. */
  @SuppressWarnings("serial")
  static final class Loops extends NotInlined {

    /** Over whole vectors, up to {@code end}. */
    static void narrow(long[] second, long[] nano, long[] delta,
        long[] toSecond, long[] toNano, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        LongVector x = LongVector.fromArray(Rows.SPECIES, delta, i);
        LongVector n = LongVector.fromArray(Rows.SPECIES, nano, i);
        LongVector seconds = seconds(x, n);
        LongVector sum = LongVector.fromArray(Rows.SPECIES, second, i).add(seconds);
        LongVector sumNano = rest(x, n, seconds);
        sum.intoArray(toSecond, i);
        sumNano.intoArray(toNano, i);
      }
    }

    /** Over every row. */
    static void plain(
        long[] second, long[] nano, long[] delta, long[] toSecond, long[] toNano) {
      for (int i = 0; i < second.length; i++) {
        long x = delta[i];
        long n = nano[i];
        long p = (x >> 9) + ((x & 511) + n >> 9);
        long seconds = (p + SECONDS_ADDED * D) / D - SECONDS_ADDED;
        toSecond[i] = second[i] + seconds;
        toNano[i] = x + n - seconds * UNIT;
      }
    }
  }
}

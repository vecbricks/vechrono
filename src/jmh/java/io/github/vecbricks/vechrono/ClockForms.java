/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static jdk.incubator.vector.VectorOperators.ASHR;
import static jdk.incubator.vector.VectorOperators.LSHR;
import static jdk.incubator.vector.VectorOperators.OR;
import static jdk.incubator.vector.VectorOperators.UMIN;
import static jdk.incubator.vector.VectorOperators.XOR;

import jdk.incubator.vector.LongVector;

/**
 * Other ways to the hour, the minute, the second and the day, for {@link ClockFormsBenchmark} to
 * set beside {@link ClockFields}. None has a mask or a conversion, which two long lanes lack on x86
 * without AVX-512. A method is named {@code <field><values><form>}. The values are {@code Micros},
 * any long of microseconds since the epoch, or {@code MicroOfDay} or {@code NanoOfDay}, from 0 to
 * the end of a day. The forms:
 *
 * <p><b>{@code Halves}: whole numbers alone.</b> Each product is of two numbers below 2^32, one
 * {@code vpmuludq} ({@link EpochUnits}). A unit is {@code 2^s D} with an odd {@code D}, and {@code
 * floor(t / (2^s D)) = floor(n / D)} with {@code n = t >>> s}. With {@code M} the least whole
 * number above {@code 2^k / D} and {@code e = M D - 2^k}, {@code n M >>> k} is {@code floor(n / D)}
 * where {@code n e < 2^k}:
 *
 * <table>
 *   <caption>The bounds of the multiply and shift</caption>
 *   <tr><th>{@code D}</th><th>{@code M}</th><th>{@code k}</th><th>{@code e}</th>
 *       <th>{@code n} below</th></tr>
 *   <tr><td>3,515,625, an hour of 2^10 micros</td><td>160,127,987</td><td>49</td>
 *       <td>875,563</td><td>161,000,000</td></tr>
 *   <tr><td>234,375, a minute of 2^8 micros</td><td>600,479,951</td><td>47</td>
 *       <td>160,297</td><td>377,000,000</td></tr>
 *   <tr><td>15,625, a second of 2^6 micros</td><td>1,125,899,907</td><td>44</td>
 *       <td>2,459</td><td>1,449,000,000</td></tr>
 *   <tr><td>29,296,875, a minute of 2^11 nanos</td><td>2,459,565,877</td><td>56</td>
 *       <td>14,806,439</td><td>1,760,000,000</td></tr>
 *   <tr><td>1,953,125, a second of 2^9 nanos</td><td>144,115,189</td><td>48</td>
 *       <td>1,804,969</td><td>126,000,000</td></tr>
 *   <tr><td>24</td><td>178,956,971</td><td>32</td><td>8</td><td>46</td></tr>
 *   <tr><td>60</td><td>71,582,789</td><td>32</td><td>44</td><td>92,800</td></tr>
 * </table>
 *
 * <p>A longer value loses whole days first, by an estimate from its upper half. With {@code u = x +
 * 2^63} and {@code h = u >>> 32}, {@code q = h 3416063717 >>> 36} is the days of {@code u} or one
 * less: the factor is {@code floor(2^68 / day)}, which costs less than 0.023 of a day, and the half
 * left out is less than 0.050. So {@code u - q day} is from 0 to below 1.073 days, and its fields
 * need no correction, since 24 hours more change none. {@code ahead} makes up for 2^63 not being
 * whole turns. The nanosecond of the day loses its hours or minutes in the same way.
 *
 * <p>Only {@code dayMicrosHalves} and {@code hourNanoOfDayHalves} need the quotient itself. Their
 * estimate is right or one more, and the sign bit of what it leaves takes the one away.
 *
 * <p><b>{@code Doubles}: a fraction of a turn.</b> The turn of an hour field is a day, of a minute
 * an hour, and of a second a minute: {@code N} units of {@code 2^s}. Take {@code u = x + 2^63}
 * apart at bit {@code b}, and let {@code c} be the units in the whole turns that {@code 2^(b - s)}
 * holds. Then {@code w = (u >>> s) - (u >>> b) c} is {@code u >>> s} less whole turns, and below
 * 2^49. Added to the bits of 2^52 it is a double, {@code 2^52 + w}. That times {@code 2^j / N}, and
 * a constant, is {@code 2^52} plus {@code w} in turns, with {@code j} bits after the point. The
 * bits above them count whole turns and are cut off, and the fraction times 24 or 60 is the field.
 * {@code j} is 32 or less, so that this product too is of halves.
 *
 * <p>The product has one rounding, of half the last place {@code p} of a product, and the constant
 * adds {@code p / 2} or more, so no value is under its own. Neither may it reach the next field: a
 * step of {@code w} is {@code 2^j / N} of these units, and the last step before a field begins must
 * stay below it. The greatest error counts the rounding of {@code 2^j / N} too, which is rounded up
 * for a minute, as the nearest double is below it and would leave an error below 0:
 *
 * <table>
 *   <caption>The bounds of the fraction</caption>
 *   <tr><th>field of</th><th>{@code s}, {@code N}</th><th>{@code j}, constant</th>
 *       <th>error, from and to</th><th>a step</th></tr>
 *   <tr><td>hour, micros</td><td>10, 84,375,000</td><td>30, 8</td><td>3.83, 12.00</td>
 *       <td>12.72</td></tr>
 *   <tr><td>minute, micros</td><td>8, 14,062,500</td><td>26, 2</td><td>0.00, 4.24</td>
 *       <td>4.77</td></tr>
 *   <tr><td>second, micros</td><td>6, 937,500</td><td>23, 4</td><td>0.00, 8.01</td>
 *       <td>8.94</td></tr>
 *   <tr><td>minute, nanos</td><td>11, 1,757,812,500</td><td>32, 1</td><td>0.00, 2.01</td>
 *       <td>2.44</td></tr>
 *   <tr><td>second, nanos</td><td>9, 117,187,500</td><td>29, 2</td><td>0.00, 4.01</td>
 *       <td>4.58</td></tr>
 * </table>
 *
 * <p>The day, and the hour of a value within a day, are {@link ClockFields}'s nearest whole number,
 * with its bounds, and fewer steps to the double: a value that is not negative becomes one by its
 * bits alone, and the two subtractions are one.
 *
 * <p><b>{@code HalfFirst}</b> is what Varka compiles for these fields with its option of that name:
 * a truncated division by way of the magnitude, with a divide of doubles.
 */
final class ClockForms {

  static final long MICROS_PER_DAY = 86_400_000_000L;
  static final long MICROS_PER_HOUR = 3_600_000_000L;
  static final long MICROS_PER_MINUTE = 60_000_000;
  static final long MICROS_PER_SECOND = 1_000_000;

  private static final long LOW32 = 0xFFFF_FFFFL;

  /** The days from {@code Long.MIN_VALUE} micros to the epoch, and the units of 2^13 left over. */
  private static final long DAYS_BEFORE = 106_751_991;
  private static final long REST_BEFORE = 1_764_499;

  /** What {@code x + 2^63} lacks of whole days, hours and minutes, in 2^10, 2^8 and 2^6 micros. */
  private static final long HOUR_AHEAD = 70_259_008;
  private static final long MINUTE_AHEAD = 13_848_532;
  private static final long SECOND_AHEAD = 81_628;

  /** {@code 2^j / N}, as in the table. */
  private static final double HOUR_SCALE = 0x1p30 / 84_375_000;
  private static final double MINUTE_SCALE = Math.nextUp(0x1p26 / 14_062_500);
  private static final double SECOND_SCALE = 0x1p23 / 937_500;
  private static final double MINUTE_SCALE_NANOS = 0x1p32 / 1_757_812_500;
  private static final double SECOND_SCALE_NANOS = 0x1p29 / 117_187_500;

  /** 2^52, whose low bits hold a whole number that is added to them, and its bits. */
  private static final double ONE = 0x1p52;
  private static final long ONE_BITS = Double.doubleToRawLongBits(ONE);

  private ClockForms() {}

  // ---------------------------------------------------------------------------------------------
  // Whole numbers alone

  static LongVector dayMicrosHalves(LongVector micro) {
    LongVector u = micro.lanewise(XOR, Long.MIN_VALUE);
    // The days of u - 2^63 and DAYS_BEFORE, or one more. 2^63 is 0.167 of a day over whole days, so
    // with 13/16 added the estimate is over by 0.90 to 0.98, before its fraction is cut off.
    LongVector day = EpochUnits.mulHalves(u.lanewise(LSHR, 32), 3_416_063_717L).add(13L << 32)
        .lanewise(LSHR, 36);
    LongVector rest = u.lanewise(LSHR, 13).sub(EpochUnits.mulHalves(day, 10_546_875))
        .sub(REST_BEFORE);
    return day.sub(rest.lanewise(LSHR, 63)).sub(DAYS_BEFORE);
  }

  static LongVector hourMicrosHalves(LongVector micro) {
    LongVector n = lessDays(micro, 10, 84_375_000, HOUR_AHEAD);
    return rest(divide(n, 160_127_987, 49), 178_956_971, 24);
  }

  static LongVector minuteMicrosHalves(LongVector micro) {
    LongVector n = lessDays(micro, 8, 337_500_000, MINUTE_AHEAD);
    return rest(divide(n, 600_479_951, 47), 71_582_789, 60);
  }

  static LongVector secondMicrosHalves(LongVector micro) {
    LongVector n = lessDays(micro, 6, 1_350_000_000, SECOND_AHEAD);
    return rest(divide(n, 1_125_899_907, 44), 71_582_789, 60);
  }

  static LongVector hourMicroOfDayHalves(LongVector micro) {
    return divide(micro.lanewise(LSHR, 10), 160_127_987, 49);
  }

  static LongVector minuteMicroOfDayHalves(LongVector micro) {
    return rest(divide(micro.lanewise(LSHR, 8), 600_479_951, 47), 71_582_789, 60);
  }

  static LongVector secondMicroOfDayHalves(LongVector micro) {
    return rest(divide(micro.lanewise(LSHR, 6), 1_125_899_907, 44), 71_582_789, 60);
  }

  static LongVector hourNanoOfDayHalves(LongVector nano) {
    // The factor is a little above 2^64 / hour, to make up for the half left out, so the estimate
    // is the hour or one more: the test has both ends of each of the 20,117 upper halves.
    LongVector hour = EpochUnits.mulHalves(nano.lanewise(LSHR, 32), 5_125_260).lanewise(LSHR, 32);
    LongVector rest = nano.lanewise(LSHR, 13).sub(EpochUnits.mulHalves(hour, 439_453_125));
    return hour.sub(rest.lanewise(LSHR, 63));
  }

  static LongVector minuteNanoOfDayHalves(LongVector nano) {
    // floor(2^64 / hour): the estimate is the hour or one less, so what is left has 60 minutes too.
    LongVector hour = EpochUnits.mulHalves(nano.lanewise(LSHR, 32), 5_124_095).lanewise(LSHR, 32);
    LongVector rest = nano.lanewise(LSHR, 11).sub(EpochUnits.mulHalves(hour, 1_757_812_500));
    return below60(divide(rest, 2_459_565_877L, 56));
  }

  static LongVector secondNanoOfDayHalves(LongVector nano) {
    // The same with minutes, and at most 64 seconds.
    LongVector minute = EpochUnits.mulHalves(nano.lanewise(LSHR, 32), 307_445_734)
        .lanewise(LSHR, 32);
    LongVector rest = nano.lanewise(LSHR, 9).sub(EpochUnits.mulHalves(minute, 117_187_500));
    return below60(divide(rest, 144_115_189, 48));
  }

  /** {@code x + 2^63} in units of {@code 2^shift}, less all its days or all but one, and more. */
  private static LongVector lessDays(LongVector micro, int shift, long unitsPerDay, long ahead) {
    LongVector u = micro.lanewise(XOR, Long.MIN_VALUE);
    LongVector day = EpochUnits.mulHalves(u.lanewise(LSHR, 32), 3_416_063_717L).lanewise(LSHR, 36);
    return u.lanewise(LSHR, shift).sub(EpochUnits.mulHalves(day, unitsPerDay)).add(ahead);
  }

  /** {@code n multiplier >>> shift}. C2 sees by the {@code and} that {@code n} is below 2^32. */
  private static LongVector divide(LongVector n, long multiplier, int shift) {
    return EpochUnits.mulHalves(n.and(LOW32), multiplier).lanewise(LSHR, shift);
  }

  /** {@code n} modulo {@code d}; {@code n} comes from a shift by 32 or more. */
  private static LongVector rest(LongVector n, long multiplier, long d) {
    LongVector whole = EpochUnits.mulHalves(n, multiplier).lanewise(LSHR, 32);
    return n.sub(EpochUnits.mulHalves(whole, d));
  }

  /** {@code n} modulo 60, {@code n} below 120. {@code n - 60} is a great unsigned int below 60. */
  private static LongVector below60(LongVector n) {
    return n.reinterpretAsInts().lanewise(UMIN, n.sub(60).reinterpretAsInts())
        .reinterpretAsLongs();
  }

  // ---------------------------------------------------------------------------------------------
  // A double of the bits, and one product

  static LongVector dayMicrosDoubles(LongVector micro) {
    // Bit 50 is the sign, so flipped it stands for 2^50 more.
    LongVector bits = micro.lanewise(LSHR, 13).lanewise(XOR, ONE_BITS | 1L << 50);
    return nearest(bits, 0x1p50 + 5_273_437, 1.0 / 10_546_875);
  }

  static LongVector hourMicrosDoubles(LongVector micro) {
    return turned(lessTurns(micro, 10, 41, 2_109_375_000), HOUR_AHEAD, 30, HOUR_SCALE, 8, 24);
  }

  static LongVector minuteMicrosDoubles(LongVector micro) {
    return turned(lessTurns(micro, 8, 36, 267_187_500), MINUTE_AHEAD, 26, MINUTE_SCALE, 2, 60);
  }

  static LongVector secondMicrosDoubles(LongVector micro) {
    return turned(lessTurns(micro, 6, 38, 4_294_687_500L), SECOND_AHEAD, 23, SECOND_SCALE, 4, 60);
  }

  static LongVector hourMicroOfDayDoubles(LongVector micro) {
    return nearest(micro.lanewise(LSHR, 10).add(ONE_BITS), 1_757_812, 1.0 / 3_515_625);
  }

  static LongVector minuteMicroOfDayDoubles(LongVector micro) {
    return turned(micro.lanewise(LSHR, 8), 0, 26, MINUTE_SCALE, 2, 60);
  }

  static LongVector secondMicroOfDayDoubles(LongVector micro) {
    return turned(micro.lanewise(LSHR, 6), 0, 23, SECOND_SCALE, 4, 60);
  }

  static LongVector hourNanoOfDayDoubles(LongVector nano) {
    return nearest(nano.lanewise(LSHR, 13).add(ONE_BITS), 219_726_562, 1.0 / 439_453_125);
  }

  static LongVector minuteNanoOfDayDoubles(LongVector nano) {
    return turned(nano.lanewise(LSHR, 11), 0, 32, MINUTE_SCALE_NANOS, 1, 60);
  }

  static LongVector secondNanoOfDayDoubles(LongVector nano) {
    return turned(nano.lanewise(LSHR, 9), 0, 29, SECOND_SCALE_NANOS, 2, 60);
  }

  /** {@code w} of the class comment, {@code turns} being the units in the whole turns of 2^high. */
  private static LongVector lessTurns(LongVector micro, int shift, int high, long turns) {
    LongVector u = micro.lanewise(XOR, Long.MIN_VALUE);
    return u.lanewise(LSHR, shift).sub(EpochUnits.mulHalves(u.lanewise(LSHR, high), turns));
  }

  /** Which of the {@code parts} of its turn {@code w + ahead} is in. */
  private static LongVector turned(
      LongVector w, long ahead, int fraction, double scale, double least, long parts) {
    // ONE * scale is exact, and so are the difference and the sum: each is a multiple of its own
    // last place.
    LongVector bits = w.add(ONE_BITS + ahead).reinterpretAsDoubles().mul(scale)
        .add(ONE - ONE * scale + least).reinterpretAsLongs();
    return EpochUnits.mulHalves(bits.and((1L << fraction) - 1), parts).lanewise(LSHR, fraction);
  }

  /** The whole number nearest to {@code (v - half) inverse}, of the bits of {@code 2^52 + v}. */
  private static LongVector nearest(LongVector bits, double half, double inverse) {
    return bits.reinterpretAsDoubles().sub(ONE + half).mul(inverse).add(SplitNanos.SHIFT)
        .reinterpretAsLongs().sub(SplitNanos.SHIFT_BITS);
  }

  // ---------------------------------------------------------------------------------------------
  // Half the divisor first, as Varka divides

  static LongVector dayMicrosHalfFirst(LongVector micro) {
    LongVector v = micro.lanewise(ASHR, 13);
    return halfFirst(v.add(v.lanewise(ASHR, 63).and(1 - 10_546_875)), 10_546_875);
  }

  static LongVector hourMicrosHalfFirst(LongVector micro) {
    return halfFirst(microOfDay(micro), MICROS_PER_HOUR);
  }

  static LongVector minuteMicrosHalfFirst(LongVector micro) {
    return restOf60(microOfDay(micro), MICROS_PER_MINUTE);
  }

  static LongVector secondMicrosHalfFirst(LongVector micro) {
    return restOf60(microOfDay(micro), MICROS_PER_SECOND);
  }

  private static LongVector microOfDay(LongVector micro) {
    return micro.sub(dayMicrosHalfFirst(micro).mul(MICROS_PER_DAY));
  }

  /** The units in a value within a day, modulo 60. */
  static LongVector restOf60(LongVector ofDay, long unit) {
    LongVector n = halfFirst(ofDay, unit);
    // halfFirst(n, 60), written out: after the microsecond of the day, a third call would be past
    // the size of a graph at which C2 stops inlining (NanosFormsState).
    LongVector sign = n.lanewise(ASHR, 63);
    return n.sub(n.lanewise(XOR, sign).sub(sign).lanewise(OR, ONE_BITS).reinterpretAsDoubles()
        .sub(ONE).sub(29.5).div(60).add(SplitNanos.SHIFT).reinterpretAsLongs()
        .sub(SplitNanos.SHIFT_BITS).lanewise(XOR, sign).sub(sign).mul(60));
  }

  /** {@code v / d}, truncated, for {@code v} under 2^52 either way and {@code d} of 2 or more. */
  static LongVector halfFirst(LongVector v, long d) {
    LongVector sign = v.lanewise(ASHR, 63);
    return v.lanewise(XOR, sign).sub(sign).lanewise(OR, ONE_BITS).reinterpretAsDoubles()
        .sub(ONE).sub((d - 1) / 2.0).div((double) d).add(SplitNanos.SHIFT).reinterpretAsLongs()
        .sub(SplitNanos.SHIFT_BITS).lanewise(XOR, sign).sub(sign);
  }
}

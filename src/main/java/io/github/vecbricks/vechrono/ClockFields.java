/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static jdk.incubator.vector.VectorOperators.LSHR;
import static jdk.incubator.vector.VectorOperators.XOR;

import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorOperators;

/**
 * The day, and the hour, minute and second of it, for values in seconds, micros or nanos. Two ways
 * to them, neither with a mask or a conversion between long and double, which two long lanes lack
 * on x86 without AVX-512:
 *
 * <ul>
 *   <li>A count of seconds gives the second of the day, 0 to 86,399, and that gives the field.
 *   <li>A count of micros gives each field by itself, as a fraction of a turn. So does the
 *       nanosecond of the day, which any long of nanos gives first.
 * </ul>
 *
 * <p>{@code ClockFormsBenchmark} set the second way beside the first, which micros and nanos had
 * too, and it was the faster in every row ({@code bench/results/README.md}). No row has a count of
 * seconds.
 *
 * <p><b>The day.</b> No vector instruction divides longs. A day is a power of two times an odd
 * number {@code D} of the units: 675 times 2^7 seconds, 10,546,875 times 2^13 micros, 1,318,359,375
 * times 2^16 nanos. So the day of a value {@code x} is {@code floorDiv(v, D)} of {@code v = x >>
 * k}, and {@code v} is short enough for a double to hold it. With {@code v = D d + r} and {@code r}
 * from 0 to {@code D - 1}, {@code (v - (D - 1) / 2) / D} is {@code d} and at most {@code 1/2 - 1/(2
 * D)} either way, so its nearest whole number is {@code d}, with no correction. The double of
 * {@code v - (D - 1) / 2} is exact, and two roundings, of {@code 1 / D} and of the product, leave
 * an error of less than {@code |d| 2^-52}, which is under {@code 1/(2 D)} for each unit:
 *
 * <table>
 *   <caption>The bounds of the estimate</caption>
 *   <tr><th>unit</th><th>the values</th><th>{@code |v|}</th><th>error / {@code 1/(2 D)}</th></tr>
 *   <tr><td>seconds</td><td>{@code LocalDateTime}'s, under 2^55</td><td>under 2^48</td>
 *       <td>under 0.12</td></tr>
 *   <tr><td>micros</td><td>every long</td><td>under 2^50</td><td>under 0.51</td></tr>
 *   <tr><td>nanos</td><td>every long</td><td>under 2^47</td><td>under 0.07</td></tr>
 * </table>
 *
 * <p>The micros become a double in fewer steps: {@code v + 2^50} is not negative, so the bits of
 * 2^52 set over it make the double {@code 2^52 + 2^50 + v}, and one exact subtraction takes away
 * both powers and {@code (D - 1) / 2}.
 *
 * <p>The day times its units, by a long multiply, is then taken from the value, and leaves the
 * second, the microsecond or the nanosecond of the day.
 *
 * <p><b>The fields of a second of the day.</b> The second of the day has 17 bits, so it is divided
 * by 3,600 or 60 as an int, by a multiply and a shift. The long lanes are taken as int lanes, whose
 * upper halves are zero and stay so. The tests run every second of a day.
 *
 * <p><b>A fraction of a turn.</b> The turn of an hour field is a day, of a minute an hour, and of a
 * second a minute: {@code N} units of {@code 2^s}. Take {@code u = x + 2^63} apart at bit {@code
 * b}, and let {@code c} be the units in the whole turns that {@code 2^(b - s)} holds. Then {@code w
 * = (u >>> s) - (u >>> b) c} is {@code u >>> s} less whole turns, and below 2^49. Added to the bits
 * of 2^52 it is a double, {@code 2^52 + w}. That times {@code 2^j / N}, and a constant, is {@code
 * 2^52} plus {@code w} in turns, with {@code j} bits after the point. The bits above them count
 * whole turns and are cut off, and the fraction times 24 or 60 is the field. {@code j} is 32 or
 * less, so that this product too is of numbers below 2^32, one {@code vpmuludq} ({@link
 * EpochUnits}).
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
 * <p>Micros take any long this way: {@code x + 2^63} is a whole number below 2^64, and {@code
 * ahead} makes up for 2^63 not being whole turns. The nanosecond of the day is below 2^47, so it
 * has no turns to lose first. Its hour is the nearest whole number to {@code (v - (D - 1) / 2) /
 * D}, as the day is, with {@code v} the nanosecond over 2^13 and {@code D} 439,453,125: {@code v}
 * is below 2^34, and the error below {@code 24 * 2^-52}.
 *
 * <p>Elsewhere a long becomes a double, and back, by adding a number whose lowest bit stands for 1:
 * the conversion instructions exist only with AVX-512.
 */
final class ClockFields {

  private static final boolean BIAS_SHORT = Faults.is("clock.dayBiasShort");
  private static final boolean MAGIC_SHORT = Faults.is("clock.hourMagicShort");
  private static final boolean LEAST_LOST = Faults.is("clock.turnLeastLost");

  private static final long SECONDS_PER_DAY = 86_400;
  private static final long MICROS_PER_DAY = 86_400_000_000L;
  private static final long NANOS_PER_DAY = 86_400_000_000_000L;

  /** {@code (D - 1) / 2} of the three units. */
  private static final double SECONDS_HALF = BIAS_SHORT ? 336 : 337;
  private static final double MICROS_HALF = 5_273_437;
  private static final double NANOS_HALF = 659_179_687;

  /** {@code x * 9321 >>> 21} is {@code x / 225} for {@code x} under 5,400. */
  private static final int BY_225 = MAGIC_SHORT ? 9320 : 9321;
  /** {@code x * 34953 >>> 19} is {@code x / 15} for {@code x} under 21,600. */
  private static final int BY_15 = 34_953;
  /** {@code x * 1093 >>> 14} is {@code x / 15} for {@code x} under 360. */
  private static final int BY_15_SHORT = 1093;

  /** 1.5 * 2^52. Added to a whole number under 2^51 either way, it leaves it in the low bits. */
  private static final double SHIFT = 0x1.8p52;
  private static final long SHIFT_BITS = Double.doubleToRawLongBits(SHIFT);

  /** What {@code x + 2^63} lacks of whole days, hours and minutes, in 2^10, 2^8 and 2^6 micros. */
  static final long HOUR_AHEAD = 70_259_008;
  static final long MINUTE_AHEAD = 13_848_532;
  static final long SECOND_AHEAD = 81_628;

  /** {@code 2^j / N}, as in the table. */
  private static final double HOUR_SCALE = 0x1p30 / 84_375_000;
  static final double MINUTE_SCALE = Math.nextUp(0x1p26 / 14_062_500);
  static final double SECOND_SCALE = 0x1p23 / 937_500;
  private static final double MINUTE_SCALE_NANOS = 0x1p32 / 1_757_812_500;
  private static final double SECOND_SCALE_NANOS = 0x1p29 / 117_187_500;

  /** 2^52, whose low bits hold a whole number that is added to them, and its bits. */
  static final double ONE = 0x1p52;
  static final long ONE_BITS = Double.doubleToRawLongBits(ONE);

  private ClockFields() {}

  /** The day of a count of seconds since the epoch, {@code floorDiv(second, 86400)}. */
  static LongVector day(LongVector second) {
    return quotient(second.lanewise(VectorOperators.ASHR, 7), SECONDS_HALF, 1.0 / 675);
  }

  /** The day of a count of microseconds since the epoch. */
  static LongVector dayMicros(LongVector micro) {
    // Bit 50 is the sign, so flipped it stands for 2^50 more.
    LongVector bits = micro.lanewise(LSHR, 13).lanewise(XOR, ONE_BITS | 1L << 50);
    return nearest(bits, 0x1p50 + MICROS_HALF, 1.0 / 10_546_875);
  }

  /** The day of a count of nanoseconds since the epoch. */
  static LongVector dayNanos(LongVector nano) {
    return quotient(nano.lanewise(VectorOperators.ASHR, 16), NANOS_HALF, 1.0 / 1_318_359_375);
  }

  /** The second of the day of a count of seconds, {@code floorMod(second, 86400)}. */
  static LongVector secondOfDay(LongVector second) {
    return second.sub(day(second).mul(SECONDS_PER_DAY));
  }

  /** The microsecond of the day of a count of microseconds, {@code floorMod} by a day of them. */
  static LongVector microOfDay(LongVector micro) {
    return micro.sub(dayMicros(micro).mul(MICROS_PER_DAY));
  }

  /** The nanosecond of the day of a count of nanoseconds. */
  static LongVector nanoOfDay(LongVector nano) {
    return nano.sub(dayNanos(nano).mul(NANOS_PER_DAY));
  }

  /** The hour of a second of the day. */
  static LongVector hour(LongVector secondOfDay) {
    // 3,600 is 225 times 16.
    return secondOfDay.lanewise(VectorOperators.LSHR, 4).reinterpretAsInts().mul(BY_225)
        .lanewise(VectorOperators.LSHR, 21).reinterpretAsLongs();
  }

  /** The minute of the hour of a second of the day. */
  static LongVector minute(LongVector secondOfDay) {
    IntVector minuteOfDay = secondOfDay.lanewise(VectorOperators.LSHR, 2).reinterpretAsInts()
        .mul(BY_15).lanewise(VectorOperators.LSHR, 19);
    IntVector hour = minuteOfDay.lanewise(VectorOperators.LSHR, 2).mul(BY_15_SHORT)
        .lanewise(VectorOperators.LSHR, 14);
    return minuteOfDay.sub(hour.mul(60)).reinterpretAsLongs();
  }

  /** The second of the minute of a second of the day. */
  static LongVector second(LongVector secondOfDay) {
    IntVector of = secondOfDay.reinterpretAsInts();
    IntVector minuteOfDay = of.lanewise(VectorOperators.LSHR, 2).mul(BY_15)
        .lanewise(VectorOperators.LSHR, 19);
    return of.sub(minuteOfDay.mul(60)).reinterpretAsLongs();
  }

  /** The hour of a count of microseconds since the epoch. */
  static LongVector hourMicros(LongVector micro) {
    return turned(lessTurns(micro, 10, 41, 2_109_375_000), HOUR_AHEAD, 30, HOUR_SCALE, 8, 24);
  }

  /** The minute of the hour of a count of microseconds since the epoch. */
  static LongVector minuteMicros(LongVector micro) {
    return turned(lessTurns(micro, 8, 36, 267_187_500), MINUTE_AHEAD, 26, MINUTE_SCALE, 2, 60);
  }

  /** The second of the minute of a count of microseconds since the epoch. */
  static LongVector secondMicros(LongVector micro) {
    return turned(lessTurns(micro, 6, 38, 4_294_687_500L), SECOND_AHEAD, 23, SECOND_SCALE, 4, 60);
  }

  /** The hour of a nanosecond of the day. */
  static LongVector hourNanoOfDay(LongVector nano) {
    return nearest(nano.lanewise(LSHR, 13).add(ONE_BITS), 219_726_562, 1.0 / 439_453_125);
  }

  /** The minute of the hour of a nanosecond of the day. */
  static LongVector minuteNanoOfDay(LongVector nano) {
    return turned(nano.lanewise(LSHR, 11), 0, 32, MINUTE_SCALE_NANOS, 1, 60);
  }

  /** The second of the minute of a nanosecond of the day. */
  static LongVector secondNanoOfDay(LongVector nano) {
    return turned(nano.lanewise(LSHR, 9), 0, 29, SECOND_SCALE_NANOS, 2, 60);
  }

  /** {@code w} of the class comment, {@code turns} being the units in the whole turns of 2^high. */
  private static LongVector lessTurns(LongVector micro, int shift, int high, long turns) {
    LongVector u = micro.lanewise(XOR, Long.MIN_VALUE);
    return u.lanewise(LSHR, shift).sub(EpochUnits.mulHalves(u.lanewise(LSHR, high), turns));
  }

  /** Which of the {@code parts} of its turn {@code w + ahead} is in. */
  static LongVector turned(
      LongVector w, long ahead, int fraction, double scale, double least, long parts) {
    // ONE * scale is exact, and so are the difference and the sum: each is a multiple of its own
    // last place.
    LongVector bits = w.add(ONE_BITS + ahead).reinterpretAsDoubles().mul(scale)
        .add(ONE - ONE * scale + (LEAST_LOST ? 0 : least)).reinterpretAsLongs();
    return EpochUnits.mulHalves(bits.and((1L << fraction) - 1), parts).lanewise(LSHR, fraction);
  }

  /** The whole number nearest to {@code (v - half) inverse}, of the bits of {@code 2^52 + v}. */
  static LongVector nearest(LongVector bits, double half, double inverse) {
    return bits.reinterpretAsDoubles().sub(ONE + half).mul(inverse).add(SHIFT)
        .reinterpretAsLongs().sub(SHIFT_BITS);
  }

  /**
   * {@code floorDiv(v, D)} for {@code half} of {@code (D - 1) / 2} and {@code inverse} of
   * {@code 1 / D}. {@code v} is under 2^51 either way; the error bound is the caller's to show.
   */
  static LongVector quotient(LongVector v, double half, double inverse) {
    DoubleVector d = v.add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT);
    return d.sub(half).mul(inverse).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
  }
}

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
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorOperators;

/**
 * The hour, minute and second of a day, for values in seconds, micros or nanos: first the second of
 * the day, 0 to 86,399, and then the field of it.
 *
 * <p><b>The second of the day.</b> No vector instruction divides longs. A day is a power of two
 * times an odd number {@code D} of the units: 675 times 2^7 seconds, 10,546,875 times 2^13 micros,
 * 1,318,359,375 times 2^16 nanos. So the day of a value {@code x} is {@code floorDiv(v, D)} of
 * {@code v = x >> k}, and {@code v} is short enough for a double to hold it. With {@code v = D d +
 * r} and {@code r} from 0 to {@code D - 1}, {@code (v - (D - 1) / 2) / D} is {@code d} and at most
 * {@code 1/2 - 1/(2 D)} either way, so its nearest whole number is {@code d}, with no correction.
 * The double of {@code v - (D - 1) / 2} is exact, and two roundings, of {@code 1 / D} and of the
 * product, leave an error of less than {@code |d| 2^-52}, which is under {@code 1/(2 D)} for each
 * unit:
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
 * <p>Seconds then take the day back with a long multiply. Micros and nanos do the same, and divide
 * what is left, which a double holds exactly, by the units of a second in the same way. The divisor
 * is even there, so half a unit less than half of it is taken away; the quotient is under 86,400.
 *
 * <p><b>The fields.</b> The second of the day has 17 bits, so it is divided by 3,600 or 60 as an
 * int, by a multiply and a shift. The long lanes are taken as int lanes, whose upper halves are
 * zero and stay so. The tests run every second of a day.
 *
 * <p>A long becomes a double, and back, by adding a number whose lowest bit stands for 1: the
 * conversion instructions exist only with AVX-512.
 */
final class ClockFields {

  private static final boolean BIAS_SHORT = Faults.is("clock.dayBiasShort");
  private static final boolean MAGIC_SHORT = Faults.is("clock.hourMagicShort");

  private static final long SECONDS_PER_DAY = 86_400;
  private static final long MICROS_PER_DAY = 86_400_000_000L;
  private static final long NANOS_PER_DAY = 86_400_000_000_000L;

  /** {@code (D - 1) / 2} of the three units, and of a second in micros and nanos. */
  private static final double SECONDS_HALF = BIAS_SHORT ? 336 : 337;
  private static final double MICROS_HALF = 5_273_437;
  private static final double NANOS_HALF = 659_179_687;
  private static final double MICROS_OF_SECOND_HALF = 499_999.5;
  private static final double NANOS_OF_SECOND_HALF = 499_999_999.5;

  /** {@code x * 9321 >>> 21} is {@code x / 225} for {@code x} under 5,400. */
  private static final int BY_225 = MAGIC_SHORT ? 9320 : 9321;
  /** {@code x * 34953 >>> 19} is {@code x / 15} for {@code x} under 21,600. */
  private static final int BY_15 = 34_953;
  /** {@code x * 1093 >>> 14} is {@code x / 15} for {@code x} under 360. */
  private static final int BY_15_SHORT = 1093;

  /** 1.5 * 2^52. Added to a whole number under 2^51 either way, it leaves it in the low bits. */
  private static final double SHIFT = 0x1.8p52;
  private static final long SHIFT_BITS = Double.doubleToRawLongBits(SHIFT);

  private ClockFields() {}

  /** The day of a count of seconds since the epoch, {@code floorDiv(second, 86400)}. */
  static LongVector day(LongVector second) {
    return quotient(second.lanewise(VectorOperators.ASHR, 7), SECONDS_HALF, 1.0 / 675);
  }

  /** The day of a count of microseconds since the epoch. */
  static LongVector dayMicros(LongVector micro) {
    return quotient(micro.lanewise(VectorOperators.ASHR, 13), MICROS_HALF, 1.0 / 10_546_875);
  }

  /** The day of a count of nanoseconds since the epoch. */
  static LongVector dayNanos(LongVector nano) {
    return quotient(nano.lanewise(VectorOperators.ASHR, 16), NANOS_HALF, 1.0 / 1_318_359_375);
  }

  /** The second of the day of a count of seconds, {@code floorMod(second, 86400)}. */
  static LongVector secondOfDay(LongVector second) {
    return second.sub(day(second).mul(SECONDS_PER_DAY));
  }

  /** The second of the day of a count of microseconds. */
  static LongVector secondOfDayMicros(LongVector micro) {
    return quotient(microOfDay(micro), MICROS_OF_SECOND_HALF, 1.0 / 1_000_000);
  }

  /** The microsecond of the day of a count of microseconds, {@code floorMod} by a day of them. */
  static LongVector microOfDay(LongVector micro) {
    return micro.sub(dayMicros(micro).mul(MICROS_PER_DAY));
  }

  /** The second of the day of a count of nanoseconds. */
  static LongVector secondOfDayNanos(LongVector nano) {
    return quotient(nanoOfDay(nano), NANOS_OF_SECOND_HALF, 1.0 / 1_000_000_000);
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

  /**
   * {@code floorDiv(v, D)} for {@code half} of {@code (D - 1) / 2} and {@code inverse} of
   * {@code 1 / D}. {@code v} is under 2^51 either way; the error bound is the caller's to show.
   */
  static LongVector quotient(LongVector v, double half, double inverse) {
    DoubleVector d = v.add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT);
    return d.sub(half).mul(inverse).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
  }
}

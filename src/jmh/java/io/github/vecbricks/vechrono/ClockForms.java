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
 * <p><b>{@code Doubles}</b>, a fraction of a turn, is what {@link ClockFields} has now, and the
 * proof is there. Here are its forms for the microsecond of the day, which the library has no use
 * for. The hour is the nearest whole number, as the day is there.
 *
 * <p><b>{@code Today}</b> is the form of {@link ClockFields} before, for micros: the day, the
 * second of the day by a second division, and the field of that. What is left of the day is divided
 * as the day is, but the divisor is even, so half a unit less than half of it is taken away.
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

  private static final double ONE = ClockFields.ONE;
  private static final long ONE_BITS = ClockFields.ONE_BITS;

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
    LongVector n = lessDays(micro, 10, 84_375_000, ClockFields.HOUR_AHEAD);
    return rest(divide(n, 160_127_987, 49), 178_956_971, 24);
  }

  static LongVector minuteMicrosHalves(LongVector micro) {
    LongVector n = lessDays(micro, 8, 337_500_000, ClockFields.MINUTE_AHEAD);
    return rest(divide(n, 600_479_951, 47), 71_582_789, 60);
  }

  static LongVector secondMicrosHalves(LongVector micro) {
    LongVector n = lessDays(micro, 6, 1_350_000_000, ClockFields.SECOND_AHEAD);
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
  // The fraction of a turn, as the library has it

  static LongVector hourMicroOfDayDoubles(LongVector micro) {
    return ClockFields.nearest(micro.lanewise(LSHR, 10).add(ONE_BITS), 1_757_812, 1.0 / 3_515_625);
  }

  static LongVector minuteMicroOfDayDoubles(LongVector micro) {
    return ClockFields.turned(micro.lanewise(LSHR, 8), 0, 26, ClockFields.MINUTE_SCALE, 2, 60);
  }

  static LongVector secondMicroOfDayDoubles(LongVector micro) {
    return ClockFields.turned(micro.lanewise(LSHR, 6), 0, 23, ClockFields.SECOND_SCALE, 4, 60);
  }

  // ---------------------------------------------------------------------------------------------
  // The second of the day first, as the library had it

  static LongVector dayMicrosToday(LongVector micro) {
    return ClockFields.quotient(micro.lanewise(ASHR, 13), 5_273_437, 1.0 / 10_546_875);
  }

  static LongVector hourMicrosToday(LongVector micro) {
    return ClockFields.hour(secondOfDayMicrosToday(micro));
  }

  static LongVector minuteMicrosToday(LongVector micro) {
    return ClockFields.minute(secondOfDayMicrosToday(micro));
  }

  static LongVector secondMicrosToday(LongVector micro) {
    return ClockFields.second(secondOfDayMicrosToday(micro));
  }

  private static LongVector secondOfDayMicrosToday(LongVector micro) {
    LongVector ofDay = micro.sub(dayMicrosToday(micro).mul(MICROS_PER_DAY));
    return ClockFields.quotient(ofDay, 499_999.5, 1.0 / MICROS_PER_SECOND);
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

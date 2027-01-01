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
 * How many days a day moves when months or years are added to it, for days since 1970-01-01. The
 * result is a difference of days, so a value in any unit of time adds it, and its time of day
 * stays. Every day of {@code LocalDate} is taken, with every amount whose result is one too.
 *
 * <p>The day is split as in {@link CalendarFields}: the era of 400 years, the March-based year of
 * the era and the day of that year. The sum is made in the same calendar, in which February is the
 * last month, so that no step asks whether a month is before March.
 *
 * <p><b>Months.</b> With {@code m} the month of the era, {@code 12 year + month}, from 0 to 4,799,
 * {@code m + months} is split by {@code floorDiv} and {@code floorMod} by 4,800: whole eras, each
 * of 146,097 days, and a month of an era again. The day is then
 *
 * <pre>min(min(start(month) + d, start(month + 1) - 1), 364 + leap)</pre>
 *
 * <p>of the new March-based year, where {@code d} is the day of the month less 1 and
 * {@code start(month) = (979 month + 18) >>> 5} is the day of the year on which a month starts. The
 * first {@code min} keeps the day in its month. The {@code start} of a thirteenth month is 367, so
 * it does not limit February; the second {@code min} does, by the last day of the year, and no
 * other month reaches that day.
 *
 * <p><b>Years.</b> A date has the same day number in every March-based year, and only 29 February,
 * the last, is not in every year. So the month is not needed: the year of the era plus
 * {@code years} is split by 400, and the day is {@code min(day, 364 + leap)}.
 *
 * <p><b>The steps.</b> The leap flag is {@link CalendarFields}' hash, asked of the year after the
 * March-based one, from 1 to 400, which has its February. The day of the era on which year {@code
 * y} starts is {@code 365 y + y / 4 - y / 100}. {@code y / 100} is {@code 41 y >>> 12}, right for
 * {@code y} under 1,099, and {@code m / 12} is {@code 43,691 m >>> 19}, right for every {@code m}
 * here. The products that a right shift follows are under 2^31. Those of the hash and of the eras
 * are taken modulo 2^32, which is enough, since what is left of each is an int. The tests compare
 * every day of an era, each with a random amount, with {@code java.time}.
 *
 * <p><b>The eras</b> of a sum {@code x} are found as the era of a day is, in doubles ({@link
 * ClockFields#quotient}, written out). {@code (x - (D - 1) / 2) / D} is at most {@code 1/2 - 1/(2
 * D)} from the quotient {@code q}, {@code D} being 4,800 or 400, and {@code 1/(2 D)} is over 2^-14.
 * The roundings of {@code 1 / D} and of the product are off by less than {@code (|q| + 1) 2^-51}.
 * A sum that stays in {@code LocalDate}'s years has {@code |q|} under 2^24, so the nearest whole
 * number is {@code q}.
 *
 * <p>A form calls no helper after {@code marchDate}, and neither a mask nor a branch is made: see
 * "What C2 inlines" in {@link CalendarFields}.
 */
final class CalendarSums {

  private static final boolean MONTH_END_LATE = Faults.is("calendarSums.monthEndLate");
  private static final boolean LEAP_DAY_KEPT = Faults.is("calendarSums.leapDayKept");
  private static final boolean ERA_LATE = Faults.is("calendarSums.eraLate");

  private static final long LOW32 = 0xFFFF_FFFFL;

  private static final int ERA_MONTHS = 4800;
  private static final double ERA_MONTHS_HALF = ERA_LATE ? 2400.5 : 2399.5;
  private static final int ERA_YEARS = 400;
  private static final double ERA_YEARS_HALF = ERA_LATE ? 200.5 : 199.5;

  /** {@code m * 43691 >>> 19} is {@code m / 12} for a month of an era. */
  private static final int BY_12 = 43_691;
  /** {@code y * 41 >>> 12} is {@code y / 100} for a year of an era. */
  private static final int BY_100 = 41;

  /** {@code month * 979 + 18 >>> 5} is the day of the March-based year on which a month starts. */
  private static final int START_M = 979;
  private static final int START_ADD = 18;
  private static final int START_K = 5;
  /** With this it is the month's last day: the start of the next month, less 1. */
  private static final int END_ADD = START_M + START_ADD - (MONTH_END_LATE ? 0 : 1 << START_K);

  /** The last day of a March-based year with no leap day. */
  private static final int LAST_DAY = LEAP_DAY_KEPT ? 365 : 364;

  private CalendarSums() {}

  /** The days from each day to {@code LocalDate.plusMonths(months)} of it. */
  static LongVector months(LongVector epochDay, LongVector months) {
    LongVector march = epochDay.add(CalendarFields.MARCH_EPOCH_SHIFT);
    IntVector dayOfEra = CalendarFields.dayOfEra(march, CalendarFields.era(march));
    IntVector date = CalendarFields.marchDate(dayOfEra);
    // No helper from here on. The month, 3 to 14, and the day of the month less 1.
    IntVector numerator = date.and(CalendarFields.DAY_MASK)
        .mul(CalendarFields.MONTH_NUM_M).add(CalendarFields.MONTH_NUM_ADD);
    IntVector dayOfMonth = numerator.and(0xFFFF).mul(CalendarFields.DOM_M)
        .lanewise(VectorOperators.LSHR, CalendarFields.DOM_K);
    IntVector monthOfEra = date.lanewise(VectorOperators.LSHR, CalendarFields.DAY_BITS).mul(12)
        .add(numerator.lanewise(VectorOperators.LSHR, CalendarFields.MONTH_NUM_K)).sub(3);
    LongVector sum = monthOfEra.reinterpretAsLongs().and(LOW32).add(months);
    DoubleVector sumDouble =
        sum.add(SplitNanos.SHIFT_BITS).reinterpretAsDoubles().sub(SplitNanos.SHIFT);
    LongVector eras = sumDouble.sub(ERA_MONTHS_HALF).mul(1.0 / ERA_MONTHS)
        .add(SplitNanos.SHIFT).reinterpretAsLongs().sub(SplitNanos.SHIFT_BITS);
    IntVector toMonthOfEra =
        sum.reinterpretAsInts().sub(eras.reinterpretAsInts().mul(ERA_MONTHS));
    IntVector year = toMonthOfEra.mul(BY_12).lanewise(VectorOperators.LSHR, 19);
    IntVector month = toMonthOfEra.sub(year.mul(12)).mul(START_M);
    IntVector hash = year.add(1).mul(CalendarFields.LEAP_M).and(CalendarFields.LEAP_MASK);
    IntVector leap = hash.sub(CalendarFields.LEAP_MAX + 1).and(hash.not())
        .lanewise(VectorOperators.LSHR, 31);
    IntVector day = month.add(START_ADD).lanewise(VectorOperators.LSHR, START_K).add(dayOfMonth)
        .min(month.add(END_ADD).lanewise(VectorOperators.LSHR, START_K))
        .min(leap.add(LAST_DAY));
    IntVector toDayOfEra = year.mul(365).add(year.lanewise(VectorOperators.LSHR, 2))
        .sub(year.mul(BY_100).lanewise(VectorOperators.LSHR, 12)).add(day);
    return eras.mul(CalendarFields.ERA_DAYS)
        .add(toDayOfEra.reinterpretAsLongs().and(LOW32))
        .sub(dayOfEra.reinterpretAsLongs().and(LOW32));
  }

  /** The days from each day to {@code LocalDate.plusYears(years)} of it. */
  static LongVector years(LongVector epochDay, LongVector years) {
    LongVector march = epochDay.add(CalendarFields.MARCH_EPOCH_SHIFT);
    IntVector dayOfEra = CalendarFields.dayOfEra(march, CalendarFields.era(march));
    IntVector date = CalendarFields.marchDate(dayOfEra);
    // No helper from here on.
    LongVector sum = date.lanewise(VectorOperators.LSHR, CalendarFields.DAY_BITS)
        .reinterpretAsLongs().and(LOW32).add(years);
    DoubleVector sumDouble =
        sum.add(SplitNanos.SHIFT_BITS).reinterpretAsDoubles().sub(SplitNanos.SHIFT);
    LongVector eras = sumDouble.sub(ERA_YEARS_HALF).mul(1.0 / ERA_YEARS)
        .add(SplitNanos.SHIFT).reinterpretAsLongs().sub(SplitNanos.SHIFT_BITS);
    IntVector year = sum.reinterpretAsInts().sub(eras.reinterpretAsInts().mul(ERA_YEARS));
    IntVector hash = year.add(1).mul(CalendarFields.LEAP_M).and(CalendarFields.LEAP_MASK);
    IntVector leap = hash.sub(CalendarFields.LEAP_MAX + 1).and(hash.not())
        .lanewise(VectorOperators.LSHR, 31);
    IntVector day = date.and(CalendarFields.DAY_MASK).min(leap.add(LAST_DAY));
    IntVector toDayOfEra = year.mul(365).add(year.lanewise(VectorOperators.LSHR, 2))
        .sub(year.mul(BY_100).lanewise(VectorOperators.LSHR, 12)).add(day);
    return eras.mul(CalendarFields.ERA_DAYS)
        .add(toDayOfEra.reinterpretAsLongs().and(LOW32))
        .sub(dayOfEra.reinterpretAsLongs().and(LOW32));
  }
}

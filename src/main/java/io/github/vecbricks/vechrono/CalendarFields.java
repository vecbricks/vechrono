/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorOperators;

/**
 * The calendar fields of a day, a count of days since 1970-01-01: the year, the month, the day of
 * the month and the day of the year. The algorithm is that of {@code VarkaChrono} in {@code
 * vecbricks/varka}, ported: the Gregorian calendar repeats every 400 years, an <em>era</em> of
 * 146,097 days, and counted from 1 March a leap day is the last day of its year, so the day of an
 * era gives its year, and the day of that year, by two divisions. What differs from {@code
 * VarkaChrono} is the range, which is every day of {@code LocalDateTime}: years -999,999,999 to
 * 999,999,999, not -12800 to 42400.
 *
 * <p><b>The era.</b> Let {@code z = day + 719,468}, the days since 0000-03-01. Then the era is
 * {@code e = floorDiv(z, D)} with {@code D = 146,097}, and {@link ClockFields#quotient} finds it in
 * doubles. {@code z - 73,048} is exact, since {@code |z|} is under 2^39. The two roundings, of
 * {@code 1 / D} and of the product, leave an error of less than {@code |e| 2^-52}, and {@code |e|}
 * is under 2^22, so under 2^-30; the estimate is at most {@code 1/2 - 1/(2 D)} from {@code e}, and
 * {@code 1/(2 D)} is over 2^-19. So the nearest whole number is {@code e} for every day, with no
 * correction and no guard. A day of {@code LocalDateTime} is within 3.66e11 of 0; {@code e} is
 * within 2.5e6.
 *
 * <p>{@code VarkaChrono} finds the era by a multiply and a shift on int lanes, which holds only for
 * years -12800 to 42400 and needs a guard outside them. This form has no range to guard, so no call
 * declines, every row runs the same instructions, and what is in a lane that is not valid changes
 * no other lane. It is the shift by whole 400-year cycles applied to every lane: the cycles are
 * the era, and they are added back to the year.
 *
 * <p><b>The day of the era</b>, {@code z - e D}, is from 0 to 146,096. The difference is computed
 * in int lanes, modulo 2^32, which is exact since the true value is an int. A long lane is two int
 * lanes: the upper one holds what the same operations make of the upper half, and it is dropped at
 * the end. No int lane carries into the next, so it cannot spoil the lower one.
 *
 * <p><b>Year of the era</b>, through Joffe's Julian map, as {@code VarkaChrono.fromEraJulian} does:
 * <table>
 *   <caption>The two divisions, each by a multiply and a shift, and one carry</caption>
 *   <tr><th>quotient</th><th>computed as</th><th>the largest dividend</th>
 *       <th>first wrong dividend</th></tr>
 *   <tr><td>century: {@code q / 146097}, {@code q = 4 doe + 3}</td>
 *       <td>{@code q * 1837 >>> 28}</td><td>584,387</td><td>2,338,035</td></tr>
 *   <tr><td>year: {@code j / 1461}, {@code j = q + 4 century}</td>
 *       <td>{@code j * 2870 >>> 22}</td><td>584,399</td><td>1,496,507</td></tr>
 * </table>
 * The first wrong dividends are proved by {@code chrono_divide.smt2} of VARKA-242, and every day of
 * an era is held to {@code java.time} by the tests. Both products are under 2^31. The day of the
 * March-based year is what is left of the year, divided by 4; it is from 0 to 365, and January
 * arrives at 306.
 *
 * <p><b>The leap flag</b> is Huffner's hash, as {@code VarkaChrono.isLeapYear}: a year is leap when
 * {@code (y * 1,073,750,999 & 0xC001F00F) <= 126,976}, unsigned, which is exact for y from 0 to
 * 102,499. It is asked of the year of the era, 0 to 399, whose leap years are those of the year,
 * since an era is a multiple of 400. The day of the year needs it only from March to December,
 * where the year of the era is the year's; the length of the month, below, asks another year.
 * The unsigned compare has no mask: with {@code x} the hash, {@code (x - 126,977) & ~x} has its
 * sign set exactly for {@code x} from 0 to 126,976.
 *
 * <p><b>The month and the day of the month</b> are Neri and Schneider's, as {@code VarkaChrono} has
 * them: {@code n = 2141 doy + 197,913} holds in {@code n >>> 16} the month, March being 3, so that
 * January is 13 and February 14, and in {@code (n & 0xFFFF) / 2141} the day of the month less 1.
 * The division is {@code * 31345 >>> 26}, exact below 87,780; the dividend is under 2^16, and the
 * largest product under 2^31. {@code VarkaChrono} checks the two formulas on all 366 days.
 *
 * <p><b>The day of the week</b> is the day of the era's, since 146,097 is a multiple of 7: day 0 of
 * an era is a Wednesday, so the weekday from Monday as 0 is {@code (doe + 2) % 7}. The remainder is
 * {@code VarkaChrono}'s mod 7 ({@code VarkaChronoLowering.emitFloorMod7}): a fold of the bits above
 * the 15th into those below, which keeps the remainder since {@code 2^15} is 1 mod 7, and then
 * {@code v - 7 * (v * 37450 >>> 18)}. {@code VarkaChrono} folds any int twice; here the dividend is
 * at most 146,098, one fold leaves at most 32,771, and the multiply is exact to 32,774.
 *
 * <p><b>The quarter</b> is {@code (month + 2) * 89478486 >>> 28}, a division by 3. <b>The ISO
 * week</b> is that of the Thursday of the day's week, which is always in the week-based year: with
 * {@code t} that Thursday, the year of {@code t} is the week-based year and
 * {@code (dayOfYear(t) - 1) * 293 >>> 11}, plus 1, is the week, the multiply being exact to 684.
 * Both are {@code VarkaChrono}'s. The Thursday's day of the era is the day's plus 3 less its
 * weekday, so the era is found once ({@code thursdayDate}).
 *
 * <p><b>The length of the month</b> is 30, and 1 more where {@code m * 13 + 21 >>> 4} is odd, with
 * {@code m} the month from 3 for March to 14 for February. That is so for the months of 31 days and
 * for no other of the twelve. February then loses 2 days, or 1 in a leap year. It ends the
 * March-based year, so the year asked for the leap flag is the next one, 1 to 400 in the era.
 *
 * <p><b>What C2 inlines.</b> C2 stops inlining a method's calls once the compiled loop has grown
 * past a count of nodes, and a call that it leaves puts its vectors on the heap; the Vector API's
 * own methods are inlined past it. The calendar is near that count. So a form calls {@code era},
 * {@code dayOfEra} and one of {@code marchDate} and {@code thursdayDate}, and no other helper, and
 * what forms share after that is written out in each. Nor does C2 inline a method of more than 325
 * bytes of bytecode, however often it is called, so no form is longer than that. {@code
 * CalendarCallerTest} holds both, and {@code LocalDateCallerTest} and the other {@code
 * Calendar*CallerTest} for their forms.
 *
 * <p>Neither a mask nor a branch is made, since C2 puts a mask of two long lanes on the heap on
 * x86.
 */
final class CalendarFields {

  private static final boolean SHIFT_SHORT = Faults.is("calendar.marchShiftShort");
  private static final boolean JANUARY_LATE = Faults.is("calendar.januaryLate");
  private static final boolean MONTH_TURN_LATE = Faults.is("calendar.monthTurnLate");
  private static final boolean WEEKDAY_SHORT = Faults.is("calendar.weekdayShort");
  private static final boolean THURSDAY_LATE = Faults.is("calendar.thursdayLate");
  private static final boolean LEAP_OF_MARCH_YEAR = Faults.is("calendar.leapOfMarchYear");

  /** Days in 400 years: 400 * 365 and 97 leap days. */
  static final int ERA_DAYS = 146_097;
  /** Days from 0000-03-01 to 1970-01-01. */
  static final long MARCH_EPOCH_SHIFT = SHIFT_SHORT ? 719_467 : 719_468;

  private static final double ERA_HALF = 73_048;
  /** The bits of marchDate's day of the year, below its year. */
  static final int DAY_BITS = 9;
  static final int DAY_MASK = (1 << DAY_BITS) - 1;
  private static final int CENTURY_M = 1837;
  private static final int CENTURY_K = 28;
  private static final int CYCLE_DAYS = 1461;
  private static final int YEAR_M = 2870;
  private static final int YEAR_K = 22;
  /** The day of the March-based year on which January arrives. */
  static final int JANUARY = JANUARY_LATE ? 307 : 306;

  /** The day of the year of 1 March in a common year. */
  private static final int MARCH_FIRST = 60;
  static final int LEAP_M = 1_073_750_999;
  static final int LEAP_MASK = 0xC001F00F;
  static final int LEAP_MAX = 126_976;
  static final int MONTH_NUM_M = 2141;
  static final int MONTH_NUM_ADD = 197_913;
  static final int MONTH_NUM_K = 16;
  static final int DOM_M = 31_345;
  static final int DOM_K = 26;
  /** The last month of the March-based year that is in the same calendar year, December. */
  private static final int DECEMBER = MONTH_TURN_LATE ? 13 : 12;

  /** From the March-based year to the calendar year of its February. */
  private static final int FEBRUARY_YEAR = LEAP_OF_MARCH_YEAR ? 0 : 1;
  /** {@code m * 13 + 21 >>> 4} is odd for a month of 31 days, m from 3 for March to 14. */
  private static final int LONG_MONTH_M = 13;
  private static final int LONG_MONTH_ADD = 21;
  private static final int LONG_MONTH_K = 4;

  /** Day 0 of an era is a Wednesday, two days after a Monday. */
  private static final int ERA_WEEKDAY = WEEKDAY_SHORT ? 1 : 2;
  private static final int MOD7_M = 37_450;
  private static final int MOD7_K = 18;
  private static final int QUARTER_M = 89_478_486;
  private static final int QUARTER_K = 28;
  private static final int WEEK_M = 293;
  private static final int WEEK_K = 11;
  /** The days from Monday to Thursday. */
  private static final int THURSDAY = THURSDAY_LATE ? 4 : 3;

  private CalendarFields() {}

  /** The year of each day since the epoch. */
  static LongVector year(LongVector epochDay) {
    LongVector march = epochDay.add(MARCH_EPOCH_SHIFT);
    LongVector era = era(march);
    IntVector date = marchDate(dayOfEra(march, era));
    // No helper after marchDate: see "What C2 inlines" above.
    IntVector yearOfEra = date.lanewise(VectorOperators.LSHR, DAY_BITS);
    IntVector january = date.and(DAY_MASK).neg().add(JANUARY - 1)
        .lanewise(VectorOperators.LSHR, 31);
    return era.reinterpretAsInts().mul(400).add(yearOfEra).add(january).reinterpretAsLongs()
        .lanewise(VectorOperators.LSHL, 32).lanewise(VectorOperators.ASHR, 32);
  }

  /** The day of the year, 1 to 366, of each day since the epoch. */
  static LongVector dayOfYear(LongVector epochDay) {
    LongVector march = epochDay.add(MARCH_EPOCH_SHIFT);
    IntVector date = marchDate(dayOfEra(march, era(march)));
    IntVector day = date.and(DAY_MASK);
    IntVector hash = date.lanewise(VectorOperators.LSHR, DAY_BITS).mul(LEAP_M).and(LEAP_MASK);
    IntVector leap = hash.sub(LEAP_MAX + 1).and(hash.not()).lanewise(VectorOperators.LSHR, 31);
    // All ones from January on, else 0.
    IntVector january = day.neg().add(JANUARY - 1).lanewise(VectorOperators.ASHR, 31);
    return day.add(MARCH_FIRST).add(january.and(-365))
        .add(leap.lanewise(VectorOperators.AND_NOT, january))
        .reinterpretAsLongs().and(0xFFFF_FFFFL);
  }

  /** The month, 1 to 12, of each day since the epoch. */
  static LongVector month(LongVector epochDay) {
    LongVector march = epochDay.add(MARCH_EPOCH_SHIFT);
    IntVector numerator = marchDate(dayOfEra(march, era(march))).and(DAY_MASK)
        .mul(MONTH_NUM_M).add(MONTH_NUM_ADD);
    IntVector month = numerator.lanewise(VectorOperators.LSHR, MONTH_NUM_K);
    // Twelve off January and February, 13 and 14: all ones under the sign where past December.
    return month.sub(month.neg().add(DECEMBER).lanewise(VectorOperators.ASHR, 31).and(12))
        .reinterpretAsLongs().and(0xFFFF_FFFFL);
  }

  /** The day of the month, 1 to 31, of each day since the epoch. */
  static LongVector dayOfMonth(LongVector epochDay) {
    LongVector march = epochDay.add(MARCH_EPOCH_SHIFT);
    IntVector numerator = marchDate(dayOfEra(march, era(march))).and(DAY_MASK)
        .mul(MONTH_NUM_M).add(MONTH_NUM_ADD);
    return numerator.and(0xFFFF).mul(DOM_M).lanewise(VectorOperators.LSHR, DOM_K).add(1)
        .reinterpretAsLongs().and(0xFFFF_FFFFL);
  }

  /** The length of the month, 28 to 31, of each day since the epoch. */
  static LongVector lengthOfMonth(LongVector epochDay) {
    LongVector march = epochDay.add(MARCH_EPOCH_SHIFT);
    IntVector date = marchDate(dayOfEra(march, era(march)));
    IntVector month = date.and(DAY_MASK).mul(MONTH_NUM_M).add(MONTH_NUM_ADD)
        .lanewise(VectorOperators.LSHR, MONTH_NUM_K);
    IntVector hash = date.lanewise(VectorOperators.LSHR, DAY_BITS).add(FEBRUARY_YEAR)
        .mul(LEAP_M).and(LEAP_MASK);
    IntVector leap = hash.sub(LEAP_MAX + 1).and(hash.not()).lanewise(VectorOperators.LSHR, 31);
    // All ones in February, which is 14 here, else 0.
    IntVector february = month.neg().add(13).lanewise(VectorOperators.ASHR, 31);
    return month.mul(LONG_MONTH_M).add(LONG_MONTH_ADD)
        .lanewise(VectorOperators.LSHR, LONG_MONTH_K).and(1).add(30)
        .sub(leap.neg().add(2).and(february))
        .reinterpretAsLongs().and(0xFFFF_FFFFL);
  }

  /** The day of the week, 1 for Monday to 7 for Sunday, of each day since the epoch. */
  static LongVector dayOfWeek(LongVector epochDay) {
    LongVector march = epochDay.add(MARCH_EPOCH_SHIFT);
    IntVector dayOfEra = dayOfEra(march, era(march));
    IntVector value = dayOfEra.add(ERA_WEEKDAY);
    IntVector folded = value.and(0x7FFF).add(value.lanewise(VectorOperators.LSHR, 15));
    IntVector weekday =
        folded.sub(folded.mul(MOD7_M).lanewise(VectorOperators.LSHR, MOD7_K).mul(7));
    return weekday.add(1).reinterpretAsLongs().and(0xFFFF_FFFFL);
  }

  /** The quarter of the year, 1 to 4, of each day since the epoch. */
  static LongVector quarterOfYear(LongVector epochDay) {
    LongVector march = epochDay.add(MARCH_EPOCH_SHIFT);
    IntVector numerator = marchDate(dayOfEra(march, era(march))).and(DAY_MASK)
        .mul(MONTH_NUM_M).add(MONTH_NUM_ADD);
    IntVector month = numerator.lanewise(VectorOperators.LSHR, MONTH_NUM_K);
    month = month.sub(month.neg().add(DECEMBER).lanewise(VectorOperators.ASHR, 31).and(12));
    return month.add(2).mul(QUARTER_M).lanewise(VectorOperators.LSHR, QUARTER_K)
        .reinterpretAsLongs().and(0xFFFF_FFFFL);
  }

  /** The week of the ISO week-based year, 1 to 53, of each day since the epoch. */
  static LongVector weekOfWeekBasedYear(LongVector epochDay) {
    LongVector march = epochDay.add(MARCH_EPOCH_SHIFT);
    IntVector date = thursdayDate(dayOfEra(march, era(march)));
    // The day of the year of the Thursday.
    IntVector day = date.and(DAY_MASK);
    IntVector hash = date.lanewise(VectorOperators.LSHR, DAY_BITS).mul(LEAP_M).and(LEAP_MASK);
    IntVector leap = hash.sub(LEAP_MAX + 1).and(hash.not()).lanewise(VectorOperators.LSHR, 31);
    IntVector january = day.neg().add(JANUARY - 1).lanewise(VectorOperators.ASHR, 31);
    IntVector dayOfYear = day.add(MARCH_FIRST).add(january.and(-365))
        .add(leap.lanewise(VectorOperators.AND_NOT, january));
    return dayOfYear.sub(1).mul(WEEK_M).lanewise(VectorOperators.LSHR, WEEK_K).add(1)
        .reinterpretAsLongs().and(0xFFFF_FFFFL);
  }

  /** The ISO week-based year of each day since the epoch. */
  static LongVector weekBasedYear(LongVector epochDay) {
    LongVector march = epochDay.add(MARCH_EPOCH_SHIFT);
    LongVector era = era(march);
    IntVector date = thursdayDate(dayOfEra(march, era));
    IntVector yearOfEra = date.lanewise(VectorOperators.LSHR, DAY_BITS);
    IntVector january = date.and(DAY_MASK).neg().add(JANUARY - 1)
        .lanewise(VectorOperators.LSHR, 31);
    return era.reinterpretAsInts().mul(400).add(yearOfEra).add(january).reinterpretAsLongs()
        .lanewise(VectorOperators.LSHL, 32).lanewise(VectorOperators.ASHR, 32);
  }

  /** The era of each count of days since 0000-03-01. */
  static LongVector era(LongVector march) {
    return ClockFields.quotient(march, ERA_HALF, 1.0 / ERA_DAYS);
  }

  /** {@code march - era * ERA_DAYS}, in the lower int lane of each long. */
  static IntVector dayOfEra(LongVector march, LongVector era) {
    return march.reinterpretAsInts().sub(era.reinterpretAsInts().mul(ERA_DAYS));
  }

  /**
   * The March-based year of the era, 0 to 399, and the day of that year, 0 to 365, of each day of
   * an era: {@code yearOfEra << 9 | day}. The julian count is one in which every fourth year is
   * leap: four times the day, plus 3, plus four for each century.
   */
  static IntVector marchDate(IntVector dayOfEra) {
    IntVector quad = dayOfEra.mul(4).add(3);
    IntVector century = quad.mul(CENTURY_M).lanewise(VectorOperators.LSHR, CENTURY_K);
    // The quotient is one short where what is left is ERA_DAYS or more.
    century = century.add(quad.sub(century.mul(ERA_DAYS)).neg().add(ERA_DAYS - 1)
        .lanewise(VectorOperators.LSHR, 31));
    IntVector julian = quad.add(century.mul(4));
    IntVector year = julian.mul(YEAR_M).lanewise(VectorOperators.LSHR, YEAR_K);
    year = year.add(julian.sub(year.mul(CYCLE_DAYS)).neg().add(CYCLE_DAYS - 1)
        .lanewise(VectorOperators.LSHR, 31));
    IntVector day = julian.sub(year.mul(CYCLE_DAYS)).lanewise(VectorOperators.LSHR, 2);
    return year.lanewise(VectorOperators.LSHL, DAY_BITS).add(day);
  }

  /**
   * {@link #marchDate} of the Thursday of the week of each day of an era. It is written out and
   * does not call {@code marchDate}, so that a form makes one call here (see "What C2 inlines").
   * The Thursday is the day plus 3 less its weekday, from 1 to 146,098. Only the last is past the
   * era, and {@code min} takes it for day 146,097, whose date is the one wanted, counted from the
   * same era: year 400, day 1. No Thursday is day 146,097, which is a multiple of 7.
   */
  static IntVector thursdayDate(IntVector dayOfEra) {
    IntVector value = dayOfEra.add(ERA_WEEKDAY);
    IntVector folded = value.and(0x7FFF).add(value.lanewise(VectorOperators.LSHR, 15));
    IntVector weekday =
        folded.sub(folded.mul(MOD7_M).lanewise(VectorOperators.LSHR, MOD7_K).mul(7));
    IntVector thursday = dayOfEra.add(THURSDAY).sub(weekday).min(ERA_DAYS);
    IntVector quad = thursday.mul(4).add(3);
    IntVector century = quad.mul(CENTURY_M).lanewise(VectorOperators.LSHR, CENTURY_K);
    century = century.add(quad.sub(century.mul(ERA_DAYS)).neg().add(ERA_DAYS - 1)
        .lanewise(VectorOperators.LSHR, 31));
    IntVector julian = quad.add(century.mul(4));
    IntVector year = julian.mul(YEAR_M).lanewise(VectorOperators.LSHR, YEAR_K);
    year = year.add(julian.sub(year.mul(CYCLE_DAYS)).neg().add(CYCLE_DAYS - 1)
        .lanewise(VectorOperators.LSHR, 31));
    IntVector day = julian.sub(year.mul(CYCLE_DAYS)).lanewise(VectorOperators.LSHR, 2);
    return year.lanewise(VectorOperators.LSHL, DAY_BITS).add(day);
  }
}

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
 * The whole units from one local time to another, as {@code LocalDateTime.until} counts them:
 * toward zero, and below zero where the end is before the start.
 *
 * <p><b>Two parts.</b> A local time is a count and a rest below one of it: days and the time of the
 * day, or seconds and nanoseconds. The difference of the counts is one too far where the rests
 * differ the other way, and {@link #whole} takes that one back. It asks for the signs alone, so the
 * same steps serve both.
 *
 * <p><b>Months</b> are of two days, not of two local times. {@code java.time} first moves the day
 * of the end toward the start where the time of the day falls short, and then counts a month as
 * whole by the day of the month alone. So from 31 January 12:00 to 1 March 06:00 there is no whole
 * month: the end becomes the last of February, which is before the 31st. The day to give {@link
 * #months} is therefore the start plus the whole days.
 *
 * <p>Each day is split as in {@link CalendarFields}. The two days of an era go through the steps
 * together, one in each int lane of a long lane, so the steps are there once, and C2 has half to
 * inline. With {@code p = 32 month + day}, where the day of the month is from 0 to 30, the whole
 * months are {@code (p2 - p1) / 32} toward zero: the days differ by less than 32, so they only
 * decide whether the last month is whole. The month is counted from March, and is 3 more than it
 * ought to be, as Neri and Schneider's is; the difference loses both.
 *
 * <p>A C program with these operations gave the right count for every day of an era with the days
 * at every turn of a month of an era, and with each day within 800 by seven pairs of times of the
 * day.
 */
final class CalendarUntil {

  private static final boolean AHEAD_LOST = Faults.is("calendarUntil.aheadLost");
  private static final boolean FLOORED = Faults.is("calendarUntil.monthsFloored");
  private static final boolean ERA_SHORT = Faults.is("calendarUntil.eraShort");

  private static final long LOW32 = 0xFFFF_FFFFL;
  /** {@code p} of an era: its months, by the 32 that a month has room for. */
  private static final long ERA_PACKED = (ERA_SHORT ? 4799 : 4800) * 32;

  private CalendarUntil() {}

  /**
   * {@code count} whole units and {@code rest}, a part of one either way, as whole units toward
   * zero.
   */
  static LongVector whole(LongVector count, LongVector rest) {
    // All ones where the count is above 0 and the rest below, and where it is the other way round.
    // The least long is its own negation, so by the sign of -count alone it would be above 0.
    LongVector past = count.neg().and(rest).lanewise(VectorOperators.AND_NOT, count)
        .lanewise(VectorOperators.ASHR, 63);
    LongVector ahead = count.and(rest.neg()).lanewise(VectorOperators.ASHR, 63);
    return count.add(past).sub(AHEAD_LOST ? ahead.and(0) : ahead);
  }

  /** {@code LocalDate.until(end, MONTHS)} of days since the epoch. */
  static LongVector months(LongVector epochDay, LongVector endDay) {
    LongVector march = epochDay.add(CalendarFields.MARCH_EPOCH_SHIFT);
    LongVector endMarch = endDay.add(CalendarFields.MARCH_EPOCH_SHIFT);
    LongVector era = CalendarFields.era(march);
    LongVector endEra = CalendarFields.era(endMarch);
    IntVector dayOfEra = CalendarFields.dayOfEra(march, era);
    IntVector endDayOfEra = CalendarFields.dayOfEra(endMarch, endEra);
    // The start in the lower int lane and the end in the upper one.
    IntVector date = CalendarFields.marchDate(dayOfEra.reinterpretAsLongs().and(LOW32)
        .or(endDayOfEra.reinterpretAsLongs().lanewise(VectorOperators.LSHL, 32))
        .reinterpretAsInts());
    // No helper from here on: see "What C2 inlines" in CalendarFields.
    IntVector numerator = date.and(CalendarFields.DAY_MASK)
        .mul(CalendarFields.MONTH_NUM_M).add(CalendarFields.MONTH_NUM_ADD);
    IntVector dayOfMonth = numerator.and(0xFFFF).mul(CalendarFields.DOM_M)
        .lanewise(VectorOperators.LSHR, CalendarFields.DOM_K);
    LongVector packed = date.lanewise(VectorOperators.LSHR, CalendarFields.DAY_BITS).mul(12)
        .add(numerator.lanewise(VectorOperators.LSHR, CalendarFields.MONTH_NUM_K))
        .mul(32).add(dayOfMonth).reinterpretAsLongs();
    LongVector between = endEra.sub(era).mul(ERA_PACKED)
        .add(packed.lanewise(VectorOperators.LSHR, 32)).sub(packed.and(LOW32));
    return between.add(between.lanewise(VectorOperators.ASHR, 63).and(FLOORED ? 0 : 31))
        .lanewise(VectorOperators.ASHR, 5);
  }
}

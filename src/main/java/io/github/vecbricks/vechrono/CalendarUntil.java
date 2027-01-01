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
 * <p><b>Two parts.</b> A local time is a count and a rest below one of it: days and the time of
 * the day, or seconds and nanoseconds. The difference of the counts is one too far where the rests
 * differ the other way, and {@link #whole} takes that one back. It asks for the signs alone, so
 * the same steps serve both.
 *
 * <p><b>Months</b> are of two days, not of two local times. {@code java.time} first moves the day
 * of the end toward the start where the time of the day falls short, and then counts a month as
 * whole by the day of the month alone. So from 31 January 12:00 to 1 March 06:00 there is no whole
 * month: the end becomes the last of February, which is before the 31st. That day is the start
 * plus the whole days, which {@link #days} has.
 *
 * <p>Each day is split as in {@link CalendarFields}. The two days of an era go through the steps
 * together, one in each int lane of a long lane, so the steps are there once. With {@code p = 32
 * month + day}, where the day of the month is from 0 to 30, the whole months are {@code (p2 - p1)
 * / 32} toward zero: the days differ by less than 32, so they only decide whether the last month
 * is whole. The month is counted from March, and is 3 more than it ought to be, as Neri and
 * Schneider's is; the difference loses both.
 *
 * <p><b>For C2</b> the months are a chain of methods. It inlines no method of more than 325 bytes
 * of bytecode, and none of ours once all that it compiles together has about 50 operations on
 * vectors: see {@link CalendarFields}. In a method with one loop, 18 may come before the call, for
 * an end with nanoseconds. So each method of the chain first calls the one before it, and is its
 * own steps after that, with {@code marchDate} written out. A call returns one vector, so {@link
 * #eras} packs three numbers in a long.
 *
 * <p>C2 may also leave a call of a method that already has large compiled code, by its limit {@code
 * InlineSmallCode}, so what it leaves depends on the order of its compiles. A method that called
 * three loops of days allocated so: C2 compiled one of the loops again as part of it, and left the
 * call of {@link #days} there. With a higher limit it did not.
 *
 * <p>A C program with these operations gave the right count for every day of an era with the days
 * at every turn of a month of an era, with each day within 800 by seven pairs of times of the day,
 * and for 2^27 pairs of any longs of microseconds and of nanoseconds.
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

  /**
   * The whole days, toward zero, from {@code start}, which is of the day {@code day}, to {@code
   * end}. The day of a count is {@code (count >> shift) / (2 half + 1)}, by its inverse, and has
   * {@code perDay} of them.
   */
  static LongVector days(LongVector start, LongVector day, LongVector end, int shift, double half,
      double inverse, long perDay) {
    LongVector days =
        ClockFields.quotient(end.lanewise(VectorOperators.ASHR, shift), half, inverse).sub(day);
    // The difference may pass the ends of a long; less its days it is under a day again.
    LongVector rest = end.sub(start).sub(days.mul(perDay));
    // As in whole, but the days are never the least long.
    LongVector past = days.neg().and(rest).lanewise(VectorOperators.ASHR, 63);
    LongVector ahead = days.and(rest.neg()).lanewise(VectorOperators.ASHR, 63);
    return days.add(past).sub(AHEAD_LOST ? ahead.and(0) : ahead);
  }

  /**
   * {@code eras << 36 | endDayOfEra << 18 | dayOfEra}: the eras between the two days, at most
   * 5,000,000 either way, and the two days of an era, each below 2^18.
   */
  private static LongVector eras(
      LongVector start, LongVector end, int shift, double half, double inverse, long perDay) {
    LongVector day =
        ClockFields.quotient(start.lanewise(VectorOperators.ASHR, shift), half, inverse);
    LongVector days = days(start, day, end, shift, half, inverse, perDay);
    LongVector march = day.add(CalendarFields.MARCH_EPOCH_SHIFT);
    LongVector endMarch = march.add(days);
    LongVector era = march.add(SplitNanos.SHIFT_BITS).reinterpretAsDoubles()
        .sub(SplitNanos.SHIFT + CalendarFields.ERA_HALF).mul(1.0 / CalendarFields.ERA_DAYS)
        .add(SplitNanos.SHIFT).reinterpretAsLongs().sub(SplitNanos.SHIFT_BITS);
    // Still with SHIFT_BITS, whose lowest bit is bit 51: both shifts below drop them.
    LongVector endEra = endMarch.add(SplitNanos.SHIFT_BITS).reinterpretAsDoubles()
        .sub(SplitNanos.SHIFT + CalendarFields.ERA_HALF).mul(1.0 / CalendarFields.ERA_DAYS)
        .add(SplitNanos.SHIFT).reinterpretAsLongs();
    // Each day less its eras' days, with one product for both.
    return march.add(endMarch.lanewise(VectorOperators.LSHL, 18))
        .sub(era.add(endEra.lanewise(VectorOperators.LSHL, 18)).mul(CalendarFields.ERA_DAYS))
        .add(endEra.sub(era).lanewise(VectorOperators.LSHL, 36));
  }

  /** {@code p2 - p1} of the class comment. */
  private static LongVector packed(
      LongVector start, LongVector end, int shift, double half, double inverse, long perDay) {
    LongVector eras = eras(start, end, shift, half, inverse, perDay);
    // The steps of CalendarFields.marchDate, of the start in the lower int lane and the end in the
    // upper one.
    IntVector quad = eras.and(0x3FFFF)
        .or(eras.lanewise(VectorOperators.LSHL, 14).and(0x3FFFFL << 32))
        .reinterpretAsInts().mul(4).add(3);
    IntVector century = quad.mul(CalendarFields.CENTURY_M)
        .lanewise(VectorOperators.LSHR, CalendarFields.CENTURY_K);
    century = century.add(quad.sub(century.mul(CalendarFields.ERA_DAYS)).neg()
        .add(CalendarFields.ERA_DAYS - 1).lanewise(VectorOperators.LSHR, 31));
    IntVector julian = quad.add(century.mul(4));
    IntVector year = julian.mul(CalendarFields.YEAR_M)
        .lanewise(VectorOperators.LSHR, CalendarFields.YEAR_K);
    year = year.add(julian.sub(year.mul(CalendarFields.CYCLE_DAYS)).neg()
        .add(CalendarFields.CYCLE_DAYS - 1).lanewise(VectorOperators.LSHR, 31));
    IntVector numerator = julian.sub(year.mul(CalendarFields.CYCLE_DAYS))
        .lanewise(VectorOperators.LSHR, 2)
        .mul(CalendarFields.MONTH_NUM_M).add(CalendarFields.MONTH_NUM_ADD);
    LongVector packed = year.mul(12)
        .add(numerator.lanewise(VectorOperators.LSHR, CalendarFields.MONTH_NUM_K)).mul(32)
        .add(numerator.and(0xFFFF).mul(CalendarFields.DOM_M)
            .lanewise(VectorOperators.LSHR, CalendarFields.DOM_K)).reinterpretAsLongs();
    return eras.lanewise(VectorOperators.ASHR, 36).mul(ERA_PACKED)
        .add(packed.lanewise(VectorOperators.LSHR, 32)).sub(packed.and(LOW32));
  }

  /** {@code LocalDateTime.until(end, MONTHS)} of counts as {@link #days} has them. */
  static LongVector months(
      LongVector start, LongVector end, int shift, double half, double inverse, long perDay) {
    LongVector between = packed(start, end, shift, half, inverse, perDay);
    return between.add(between.lanewise(VectorOperators.ASHR, 63).and(FLOORED ? 0 : 31))
        .lanewise(VectorOperators.ASHR, 5);
  }
}

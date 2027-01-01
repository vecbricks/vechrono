/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.temporal.ChronoUnit;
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
 *
 * <p><b>The other units</b> are quotients of whole seconds, days or months, by {@link
 * ClockFields#quotient} of the magnitude, since {@code until} rounds toward zero and the quotient
 * down. Every dividend is under 2^40, so by the bound in {@link ClockFields} the error is under
 * 2^-11 of what it may be. The same program held each divisor to both ends of every quotient, or of
 * the first and the last 2^29 where there are more.
 */
final class CalendarUntil {

  private static final boolean AHEAD_LOST = Faults.is("calendarUntil.aheadLost");
  private static final boolean FLOORED = Faults.is("calendarUntil.monthsFloored");
  private static final boolean ERA_SHORT = Faults.is("calendarUntil.eraShort");
  private static final boolean QUOTIENT_FLOORED = Faults.is("calendarUntil.quotientFloored");

  private static final long LOW32 = 0xFFFF_FFFFL;
  /** {@code p} of an era: its months, by the 32 that a month has room for. */
  private static final long ERA_PACKED = (ERA_SHORT ? 4799 : 4800) * 32;

  private static final long NANOS_PER_SECOND = 1_000_000_000;
  private static final long SECONDS_PER_DAY = 86_400;
  /** The day of 0001-01-01, the first of the later of the two eras of {@code ERAS}. */
  private static final long YEAR_1 = -719_162;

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

  /** {@code v / unit} toward zero, for a magnitude under 2^51. */
  private static LongVector towardZero(LongVector v, double half, double inverse) {
    LongVector sign = QUOTIENT_FLOORED ? v.and(0) : v.lanewise(VectorOperators.ASHR, 63);
    return ClockFields.quotient(v.lanewise(VectorOperators.XOR, sign).sub(sign), half, inverse)
        .lanewise(VectorOperators.XOR, sign).sub(sign);
  }

  // ---------------------------------------------------------------------------------------------
  // The arrays of a type

  /**
   * How many of a unit are in a second, for {@code NANOS}, {@code MICROS} and {@code MILLIS}, whose
   * count can be too much for a long. It is 1 for the others, whose count cannot.
   */
  static long perSecond(ChronoUnit unit) {
    return switch (unit) {
      case NANOS -> NANOS_PER_SECOND;
      case MICROS -> 1_000_000;
      case MILLIS -> 1000;
      default -> 1;
    };
  }

  /**
   * {@code LocalDateTime.until} of every row, of two words each, for any unit but {@code FOREVER}.
   * The result may be the array of any of the words. A row whose count no long holds is
   * unspecified, and so is one that is not valid.
   */
  static void until(ChronoUnit unit, long[] second, long[] nano, long[] end, long[] endNano,
      long[] to) {
    switch (unit) {
      case NANOS, MICROS, MILLIS -> parts(second, nano, end, endNano, to, perSecond(unit));
      case SECONDS, MINUTES, HOURS, HALF_DAYS -> seconds(second, nano, end, endNano, to);
      case DAYS, WEEKS -> days(second, nano, end, endNano, to);
      case ERAS -> eras(second, nano, end, endNano, to);
      default -> months(second, nano, end, endNano, to);
    }
    // And then, in the result, the units that are quotients of these.
    switch (unit) {
      case MINUTES -> clock(to, 60);
      case HOURS -> clock(to, 3600);
      case HALF_DAYS -> clock(to, 43_200);
      case WEEKS -> quotients(to, 7);
      case YEARS -> quotients(to, 12);
      case DECADES -> quotients(to, 120);
      case CENTURIES -> quotients(to, 1200);
      case MILLENNIA -> quotients(to, 12_000);
      default -> { }
    }
  }

  // A method for each loop, as in TruncatedTo.

  /** The one place that runs the loop of the parts of a second. */
  private static void parts(long[] second, long[] nano, long[] end, long[] endNano, long[] to,
      long perSecond) {
    Rows.Workspace w = Rows.workspace();
    w.startOfFour(second, nano, end, endNano, to);
    for (boolean more = true; more; more = w.again()) {
      Loops.parts(w.words[0], w.words[1], w.words[2], w.words[4], w.words[3], perSecond,
          NANOS_PER_SECOND / perSecond, w.end);
    }
  }

  /** The one place that runs the loop of the seconds. */
  private static void seconds(long[] second, long[] nano, long[] end, long[] endNano, long[] to) {
    Rows.Workspace w = Rows.workspace();
    w.startOfFour(second, nano, end, endNano, to);
    for (boolean more = true; more; more = w.again()) {
      Loops.seconds(w.words[0], w.words[1], w.words[2], w.words[4], w.words[3], w.end);
    }
  }

  /** The one place that runs the loop of the days. */
  private static void days(long[] second, long[] nano, long[] end, long[] endNano, long[] to) {
    Rows.Workspace w = Rows.workspace();
    w.startOfFour(second, nano, end, endNano, to);
    for (boolean more = true; more; more = w.again()) {
      Loops.days(w.words[0], w.words[1], w.words[2], w.words[4], w.words[3], w.end);
    }
  }

  /** The one place that runs the loop of the months. */
  private static void months(long[] second, long[] nano, long[] end, long[] endNano, long[] to) {
    Rows.Workspace w = Rows.workspace();
    w.startOfFour(second, nano, end, endNano, to);
    for (boolean more = true; more; more = w.again()) {
      Loops.months(w.words[0], w.words[1], w.words[2], w.words[4], w.words[3], w.end);
    }
  }

  /** The one place that runs the loop of the eras. */
  private static void eras(long[] second, long[] nano, long[] end, long[] endNano, long[] to) {
    Rows.Workspace w = Rows.workspace();
    w.startOfFour(second, nano, end, endNano, to);
    for (boolean more = true; more; more = w.again()) {
      Loops.eras(w.words[0], w.words[1], w.words[2], w.words[4], w.words[3], w.end);
    }
  }

  /** Whole seconds to whole units of under a day, in place. */
  private static void clock(long[] to, long unit) {
    Rows.Workspace w = Rows.workspace();
    w.start(to, null, null, to, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.clock(w.words[0], w.words[3], SECONDS_PER_DAY / unit, (unit - 1) / 2.0, 1.0 / unit,
          w.end);
    }
  }

  /** Counts to quotients, in place. */
  private static void quotients(long[] to, long unit) {
    Rows.Workspace w = Rows.workspace();
    w.start(to, null, null, to, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.quotients(w.words[0], w.words[3], (unit - 1) / 2.0, 1.0 / unit, w.end);
    }
  }

  /** The loops over whole vectors, of {@code rows} rows. */
  @SuppressWarnings("serial")
  private static final class Loops extends NotInlined {

    private static LongVector secondsUntil(
        LongVector x, long[] nano, long[] end, long[] endNano, int i) {
      return whole(LongVector.fromArray(Rows.SPECIES, end, i).sub(x),
          LongVector.fromArray(Rows.SPECIES, endNano, i)
              .sub(LongVector.fromArray(Rows.SPECIES, nano, i)));
    }

    /** The whole seconds by the parts of one, and the parts of the nanoseconds that are left. */
    static void parts(long[] second, long[] nano, long[] end, long[] endNano, long[] to,
        long perSecond, long nanosOfPart, int rows) {
      double half = (nanosOfPart - 1) / 2.0;
      double inverse = 1.0 / nanosOfPart;
      for (int i = 0; i < rows; i += Rows.LANES) {
        LongVector seconds = LongVector.fromArray(Rows.SPECIES, end, i)
            .sub(LongVector.fromArray(Rows.SPECIES, second, i));
        LongVector nanos = LongVector.fromArray(Rows.SPECIES, endNano, i)
            .sub(LongVector.fromArray(Rows.SPECIES, nano, i));
        LongVector whole = whole(seconds, nanos);
        LongVector left = nanos.add(seconds.sub(whole).mul(NANOS_PER_SECOND));
        whole.mul(perSecond).add(towardZero(left, half, inverse)).intoArray(to, i);
      }
    }

    static void seconds(long[] second, long[] nano, long[] end, long[] endNano, long[] to,
        int rows) {
      for (int i = 0; i < rows; i += Rows.LANES) {
        var x = LongVector.fromArray(Rows.SPECIES, second, i);
        secondsUntil(x, nano, end, endNano, i).intoArray(to, i);
      }
    }

    static void days(long[] second, long[] nano, long[] end, long[] endNano, long[] to,
        int rows) {
      for (int i = 0; i < rows; i += Rows.LANES) {
        var x = LongVector.fromArray(Rows.SPECIES, second, i);
        LongVector y = x.add(secondsUntil(x, nano, end, endNano, i));
        VChrono.daysUntil(x, y).intoArray(to, i);
      }
    }

    static void months(long[] second, long[] nano, long[] end, long[] endNano, long[] to,
        int rows) {
      for (int i = 0; i < rows; i += Rows.LANES) {
        var x = LongVector.fromArray(Rows.SPECIES, second, i);
        LongVector y = x.add(secondsUntil(x, nano, end, endNano, i));
        VChrono.monthsUntil(x, y).intoArray(to, i);
      }
    }

    static void eras(long[] second, long[] nano, long[] end, long[] endNano, long[] to,
        int rows) {
      for (int i = 0; i < rows; i += Rows.LANES) {
        var x = LongVector.fromArray(Rows.SPECIES, second, i);
        LongVector y = x.add(secondsUntil(x, nano, end, endNano, i));
        LongVector day = ClockFields.day(x).sub(YEAR_1);
        LongVector endDay = day.add(VChrono.daysUntil(x, y));
        // -1 for a day before the year 1, else 0.
        endDay.lanewise(VectorOperators.ASHR, 63).sub(day.lanewise(VectorOperators.ASHR, 63))
            .intoArray(to, i);
      }
    }

    /**
     * By way of the days, since a count of seconds can be over 2^51. It is under 2^56, twice what
     * the table in {@link ClockFields} has for a day, so the error there is under 0.22 of what it
     * may be.
     */
    static void clock(
        long[] in, long[] to, long perDay, double half, double inverse, int rows) {
      for (int i = 0; i < rows; i += Rows.LANES) {
        var x = LongVector.fromArray(Rows.SPECIES, in, i);
        LongVector sign = x.lanewise(VectorOperators.ASHR, 63);
        LongVector v = x.lanewise(VectorOperators.XOR, sign).sub(sign);
        LongVector day = ClockFields.day(v);
        LongVector rest = v.sub(day.mul(SECONDS_PER_DAY));
        day.mul(perDay).add(ClockFields.quotient(rest, half, inverse))
            .lanewise(VectorOperators.XOR, sign).sub(sign).intoArray(to, i);
      }
    }

    static void quotients(long[] in, long[] to, double half, double inverse, int rows) {
      for (int i = 0; i < rows; i += Rows.LANES) {
        towardZero(LongVector.fromArray(Rows.SPECIES, in, i), half, inverse).intoArray(to, i);
      }
    }
  }
}

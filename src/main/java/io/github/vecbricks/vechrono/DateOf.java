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
 * The epoch day of a year, a month and a day of the month, and whether {@code LocalDate.of} refuses
 * them.
 *
 * <p><b>The day.</b> January and February are months 13 and 14 of the year before, so a leap day is
 * the last day of its year. 10^9 is added to the year, which is a multiple of 400 and makes every
 * year positive. With {@code y} that year, {@code c = y / 100} and {@code m} the month from 3 to
 * 14, the day is
 *
 * <pre>1461 y / 4 - c + c / 4 + (979 m - 2919) / 32 + dayOfMonth</pre>
 *
 * <p>less a constant, each quotient rounded down. {@code c} is found in doubles, as in
 * {@link ClockFields#quotient}, written out: {@code (y - 49.5) / 100} is at most 0.495 from
 * {@code c}, and the roundings of a number under 2^25 are far under the 0.005 that is left.
 *
 * <p><b>The check.</b> It takes any longs. Each difference below is not negative in a date. Where a
 * long is past a bound, the difference to that bound is negative, or it wraps, which only that of
 * the least longs to 1 does, and then the difference to the other bound is negative. So the sign
 * of them all, or-ed, is the answer. The length of the month is right where the year
 * and the month are, and from 28 to 31 otherwise. It is 30, 1 more where {@code m ^ m >>> 3} is
 * odd, and 2 less in February, or 1 in a leap year. A year is leap if it is a multiple of 4, and
 * one of 25 only if it is a multiple of 16. It is a multiple of 25 where its product with the
 * inverse of 25 modulo 2^32, plus {@code 2^31 / 25}, is at most twice that as an unsigned int.
 *
 * <p>The sign of an int or a long stands for a mask, since C2 puts a mask of two lanes on the heap
 * on x86. A form calls no helper: see "What C2 inlines" in {@link CalendarFields}.
 */
final class DateOf {

  private static final boolean FEBRUARY_KEPT = Faults.is("dateOf.februaryKept");
  private static final boolean LEAP_EVERY_4 = Faults.is("dateOf.leapEvery4");

  private static final long LOW32 = 0xFFFF_FFFFL;

  /** What is added to a year, and the days from year -10^9 to 1970, as the day's formula counts. */
  private static final int YEARS = 1_000_000_000;
  private static final long DAYS = YEARS / 400L * CalendarFields.ERA_DAYS + 719_469;

  private static final int MARCH = FEBRUARY_KEPT ? 2 : 3;

  /** {@code 25 * BY_25} is 1 modulo 2^32. */
  private static final int BY_25 = 0xC28F_5C29;
  private static final int MOST_25 = Integer.MAX_VALUE / 25;
  /** With the 3 of a multiple of 4, the 15 of a multiple of 16. */
  private static final int TO_16 = LEAP_EVERY_4 ? 0 : 12;

  private DateOf() {}

  /** The epoch day of each lane that {@link #refused} does not refuse. */
  static LongVector epochDay(LongVector year, LongVector month, LongVector dayOfMonth) {
    IntVector m = month.reinterpretAsInts();
    // -1 in January and February, else 0.
    IntVector before = m.sub(MARCH).lanewise(VectorOperators.ASHR, 31);
    LongVector y = year.reinterpretAsInts().add(before).add(YEARS)
        .reinterpretAsLongs().and(LOW32);
    LongVector century = y.add(SplitNanos.SHIFT_BITS).reinterpretAsDoubles()
        .sub(SplitNanos.SHIFT).sub(49.5).mul(1.0 / 100).add(SplitNanos.SHIFT)
        .reinterpretAsLongs().sub(SplitNanos.SHIFT_BITS);
    LongVector monthStart = m.add(before.and(12)).mul(979).sub(2919)
        .lanewise(VectorOperators.LSHR, 5).reinterpretAsLongs().and(LOW32);
    return y.mul(1461).lanewise(VectorOperators.LSHR, 2)
        .sub(century).add(century.lanewise(VectorOperators.LSHR, 2))
        .add(monthStart).add(dayOfMonth).sub(DAYS);
  }

  /** Negative in each lane that {@code LocalDate.of} throws for, whatever longs it holds. */
  static LongVector refused(LongVector year, LongVector month, LongVector dayOfMonth) {
    IntVector y = year.reinterpretAsInts();
    IntVector m = month.reinterpretAsInts();
    IntVector product = y.mul(BY_25).add(MOST_25);
    // All ones in a multiple of 25, then in a leap year, then in February; else 0.
    IntVector by25 = product.sub(2 * MOST_25 + 1).and(product.not())
        .lanewise(VectorOperators.ASHR, 31);
    IntVector leap = by25.and(TO_16).or(3).and(y).sub(1).lanewise(VectorOperators.ASHR, 31);
    IntVector february = m.lanewise(VectorOperators.XOR, 2).sub(1)
        .lanewise(VectorOperators.ASHR, 31);
    LongVector length = m.lanewise(VectorOperators.LSHR, 3).lanewise(VectorOperators.XOR, m)
        .and(1).add(30).sub(leap.add(2).and(february))
        .reinterpretAsLongs().and(LOW32);
    return year.add(999_999_999).or(year.neg().add(999_999_999))
        .or(month.sub(1)).or(month.neg().add(12))
        .or(dayOfMonth.sub(1)).or(length.sub(dayOfMonth));
  }
}

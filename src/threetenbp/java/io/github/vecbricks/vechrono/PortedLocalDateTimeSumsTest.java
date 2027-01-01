/*
 * Copyright (c) 2007-present, Stephen Colebourne & Michael Nascimento Santos
 *
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 *  * Redistributions of source code must retain the above copyright notice,
 *    this list of conditions and the following disclaimer.
 *
 *  * Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 *  * Neither the name of JSR-310 nor the names of its contributors
 *    may be used to endorse or promote products derived from this software
 *    without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS
 * "AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT
 * LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR
 * A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR
 * CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
 * EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
 * PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR
 * PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF
 * LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING
 * NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package io.github.vecbricks.vechrono;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.Year;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The cases of threetenbp's {@code TestLocalDateTime} for the sums of days, weeks, months and
 * years, under its test names. Each goes through {@link LocalDateTimeVector}. Those with an
 * expected value go also through {@link VChrono} in each shape that holds them, at each width and
 * in each lane.
 */
@DisplayName("PortedLocalDateTimeSumsTest: the calendar sums of TestLocalDateTime")
class PortedLocalDateTimeSumsTest {

  private static final int MAX_YEAR = Year.MAX_VALUE;
  private static final int MIN_YEAR = Year.MIN_VALUE;
  /** Each width of the host. {@link VectorWidth} would skip a whole test, its arrays included. */
  private static final List<VectorSpecies<Long>> SPECIES =
      Stream.of(LongVector.SPECIES_128, LongVector.SPECIES_256, LongVector.SPECIES_512)
          .filter(s -> s.length() <= LongVector.SPECIES_PREFERRED.length()).toList();
  /** The source's {@code TEST_2007_07_15_12_30_40_987654321}. */
  private static final LocalDateTime JULY = at1230(2007, 7, 15);

  private static LocalDateTime midnight(int year, int month, int day) {
    return LocalDateTime.of(year, month, day, 0, 0);
  }

  private static LocalDateTime at1230(int year, int month, int day) {
    return LocalDateTime.of(year, month, day, 12, 30, 40, 987_654_321);
  }

  /** Holds the expected value to {@code java.time} first, and then each form to it. */
  private static void sum(CalendarSum sum, LocalDateTime from, long amount, LocalDateTime want) {
    assertEquals(want, sum.definition.of(from, amount), "java.time");
    for (Shape shape : Shape.values()) {
      if (shape != Shape.SECONDS && Math.abs(from.getYear()) == MAX_YEAR) {
        continue; // only seconds reach the first and the last year
      }
      long first = shape.first(Pair.of(from));
      long wanted = shape.first(Pair.of(want));
      for (VectorSpecies<Long> species : SPECIES) {
        forms(sum, shape, species, first, amount, wanted);
      }
    }
    // Every row the case, and then each row in turn among rows of zeros.
    int length = 2 * Rows.LANES - 1;
    LocalDateTimeVector every = PortedRows.locals(Collections.nCopies(length, from));
    LocalDateTimeVector wants = PortedRows.locals(Collections.nCopies(length, want));
    same(wants, sum.run(every, amount, null, null));
    for (int row = 0; row < length; row++) {
      long[] amounts = new long[length];
      amounts[row] = amount;
      same(PortedRows.locals(among(want, row, length)),
          sum.run(PortedRows.locals(among(from, row, length)), amounts, null, null));
    }
  }

  private static List<LocalDateTime> among(LocalDateTime one, int row, int length) {
    return IntStream.range(0, length).mapToObj(i -> i == row ? one : midnight(1970, 1, 1)).toList();
  }

  private static void same(LocalDateTimeVector want, LocalDateTimeVector got) {
    assertArrayEquals(want.secondArray(), got.secondArray());
    assertArrayEquals(want.nanoArray(), got.nanoArray());
    assertNull(got.validArray(), "every row is valid");
  }

  /**
   * The case in each lane, among lanes of 0 that add 0, and in every lane with one amount. A week
   * is seven days, and a difference the sum of the negated amount, as {@link VChrono} says.
   */
  private static void forms(CalendarSum sum, Shape shape, VectorSpecies<Long> species, long first,
      long given, long wanted) {
    var form = CalendarSum.valueOf(
        sum.name().replace("MINUS", "PLUS").replace("WEEKS", "DAYS"));
    long amount = given * (sum.unit == ChronoUnit.WEEKS ? 7 : 1)
        * (sum.name().startsWith("MINUS") ? -1 : 1);
    for (int lane = 0; lane < species.length(); lane++) {
      LongVector zero = LongVector.zero(species);
      assertArrayEquals(zero.withLane(lane, wanted).toArray(), form.run(shape,
          zero.withLane(lane, first), zero.withLane(lane, amount)).toArray(),
          sum + " of " + shape + " in lane " + lane);
    }
    assertArrayEquals(LongVector.broadcast(species, wanted).toArray(),
        form.run(shape, LongVector.broadcast(species, first), amount).toArray(),
        sum + " of " + shape);
  }

  /** What {@code java.time} refuses, the type over arrays does, and names the row. */
  private static void refused(CalendarSum sum, LocalDateTime from, long amount,
      Class<? extends RuntimeException> thrown) {
    assertThrows(thrown, () -> sum.definition.of(from, amount), "java.time");
    int length = 2 * Rows.LANES - 1;
    var every = PortedRows.locals(Collections.nCopies(length, from));
    String first = assertThrows(thrown, () -> sum.run(every, amount, null, null)).getMessage();
    assertTrue(first.startsWith("row 0, "), first);
    for (int row = 0; row < length; row++) {
      var in = PortedRows.locals(among(from, row, length));
      long[] amounts = new long[length];
      amounts[row] = amount;
      String message =
          assertThrows(thrown, () -> sum.run(in, amounts, null, null)).getMessage();
      assertTrue(message.startsWith("row " + row + ", "), message);
    }
  }

  /**
   * The days of the source's four tables, which are the same. Each loop is one call. The way there
   * is held to {@code java.time}, since there and back alone shows no wrong length of a week.
   */
  private static void symmetry(CalendarSum sum) {
    long[] amounts = LongStream.range(0, 365 * 8).toArray();
    long[] negated = Arrays.stream(amounts).map(x -> -x).toArray();
    Stream<LocalDateTime> days = IntStream.of(-1, 0, 2007, 2008, 2099, 2100).boxed()
        .flatMap(year -> Stream.concat(
            Year.isLeap(year) ? Stream.of(midnight(year, 2, 29)) : Stream.empty(),
            Stream.of(midnight(year, 1, 1), midnight(year, 2, 28), midnight(year, 3, 1),
                midnight(year, 12, 31))));
    days.forEach(day -> {
      var in = PortedRows.locals(Collections.nCopies(amounts.length, day));
      same(in, sum.run(there(sum, day, in, amounts), negated, null, null));
      same(in, sum.run(there(sum, day, in, negated), amounts, null, null));
    });
  }

  private static LocalDateTimeVector there(
      CalendarSum sum, LocalDateTime day, LocalDateTimeVector in, long[] amounts) {
    LocalDateTimeVector got = sum.run(in, amounts, null, null);
    same(PortedRows.locals(
        Arrays.stream(amounts).mapToObj(by -> sum.definition.of(day, by)).toList()), got);
    return got;
  }

  @Test
  @DisplayName("plusYears(1) from 2007-07-15 gives 2008-07-15")
  void test_plusYears_int_normal() {
    sum(CalendarSum.PLUS_YEARS, JULY, 1, at1230(2008, 7, 15));
  }

  @Test
  @DisplayName("plusYears(-1) from 2007-07-15 gives 2006-07-15")
  void test_plusYears_int_negative() {
    sum(CalendarSum.PLUS_YEARS, JULY, -1, at1230(2006, 7, 15));
  }

  @Test
  @DisplayName("plusYears(1) from 2008-02-29 gives 2009-02-28")
  void test_plusYears_int_adjustDay() {
    sum(CalendarSum.PLUS_YEARS, midnight(2008, 2, 29), 1, midnight(2009, 2, 28));
  }

  @Test
  @DisplayName("plusYears(1) from 01-01 of the last year is refused")
  void test_plusYears_int_invalidTooLarge() {
    refused(CalendarSum.PLUS_YEARS, midnight(MAX_YEAR, 1, 1), 1, DateTimeException.class);
  }

  @Test
  @DisplayName("plusYears(-1) from 01-01 of the first year is refused")
  void test_plusYears_int_invalidTooSmall() {
    // The source calls plusYears of a LocalDate here, and of a LocalDateTime in every other test.
    refused(CalendarSum.PLUS_YEARS, midnight(MIN_YEAR, 1, 1), -1, DateTimeException.class);
  }

  @Test
  @DisplayName("plusMonths(1) from 2007-07-15 gives 2007-08-15")
  void test_plusMonths_int_normal() {
    sum(CalendarSum.PLUS_MONTHS, JULY, 1, at1230(2007, 8, 15));
  }

  @Test
  @DisplayName("plusMonths(25) from 2007-07-15 gives 2009-08-15")
  void test_plusMonths_int_overYears() {
    sum(CalendarSum.PLUS_MONTHS, JULY, 25, at1230(2009, 8, 15));
  }

  @Test
  @DisplayName("plusMonths(-1) from 2007-07-15 gives 2007-06-15")
  void test_plusMonths_int_negative() {
    sum(CalendarSum.PLUS_MONTHS, JULY, -1, at1230(2007, 6, 15));
  }

  @Test
  @DisplayName("plusMonths(-7) from 2007-07-15 gives 2006-12-15")
  void test_plusMonths_int_negativeAcrossYear() {
    sum(CalendarSum.PLUS_MONTHS, JULY, -7, at1230(2006, 12, 15));
  }

  @Test
  @DisplayName("plusMonths(-31) from 2007-07-15 gives 2004-12-15")
  void test_plusMonths_int_negativeOverYears() {
    sum(CalendarSum.PLUS_MONTHS, JULY, -31, at1230(2004, 12, 15));
  }

  @Test
  @DisplayName("plusMonths(12) from 2008-02-29 gives 2009-02-28")
  void test_plusMonths_int_adjustDayFromLeapYear() {
    sum(CalendarSum.PLUS_MONTHS, midnight(2008, 2, 29), 12, midnight(2009, 2, 28));
  }

  @Test
  @DisplayName("plusMonths(1) from 2007-03-31 gives 2007-04-30")
  void test_plusMonths_int_adjustDayFromMonthLength() {
    sum(CalendarSum.PLUS_MONTHS, midnight(2007, 3, 31), 1, midnight(2007, 4, 30));
  }

  @Test
  @DisplayName("plusMonths(1) from 12-01 of the last year is refused")
  void test_plusMonths_int_invalidTooLarge() {
    refused(CalendarSum.PLUS_MONTHS, midnight(MAX_YEAR, 12, 1), 1, DateTimeException.class);
  }

  @Test
  @DisplayName("plusMonths(-1) from 01-01 of the first year is refused")
  void test_plusMonths_int_invalidTooSmall() {
    refused(CalendarSum.PLUS_MONTHS, midnight(MIN_YEAR, 1, 1), -1, DateTimeException.class);
  }

  @Test
  @DisplayName("plusWeeks(1) from 2007-07-15 gives 2007-07-22")
  void test_plusWeeks_normal() {
    sum(CalendarSum.PLUS_WEEKS, JULY, 1, at1230(2007, 7, 22));
  }

  @Test
  @DisplayName("plusWeeks(9) from 2007-07-15 gives 2007-09-16")
  void test_plusWeeks_overMonths() {
    sum(CalendarSum.PLUS_WEEKS, JULY, 9, at1230(2007, 9, 16));
  }

  @Test
  @DisplayName("plusWeeks(52) from 2006-07-16 gives 2007-07-15")
  void test_plusWeeks_overYears() {
    sum(CalendarSum.PLUS_WEEKS, at1230(2006, 7, 16), 52, JULY);
  }

  @Test
  @DisplayName("plusWeeks(104) from 2007-07-15 a year back gives 2008-07-12")
  void test_plusWeeks_overLeapYears() {
    sum(CalendarSum.PLUS_WEEKS, JULY.plusYears(-1), 104, at1230(2008, 7, 12));
  }

  @Test
  @DisplayName("plusWeeks(-1) from 2007-07-15 gives 2007-07-08")
  void test_plusWeeks_negative() {
    sum(CalendarSum.PLUS_WEEKS, JULY, -1, at1230(2007, 7, 8));
  }

  @Test
  @DisplayName("plusWeeks(-28) from 2007-07-15 gives 2006-12-31")
  void test_plusWeeks_negativeAcrossYear() {
    sum(CalendarSum.PLUS_WEEKS, JULY, -28, at1230(2006, 12, 31));
  }

  @Test
  @DisplayName("plusWeeks(-104) from 2007-07-15 gives 2005-07-17")
  void test_plusWeeks_negativeOverYears() {
    sum(CalendarSum.PLUS_WEEKS, JULY, -104, at1230(2005, 7, 17));
  }

  @Test
  @DisplayName("plusWeeks(1) from 12-24 of the last year gives 12-31 of the last year")
  void test_plusWeeks_maximum() {
    sum(CalendarSum.PLUS_WEEKS, midnight(MAX_YEAR, 12, 24), 1, midnight(MAX_YEAR, 12, 31));
  }

  @Test
  @DisplayName("plusWeeks(-1) from 01-08 of the first year gives 01-01 of the first year")
  void test_plusWeeks_minimum() {
    sum(CalendarSum.PLUS_WEEKS, midnight(MIN_YEAR, 1, 8), -1, midnight(MIN_YEAR, 1, 1));
  }

  @Test
  @DisplayName("plusWeeks(1) from 12-25 of the last year is refused")
  void test_plusWeeks_invalidTooLarge() {
    refused(CalendarSum.PLUS_WEEKS, midnight(MAX_YEAR, 12, 25), 1, DateTimeException.class);
  }

  @Test
  @DisplayName("plusWeeks(-1) from 01-07 of the first year is refused")
  void test_plusWeeks_invalidTooSmall() {
    refused(CalendarSum.PLUS_WEEKS, midnight(MIN_YEAR, 1, 7), -1, DateTimeException.class);
  }

  @Test
  @DisplayName("plusDays(1) from 2007-07-15 gives 2007-07-16")
  void test_plusDays_normal() {
    sum(CalendarSum.PLUS_DAYS, JULY, 1, at1230(2007, 7, 16));
  }

  @Test
  @DisplayName("plusDays(62) from 2007-07-15 gives 2007-09-15")
  void test_plusDays_overMonths() {
    sum(CalendarSum.PLUS_DAYS, JULY, 62, at1230(2007, 9, 15));
  }

  @Test
  @DisplayName("plusDays(366) from 2006-07-14 gives 2007-07-15")
  void test_plusDays_overYears() {
    sum(CalendarSum.PLUS_DAYS, at1230(2006, 7, 14), 366, JULY);
  }

  @Test
  @DisplayName("plusDays(365 + 366) from 2007-07-15 a year back gives 2008-07-15")
  void test_plusDays_overLeapYears() {
    sum(CalendarSum.PLUS_DAYS, JULY.plusYears(-1), 365 + 366, at1230(2008, 7, 15));
  }

  @Test
  @DisplayName("plusDays(-1) from 2007-07-15 gives 2007-07-14")
  void test_plusDays_negative() {
    sum(CalendarSum.PLUS_DAYS, JULY, -1, at1230(2007, 7, 14));
  }

  @Test
  @DisplayName("plusDays(-196) from 2007-07-15 gives 2006-12-31")
  void test_plusDays_negativeAcrossYear() {
    sum(CalendarSum.PLUS_DAYS, JULY, -196, at1230(2006, 12, 31));
  }

  @Test
  @DisplayName("plusDays(-730) from 2007-07-15 gives 2005-07-15")
  void test_plusDays_negativeOverYears() {
    sum(CalendarSum.PLUS_DAYS, JULY, -730, at1230(2005, 7, 15));
  }

  @Test
  @DisplayName("plusDays(1) from 12-30 of the last year gives 12-31 of the last year")
  void test_plusDays_maximum() {
    sum(CalendarSum.PLUS_DAYS, midnight(MAX_YEAR, 12, 30), 1, midnight(MAX_YEAR, 12, 31));
  }

  @Test
  @DisplayName("plusDays(-1) from 01-02 of the first year gives 01-01 of the first year")
  void test_plusDays_minimum() {
    sum(CalendarSum.PLUS_DAYS, midnight(MIN_YEAR, 1, 2), -1, midnight(MIN_YEAR, 1, 1));
  }

  @Test
  @DisplayName("plusDays(1) from 12-31 of the last year is refused")
  void test_plusDays_invalidTooLarge() {
    refused(CalendarSum.PLUS_DAYS, midnight(MAX_YEAR, 12, 31), 1, DateTimeException.class);
  }

  @Test
  @DisplayName("plusDays(-1) from 01-01 of the first year is refused")
  void test_plusDays_invalidTooSmall() {
    refused(CalendarSum.PLUS_DAYS, midnight(MIN_YEAR, 1, 1), -1, DateTimeException.class);
  }

  @Test
  @DisplayName("plusDays(the largest long) from 12-31 of the last year is refused")
  void test_plusDays_overflowTooLarge() {
    refused(CalendarSum.PLUS_DAYS, midnight(MAX_YEAR, 12, 31), Long.MAX_VALUE,
        ArithmeticException.class);
  }

  @Test
  @DisplayName("plusDays(the least long) from 01-01 of the first year is refused")
  void test_plusDays_overflowTooSmall() {
    refused(CalendarSum.PLUS_DAYS, midnight(MIN_YEAR, 1, 1), Long.MIN_VALUE,
        ArithmeticException.class);
  }

  @Test
  @DisplayName("minusYears(1) from 2007-07-15 gives 2006-07-15")
  void test_minusYears_int_normal() {
    sum(CalendarSum.MINUS_YEARS, JULY, 1, at1230(2006, 7, 15));
  }

  @Test
  @DisplayName("minusYears(-1) from 2007-07-15 gives 2008-07-15")
  void test_minusYears_int_negative() {
    sum(CalendarSum.MINUS_YEARS, JULY, -1, at1230(2008, 7, 15));
  }

  @Test
  @DisplayName("minusYears(1) from 2008-02-29 gives 2007-02-28")
  void test_minusYears_int_adjustDay() {
    sum(CalendarSum.MINUS_YEARS, midnight(2008, 2, 29), 1, midnight(2007, 2, 28));
  }

  @Test
  @DisplayName("minusYears(-1) from 01-01 of the last year is refused")
  void test_minusYears_int_invalidTooLarge() {
    refused(CalendarSum.MINUS_YEARS, midnight(MAX_YEAR, 1, 1), -1, DateTimeException.class);
  }

  @Test
  @DisplayName("minusYears(1) from 01-01 of the first year is refused")
  void test_minusYears_int_invalidTooSmall() {
    refused(CalendarSum.MINUS_YEARS, midnight(MIN_YEAR, 1, 1), 1, DateTimeException.class);
  }

  @Test
  @DisplayName("minusMonths(1) from 2007-07-15 gives 2007-06-15")
  void test_minusMonths_int_normal() {
    sum(CalendarSum.MINUS_MONTHS, JULY, 1, at1230(2007, 6, 15));
  }

  @Test
  @DisplayName("minusMonths(25) from 2007-07-15 gives 2005-06-15")
  void test_minusMonths_int_overYears() {
    sum(CalendarSum.MINUS_MONTHS, JULY, 25, at1230(2005, 6, 15));
  }

  @Test
  @DisplayName("minusMonths(-1) from 2007-07-15 gives 2007-08-15")
  void test_minusMonths_int_negative() {
    sum(CalendarSum.MINUS_MONTHS, JULY, -1, at1230(2007, 8, 15));
  }

  @Test
  @DisplayName("minusMonths(-7) from 2007-07-15 gives 2008-02-15")
  void test_minusMonths_int_negativeAcrossYear() {
    sum(CalendarSum.MINUS_MONTHS, JULY, -7, at1230(2008, 2, 15));
  }

  @Test
  @DisplayName("minusMonths(-31) from 2007-07-15 gives 2010-02-15")
  void test_minusMonths_int_negativeOverYears() {
    sum(CalendarSum.MINUS_MONTHS, JULY, -31, at1230(2010, 2, 15));
  }

  @Test
  @DisplayName("minusMonths(12) from 2008-02-29 gives 2007-02-28")
  void test_minusMonths_int_adjustDayFromLeapYear() {
    sum(CalendarSum.MINUS_MONTHS, midnight(2008, 2, 29), 12, midnight(2007, 2, 28));
  }

  @Test
  @DisplayName("minusMonths(1) from 2007-03-31 gives 2007-02-28")
  void test_minusMonths_int_adjustDayFromMonthLength() {
    sum(CalendarSum.MINUS_MONTHS, midnight(2007, 3, 31), 1, midnight(2007, 2, 28));
  }

  @Test
  @DisplayName("minusMonths(-1) from 12-01 of the last year is refused")
  void test_minusMonths_int_invalidTooLarge() {
    refused(CalendarSum.MINUS_MONTHS, midnight(MAX_YEAR, 12, 1), -1, DateTimeException.class);
  }

  @Test
  @DisplayName("minusMonths(1) from 01-01 of the first year is refused")
  void test_minusMonths_int_invalidTooSmall() {
    refused(CalendarSum.MINUS_MONTHS, midnight(MIN_YEAR, 1, 1), 1, DateTimeException.class);
  }

  @Test
  @DisplayName("minusWeeks(1) from 2007-07-15 gives 2007-07-08")
  void test_minusWeeks_normal() {
    sum(CalendarSum.MINUS_WEEKS, JULY, 1, at1230(2007, 7, 8));
  }

  @Test
  @DisplayName("minusWeeks(9) from 2007-07-15 gives 2007-05-13")
  void test_minusWeeks_overMonths() {
    sum(CalendarSum.MINUS_WEEKS, JULY, 9, at1230(2007, 5, 13));
  }

  @Test
  @DisplayName("minusWeeks(52) from 2008-07-13 gives 2007-07-15")
  void test_minusWeeks_overYears() {
    sum(CalendarSum.MINUS_WEEKS, at1230(2008, 7, 13), 52, JULY);
  }

  @Test
  @DisplayName("minusWeeks(104) from 2007-07-15 a year on gives 2006-07-18")
  void test_minusWeeks_overLeapYears() {
    sum(CalendarSum.MINUS_WEEKS, JULY.minusYears(-1), 104, at1230(2006, 7, 18));
  }

  @Test
  @DisplayName("minusWeeks(-1) from 2007-07-15 gives 2007-07-22")
  void test_minusWeeks_negative() {
    sum(CalendarSum.MINUS_WEEKS, JULY, -1, at1230(2007, 7, 22));
  }

  @Test
  @DisplayName("minusWeeks(-28) from 2007-07-15 gives 2008-01-27")
  void test_minusWeeks_negativeAcrossYear() {
    sum(CalendarSum.MINUS_WEEKS, JULY, -28, at1230(2008, 1, 27));
  }

  @Test
  @DisplayName("minusWeeks(-104) from 2007-07-15 gives 2009-07-12")
  void test_minusWeeks_negativeOverYears() {
    sum(CalendarSum.MINUS_WEEKS, JULY, -104, at1230(2009, 7, 12));
  }

  @Test
  @DisplayName("minusWeeks(-1) from 12-24 of the last year gives 12-31 of the last year")
  void test_minusWeeks_maximum() {
    sum(CalendarSum.MINUS_WEEKS, midnight(MAX_YEAR, 12, 24), -1, midnight(MAX_YEAR, 12, 31));
  }

  @Test
  @DisplayName("minusWeeks(1) from 01-08 of the first year gives 01-01 of the first year")
  void test_minusWeeks_minimum() {
    sum(CalendarSum.MINUS_WEEKS, midnight(MIN_YEAR, 1, 8), 1, midnight(MIN_YEAR, 1, 1));
  }

  @Test
  @DisplayName("minusWeeks(-1) from 12-25 of the last year is refused")
  void test_minusWeeks_invalidTooLarge() {
    refused(CalendarSum.MINUS_WEEKS, midnight(MAX_YEAR, 12, 25), -1, DateTimeException.class);
  }

  @Test
  @DisplayName("minusWeeks(1) from 01-07 of the first year is refused")
  void test_minusWeeks_invalidTooSmall() {
    refused(CalendarSum.MINUS_WEEKS, midnight(MIN_YEAR, 1, 7), 1, DateTimeException.class);
  }

  @Test
  @DisplayName("minusDays(1) from 2007-07-15 gives 2007-07-14")
  void test_minusDays_normal() {
    sum(CalendarSum.MINUS_DAYS, JULY, 1, at1230(2007, 7, 14));
  }

  @Test
  @DisplayName("minusDays(62) from 2007-07-15 gives 2007-05-14")
  void test_minusDays_overMonths() {
    sum(CalendarSum.MINUS_DAYS, JULY, 62, at1230(2007, 5, 14));
  }

  @Test
  @DisplayName("minusDays(367) from 2008-07-16 gives 2007-07-15")
  void test_minusDays_overYears() {
    sum(CalendarSum.MINUS_DAYS, at1230(2008, 7, 16), 367, JULY);
  }

  @Test
  @DisplayName("minusDays(365 + 366) from 2007-07-15 two years on gives 2007-07-15")
  void test_minusDays_overLeapYears() {
    sum(CalendarSum.MINUS_DAYS, JULY.plusYears(2), 365 + 366, JULY);
  }

  @Test
  @DisplayName("minusDays(-1) from 2007-07-15 gives 2007-07-16")
  void test_minusDays_negative() {
    sum(CalendarSum.MINUS_DAYS, JULY, -1, at1230(2007, 7, 16));
  }

  @Test
  @DisplayName("minusDays(-169) from 2007-07-15 gives 2007-12-31")
  void test_minusDays_negativeAcrossYear() {
    sum(CalendarSum.MINUS_DAYS, JULY, -169, at1230(2007, 12, 31));
  }

  @Test
  @DisplayName("minusDays(-731) from 2007-07-15 gives 2009-07-15")
  void test_minusDays_negativeOverYears() {
    sum(CalendarSum.MINUS_DAYS, JULY, -731, at1230(2009, 7, 15));
  }

  @Test
  @DisplayName("minusDays(-1) from 12-30 of the last year gives 12-31 of the last year")
  void test_minusDays_maximum() {
    sum(CalendarSum.MINUS_DAYS, midnight(MAX_YEAR, 12, 30), -1, midnight(MAX_YEAR, 12, 31));
  }

  @Test
  @DisplayName("minusDays(1) from 01-02 of the first year gives 01-01 of the first year")
  void test_minusDays_minimum() {
    sum(CalendarSum.MINUS_DAYS, midnight(MIN_YEAR, 1, 2), 1, midnight(MIN_YEAR, 1, 1));
  }

  @Test
  @DisplayName("minusDays(-1) from 12-31 of the last year is refused")
  void test_minusDays_invalidTooLarge() {
    refused(CalendarSum.MINUS_DAYS, midnight(MAX_YEAR, 12, 31), -1, DateTimeException.class);
  }

  @Test
  @DisplayName("minusDays(1) from 01-01 of the first year is refused")
  void test_minusDays_invalidTooSmall() {
    refused(CalendarSum.MINUS_DAYS, midnight(MIN_YEAR, 1, 1), 1, DateTimeException.class);
  }

  @Test
  @DisplayName("minusDays(the least long) from 12-31 of the last year is refused")
  void test_minusDays_overflowTooLarge() {
    refused(CalendarSum.MINUS_DAYS, midnight(MAX_YEAR, 12, 31), Long.MIN_VALUE,
        ArithmeticException.class);
  }

  @Test
  @DisplayName("minusDays(the largest long) from 01-01 of the first year is refused")
  void test_minusDays_overflowTooSmall() {
    refused(CalendarSum.MINUS_DAYS, midnight(MIN_YEAR, 1, 1), Long.MAX_VALUE,
        ArithmeticException.class);
  }

  @Test
  @DisplayName("plusWeeks of 0 to 2919 weeks and back leaves each of 26 days as it was")
  void test_plusWeeks_symmetry() {
    symmetry(CalendarSum.PLUS_WEEKS);
  }

  @Test
  @DisplayName("plusDays of 0 to 2919 days and back leaves each of 26 days as it was")
  void test_plusDays_symmetry() {
    symmetry(CalendarSum.PLUS_DAYS);
  }

  @Test
  @DisplayName("minusWeeks of 0 to 2919 weeks and back leaves each of 26 days as it was")
  void test_minusWeeks_symmetry() {
    symmetry(CalendarSum.MINUS_WEEKS);
  }

  @Test
  @DisplayName("minusDays of 0 to 2919 days and back leaves each of 26 days as it was")
  void test_minusDays_symmetry() {
    symmetry(CalendarSum.MINUS_DAYS);
  }
}

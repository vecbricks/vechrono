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

import static io.github.vecbricks.vechrono.CalendarSum.MINUS_DAYS;
import static io.github.vecbricks.vechrono.CalendarSum.MINUS_MONTHS;
import static io.github.vecbricks.vechrono.CalendarSum.MINUS_WEEKS;
import static io.github.vecbricks.vechrono.CalendarSum.MINUS_YEARS;
import static io.github.vecbricks.vechrono.CalendarSum.PLUS_DAYS;
import static io.github.vecbricks.vechrono.CalendarSum.PLUS_MONTHS;
import static io.github.vecbricks.vechrono.CalendarSum.PLUS_WEEKS;
import static io.github.vecbricks.vechrono.CalendarSum.PLUS_YEARS;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.Year;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The cases of threetenbp's {@code TestLocalDate} for the sums of days, weeks, months and years,
 * under its test names, through {@link LocalDateVector}.
 */
@DisplayName("PortedLocalDateSumsTest: the sums of TestLocalDate")
class PortedLocalDateSumsTest {

  /** So that a case is in each lane of a whole vector, and in each row after it. */
  private static final int LENGTH = 2 * Rows.LANES - 1;
  /** The source's {@code TEST_2007_07_15}. */
  private static final LocalDate JULY = LocalDate.of(2007, 7, 15);

  /** Holds the expected value to {@code java.time} first, and then both kinds of call to it. */
  private static void sum(CalendarSum sum, LocalDate from, long amount, LocalDate want) {
    assertEquals(want, sum.of(from, amount), "java.time");
    same(every(want), sum.run(every(from), amount, null, null));
    for (int row = 0; row < LENGTH; row++) {
      long[] amounts = new long[LENGTH];
      amounts[row] = amount;
      same(among(want, row), sum.run(among(from, row), amounts, null, null));
    }
  }

  /** What {@code java.time} refuses, the type over arrays does, and names the row. */
  private static void refused(CalendarSum sum, LocalDate from, long amount,
      Class<? extends RuntimeException> thrown) {
    assertThrows(thrown, () -> sum.of(from, amount), "java.time");
    String first =
        assertThrows(thrown, () -> sum.run(every(from), amount, null, null)).getMessage();
    assertTrue(first.startsWith("row 0, "), first);
    for (int row = 0; row < LENGTH; row++) {
      LocalDateVector in = among(from, row);
      long[] amounts = new long[LENGTH];
      amounts[row] = amount;
      String message =
          assertThrows(thrown, () -> sum.run(in, amounts, null, null)).getMessage();
      assertTrue(message.startsWith("row " + row + ", "), message);
    }
  }

  private static LocalDateVector every(LocalDate date) {
    long[] days = new long[LENGTH];
    Arrays.fill(days, date.toEpochDay());
    return LocalDateVector.wrap(days);
  }

  /** The date in one row, among rows of 1970-01-01. */
  private static LocalDateVector among(LocalDate date, int row) {
    long[] days = new long[LENGTH];
    days[row] = date.toEpochDay();
    return LocalDateVector.wrap(days);
  }

  private static void same(LocalDateVector want, LocalDateVector got) {
    assertArrayEquals(want.epochDayArray(), got.epochDayArray());
    assertNull(got.validArray(), "every row is valid");
  }

  @Test
  @DisplayName("plusYears(1) from 2007-07-15 gives 2008-07-15")
  void test_plusYears_long_normal() {
    sum(PLUS_YEARS, JULY, 1, LocalDate.of(2008, 7, 15));
  }

  @Test
  @DisplayName("plusYears(-1) from 2007-07-15 gives 2006-07-15")
  void test_plusYears_long_negative() {
    sum(PLUS_YEARS, JULY, -1, LocalDate.of(2006, 7, 15));
  }

  @Test
  @DisplayName("plusYears(1) from 2008-02-29 gives 2009-02-28")
  void test_plusYears_long_adjustDay() {
    sum(PLUS_YEARS, LocalDate.of(2008, 2, 29), 1, LocalDate.of(2009, 2, 28));
  }

  @Test
  @DisplayName("plusYears(20 + 999999999) from -0040-06-01 gives 999999979-06-01")
  void test_plusYears_long_big() {
    long years = 20L + Year.MAX_VALUE;
    sum(PLUS_YEARS, LocalDate.of(-40, 6, 1), years, LocalDate.of((int) (-40L + years), 6, 1));
  }

  @Test
  @DisplayName("plusYears(1) from 06-01 of the last year is refused")
  void test_plusYears_long_invalidTooLarge() {
    refused(PLUS_YEARS, LocalDate.of(Year.MAX_VALUE, 6, 1), 1, DateTimeException.class);
  }

  @Test
  @DisplayName("plusYears(the largest long) from 12-01 of the last year is refused")
  void test_plusYears_long_invalidTooLargeMaxAddMax() {
    refused(PLUS_YEARS, LocalDate.of(Year.MAX_VALUE, 12, 1), Long.MAX_VALUE,
        DateTimeException.class);
  }

  @Test
  @DisplayName("plusYears(the least long) from 12-01 of the last year is refused")
  void test_plusYears_long_invalidTooLargeMaxAddMin() {
    refused(PLUS_YEARS, LocalDate.of(Year.MAX_VALUE, 12, 1), Long.MIN_VALUE,
        DateTimeException.class);
  }

  @Test
  @DisplayName("plusYears(-1) from 01-01 of the first year is refused")
  void test_plusYears_long_invalidTooSmall_validInt() {
    refused(PLUS_YEARS, LocalDate.of(Year.MIN_VALUE, 1, 1), -1, DateTimeException.class);
  }

  @Test
  @DisplayName("plusYears(-10) from 01-01 of the first year is refused")
  void test_plusYears_long_invalidTooSmall_invalidInt() {
    refused(PLUS_YEARS, LocalDate.of(Year.MIN_VALUE, 1, 1), -10, DateTimeException.class);
  }

  @Test
  @DisplayName("plusMonths(1) from 2007-07-15 gives 2007-08-15")
  void test_plusMonths_long_normal() {
    sum(PLUS_MONTHS, JULY, 1, LocalDate.of(2007, 8, 15));
  }

  @Test
  @DisplayName("plusMonths(25) from 2007-07-15 gives 2009-08-15")
  void test_plusMonths_long_overYears() {
    sum(PLUS_MONTHS, JULY, 25, LocalDate.of(2009, 8, 15));
  }

  @Test
  @DisplayName("plusMonths(-1) from 2007-07-15 gives 2007-06-15")
  void test_plusMonths_long_negative() {
    sum(PLUS_MONTHS, JULY, -1, LocalDate.of(2007, 6, 15));
  }

  @Test
  @DisplayName("plusMonths(-7) from 2007-07-15 gives 2006-12-15")
  void test_plusMonths_long_negativeAcrossYear() {
    sum(PLUS_MONTHS, JULY, -7, LocalDate.of(2006, 12, 15));
  }

  @Test
  @DisplayName("plusMonths(-31) from 2007-07-15 gives 2004-12-15")
  void test_plusMonths_long_negativeOverYears() {
    sum(PLUS_MONTHS, JULY, -31, LocalDate.of(2004, 12, 15));
  }

  @Test
  @DisplayName("plusMonths(12) from 2008-02-29 gives 2009-02-28")
  void test_plusMonths_long_adjustDayFromLeapYear() {
    sum(PLUS_MONTHS, LocalDate.of(2008, 2, 29), 12, LocalDate.of(2009, 2, 28));
  }

  @Test
  @DisplayName("plusMonths(1) from 2007-03-31 gives 2007-04-30")
  void test_plusMonths_long_adjustDayFromMonthLength() {
    sum(PLUS_MONTHS, LocalDate.of(2007, 3, 31), 1, LocalDate.of(2007, 4, 30));
  }

  @Test
  @DisplayName("plusMonths(20 + 2147483647) from -0040-06-01 gives 178956932-09-01")
  void test_plusMonths_long_big() {
    long months = 20L + Integer.MAX_VALUE;
    sum(PLUS_MONTHS, LocalDate.of(-40, 6, 1), months,
        LocalDate.of((int) (-40L + months / 12), 6 + (int) (months % 12), 1));
  }

  @Test
  @DisplayName("plusMonths(1) from 12-01 of the last year is refused")
  void test_plusMonths_long_invalidTooLarge() {
    refused(PLUS_MONTHS, LocalDate.of(Year.MAX_VALUE, 12, 1), 1, DateTimeException.class);
  }

  @Test
  @DisplayName("plusMonths(the largest long) from 12-01 of the last year is refused")
  void test_plusMonths_long_invalidTooLargeMaxAddMax() {
    refused(PLUS_MONTHS, LocalDate.of(Year.MAX_VALUE, 12, 1), Long.MAX_VALUE,
        DateTimeException.class);
  }

  @Test
  @DisplayName("plusMonths(the least long) from 12-01 of the last year is refused")
  void test_plusMonths_long_invalidTooLargeMaxAddMin() {
    refused(PLUS_MONTHS, LocalDate.of(Year.MAX_VALUE, 12, 1), Long.MIN_VALUE,
        DateTimeException.class);
  }

  @Test
  @DisplayName("plusMonths(-1) from 01-01 of the first year is refused")
  void test_plusMonths_long_invalidTooSmall() {
    refused(PLUS_MONTHS, LocalDate.of(Year.MIN_VALUE, 1, 1), -1, DateTimeException.class);
  }

  @Test
  @DisplayName("plusWeeks(1) from 2007-07-15 gives 2007-07-22")
  void test_plusWeeks_normal() {
    sum(PLUS_WEEKS, JULY, 1, LocalDate.of(2007, 7, 22));
  }

  @Test
  @DisplayName("plusWeeks(9) from 2007-07-15 gives 2007-09-16")
  void test_plusWeeks_overMonths() {
    sum(PLUS_WEEKS, JULY, 9, LocalDate.of(2007, 9, 16));
  }

  @Test
  @DisplayName("plusWeeks(52) from 2006-07-16 gives 2007-07-15")
  void test_plusWeeks_overYears() {
    sum(PLUS_WEEKS, LocalDate.of(2006, 7, 16), 52, JULY);
  }

  @Test
  @DisplayName("plusWeeks(104) from 2007-07-15 a year back gives 2008-07-12")
  void test_plusWeeks_overLeapYears() {
    sum(PLUS_WEEKS, JULY.plusYears(-1), 104, LocalDate.of(2008, 7, 12));
  }

  @Test
  @DisplayName("plusWeeks(-1) from 2007-07-15 gives 2007-07-08")
  void test_plusWeeks_negative() {
    sum(PLUS_WEEKS, JULY, -1, LocalDate.of(2007, 7, 8));
  }

  @Test
  @DisplayName("plusWeeks(-28) from 2007-07-15 gives 2006-12-31")
  void test_plusWeeks_negativeAcrossYear() {
    sum(PLUS_WEEKS, JULY, -28, LocalDate.of(2006, 12, 31));
  }

  @Test
  @DisplayName("plusWeeks(-104) from 2007-07-15 gives 2005-07-17")
  void test_plusWeeks_negativeOverYears() {
    sum(PLUS_WEEKS, JULY, -104, LocalDate.of(2005, 7, 17));
  }

  @Test
  @DisplayName("plusWeeks(1) from 12-24 of the last year gives 12-31 of the last year")
  void test_plusWeeks_maximum() {
    sum(PLUS_WEEKS, LocalDate.of(Year.MAX_VALUE, 12, 24), 1, LocalDate.of(Year.MAX_VALUE, 12, 31));
  }

  @Test
  @DisplayName("plusWeeks(-1) from 01-08 of the first year gives 01-01 of the first year")
  void test_plusWeeks_minimum() {
    sum(PLUS_WEEKS, LocalDate.of(Year.MIN_VALUE, 1, 8), -1, LocalDate.of(Year.MIN_VALUE, 1, 1));
  }

  @Test
  @DisplayName("plusWeeks(1) from 12-25 of the last year is refused")
  void test_plusWeeks_invalidTooLarge() {
    refused(PLUS_WEEKS, LocalDate.of(Year.MAX_VALUE, 12, 25), 1, DateTimeException.class);
  }

  @Test
  @DisplayName("plusWeeks(-1) from 01-07 of the first year is refused")
  void test_plusWeeks_invalidTooSmall() {
    refused(PLUS_WEEKS, LocalDate.of(Year.MIN_VALUE, 1, 7), -1, DateTimeException.class);
  }

  @Test
  @DisplayName("plusWeeks(the largest long) from 12-25 of the last year is refused")
  void test_plusWeeks_invalidMaxMinusMax() {
    refused(PLUS_WEEKS, LocalDate.of(Year.MAX_VALUE, 12, 25), Long.MAX_VALUE,
        ArithmeticException.class);
  }

  @Test
  @DisplayName("plusWeeks(the least long) from 12-25 of the last year is refused")
  void test_plusWeeks_invalidMaxMinusMin() {
    refused(PLUS_WEEKS, LocalDate.of(Year.MAX_VALUE, 12, 25), Long.MIN_VALUE,
        ArithmeticException.class);
  }

  @Test
  @DisplayName("plusDays(1) from 2007-07-15 gives 2007-07-16")
  void test_plusDays_normal() {
    sum(PLUS_DAYS, JULY, 1, LocalDate.of(2007, 7, 16));
  }

  @Test
  @DisplayName("plusDays(62) from 2007-07-15 gives 2007-09-15")
  void test_plusDays_overMonths() {
    sum(PLUS_DAYS, JULY, 62, LocalDate.of(2007, 9, 15));
  }

  @Test
  @DisplayName("plusDays(366) from 2006-07-14 gives 2007-07-15")
  void test_plusDays_overYears() {
    sum(PLUS_DAYS, LocalDate.of(2006, 7, 14), 366, JULY);
  }

  @Test
  @DisplayName("plusDays(365 + 366) from 2007-07-15 a year back gives 2008-07-15")
  void test_plusDays_overLeapYears() {
    sum(PLUS_DAYS, JULY.plusYears(-1), 365 + 366, LocalDate.of(2008, 7, 15));
  }

  @Test
  @DisplayName("plusDays(-1) from 2007-07-15 gives 2007-07-14")
  void test_plusDays_negative() {
    sum(PLUS_DAYS, JULY, -1, LocalDate.of(2007, 7, 14));
  }

  @Test
  @DisplayName("plusDays(-196) from 2007-07-15 gives 2006-12-31")
  void test_plusDays_negativeAcrossYear() {
    sum(PLUS_DAYS, JULY, -196, LocalDate.of(2006, 12, 31));
  }

  @Test
  @DisplayName("plusDays(-730) from 2007-07-15 gives 2005-07-15")
  void test_plusDays_negativeOverYears() {
    sum(PLUS_DAYS, JULY, -730, LocalDate.of(2005, 7, 15));
  }

  @Test
  @DisplayName("plusDays(1) from 12-30 of the last year gives 12-31 of the last year")
  void test_plusDays_maximum() {
    sum(PLUS_DAYS, LocalDate.of(Year.MAX_VALUE, 12, 30), 1, LocalDate.of(Year.MAX_VALUE, 12, 31));
  }

  @Test
  @DisplayName("plusDays(-1) from 01-02 of the first year gives 01-01 of the first year")
  void test_plusDays_minimum() {
    sum(PLUS_DAYS, LocalDate.of(Year.MIN_VALUE, 1, 2), -1, LocalDate.of(Year.MIN_VALUE, 1, 1));
  }

  @Test
  @DisplayName("plusDays(1) from 12-31 of the last year is refused")
  void test_plusDays_invalidTooLarge() {
    refused(PLUS_DAYS, LocalDate.of(Year.MAX_VALUE, 12, 31), 1, DateTimeException.class);
  }

  @Test
  @DisplayName("plusDays(-1) from 01-01 of the first year is refused")
  void test_plusDays_invalidTooSmall() {
    refused(PLUS_DAYS, LocalDate.of(Year.MIN_VALUE, 1, 1), -1, DateTimeException.class);
  }

  @Test
  @DisplayName("plusDays(the largest long) from 12-31 of the last year is refused")
  void test_plusDays_overflowTooLarge() {
    refused(PLUS_DAYS, LocalDate.of(Year.MAX_VALUE, 12, 31), Long.MAX_VALUE,
        ArithmeticException.class);
  }

  @Test
  @DisplayName("plusDays(the least long) from 01-01 of the first year is refused")
  void test_plusDays_overflowTooSmall() {
    refused(PLUS_DAYS, LocalDate.of(Year.MIN_VALUE, 1, 1), Long.MIN_VALUE,
        ArithmeticException.class);
  }

  @Test
  @DisplayName("minusYears(1) from 2007-07-15 gives 2006-07-15")
  void test_minusYears_long_normal() {
    sum(MINUS_YEARS, JULY, 1, LocalDate.of(2006, 7, 15));
  }

  @Test
  @DisplayName("minusYears(-1) from 2007-07-15 gives 2008-07-15")
  void test_minusYears_long_negative() {
    sum(MINUS_YEARS, JULY, -1, LocalDate.of(2008, 7, 15));
  }

  @Test
  @DisplayName("minusYears(1) from 2008-02-29 gives 2007-02-28")
  void test_minusYears_long_adjustDay() {
    sum(MINUS_YEARS, LocalDate.of(2008, 2, 29), 1, LocalDate.of(2007, 2, 28));
  }

  @Test
  @DisplayName("minusYears(20 + 999999999) from 0040-06-01 gives -999999979-06-01")
  void test_minusYears_long_big() {
    long years = 20L + Year.MAX_VALUE;
    sum(MINUS_YEARS, LocalDate.of(40, 6, 1), years, LocalDate.of((int) (40L - years), 6, 1));
  }

  @Test
  @DisplayName("minusYears(-1) from 06-01 of the last year is refused")
  void test_minusYears_long_invalidTooLarge() {
    refused(MINUS_YEARS, LocalDate.of(Year.MAX_VALUE, 6, 1), -1, DateTimeException.class);
  }

  @Test
  @DisplayName("minusYears(the largest long) from 12-01 of the last year is refused")
  void test_minusYears_long_invalidTooLargeMaxAddMax() {
    refused(MINUS_YEARS, LocalDate.of(Year.MAX_VALUE, 12, 1), Long.MAX_VALUE,
        DateTimeException.class);
  }

  @Test
  @DisplayName("minusYears(the least long) from 12-01 of the last year is refused")
  void test_minusYears_long_invalidTooLargeMaxAddMin() {
    refused(MINUS_YEARS, LocalDate.of(Year.MAX_VALUE, 12, 1), Long.MIN_VALUE,
        DateTimeException.class);
  }

  @Test
  @DisplayName("minusYears(1) from 01-01 of the first year is refused")
  void test_minusYears_long_invalidTooSmall() {
    refused(MINUS_YEARS, LocalDate.of(Year.MIN_VALUE, 1, 1), 1, DateTimeException.class);
  }

  @Test
  @DisplayName("minusMonths(1) from 2007-07-15 gives 2007-06-15")
  void test_minusMonths_long_normal() {
    sum(MINUS_MONTHS, JULY, 1, LocalDate.of(2007, 6, 15));
  }

  @Test
  @DisplayName("minusMonths(25) from 2007-07-15 gives 2005-06-15")
  void test_minusMonths_long_overYears() {
    sum(MINUS_MONTHS, JULY, 25, LocalDate.of(2005, 6, 15));
  }

  @Test
  @DisplayName("minusMonths(-1) from 2007-07-15 gives 2007-08-15")
  void test_minusMonths_long_negative() {
    sum(MINUS_MONTHS, JULY, -1, LocalDate.of(2007, 8, 15));
  }

  @Test
  @DisplayName("minusMonths(-7) from 2007-07-15 gives 2008-02-15")
  void test_minusMonths_long_negativeAcrossYear() {
    sum(MINUS_MONTHS, JULY, -7, LocalDate.of(2008, 2, 15));
  }

  @Test
  @DisplayName("minusMonths(-31) from 2007-07-15 gives 2010-02-15")
  void test_minusMonths_long_negativeOverYears() {
    sum(MINUS_MONTHS, JULY, -31, LocalDate.of(2010, 2, 15));
  }

  @Test
  @DisplayName("minusMonths(12) from 2008-02-29 gives 2007-02-28")
  void test_minusMonths_long_adjustDayFromLeapYear() {
    sum(MINUS_MONTHS, LocalDate.of(2008, 2, 29), 12, LocalDate.of(2007, 2, 28));
  }

  @Test
  @DisplayName("minusMonths(1) from 2007-03-31 gives 2007-02-28")
  void test_minusMonths_long_adjustDayFromMonthLength() {
    sum(MINUS_MONTHS, LocalDate.of(2007, 3, 31), 1, LocalDate.of(2007, 2, 28));
  }

  @Test
  @DisplayName("minusMonths(20 + 2147483647) from 0040-06-01 gives -178956932-03-01")
  void test_minusMonths_long_big() {
    long months = 20L + Integer.MAX_VALUE;
    sum(MINUS_MONTHS, LocalDate.of(40, 6, 1), months,
        LocalDate.of((int) (40L - months / 12), 6 - (int) (months % 12), 1));
  }

  @Test
  @DisplayName("minusMonths(-1) from 12-01 of the last year is refused")
  void test_minusMonths_long_invalidTooLarge() {
    refused(MINUS_MONTHS, LocalDate.of(Year.MAX_VALUE, 12, 1), -1, DateTimeException.class);
  }

  @Test
  @DisplayName("minusMonths(the largest long) from 12-01 of the last year is refused")
  void test_minusMonths_long_invalidTooLargeMaxAddMax() {
    refused(MINUS_MONTHS, LocalDate.of(Year.MAX_VALUE, 12, 1), Long.MAX_VALUE,
        DateTimeException.class);
  }

  @Test
  @DisplayName("minusMonths(the least long) from 12-01 of the last year is refused")
  void test_minusMonths_long_invalidTooLargeMaxAddMin() {
    refused(MINUS_MONTHS, LocalDate.of(Year.MAX_VALUE, 12, 1), Long.MIN_VALUE,
        DateTimeException.class);
  }

  @Test
  @DisplayName("minusMonths(1) from 01-01 of the first year is refused")
  void test_minusMonths_long_invalidTooSmall() {
    refused(MINUS_MONTHS, LocalDate.of(Year.MIN_VALUE, 1, 1), 1, DateTimeException.class);
  }

  @Test
  @DisplayName("minusWeeks(1) from 2007-07-15 gives 2007-07-08")
  void test_minusWeeks_normal() {
    sum(MINUS_WEEKS, JULY, 1, LocalDate.of(2007, 7, 8));
  }

  @Test
  @DisplayName("minusWeeks(9) from 2007-07-15 gives 2007-05-13")
  void test_minusWeeks_overMonths() {
    sum(MINUS_WEEKS, JULY, 9, LocalDate.of(2007, 5, 13));
  }

  @Test
  @DisplayName("minusWeeks(52) from 2008-07-13 gives 2007-07-15")
  void test_minusWeeks_overYears() {
    sum(MINUS_WEEKS, LocalDate.of(2008, 7, 13), 52, JULY);
  }

  @Test
  @DisplayName("minusWeeks(104) from 2007-07-15 a year on gives 2006-07-18")
  void test_minusWeeks_overLeapYears() {
    sum(MINUS_WEEKS, JULY.minusYears(-1), 104, LocalDate.of(2006, 7, 18));
  }

  @Test
  @DisplayName("minusWeeks(-1) from 2007-07-15 gives 2007-07-22")
  void test_minusWeeks_negative() {
    sum(MINUS_WEEKS, JULY, -1, LocalDate.of(2007, 7, 22));
  }

  @Test
  @DisplayName("minusWeeks(-28) from 2007-07-15 gives 2008-01-27")
  void test_minusWeeks_negativeAcrossYear() {
    sum(MINUS_WEEKS, JULY, -28, LocalDate.of(2008, 1, 27));
  }

  @Test
  @DisplayName("minusWeeks(-104) from 2007-07-15 gives 2009-07-12")
  void test_minusWeeks_negativeOverYears() {
    sum(MINUS_WEEKS, JULY, -104, LocalDate.of(2009, 7, 12));
  }

  @Test
  @DisplayName("minusWeeks(-1) from 12-24 of the last year gives 12-31 of the last year")
  void test_minusWeeks_maximum() {
    sum(MINUS_WEEKS, LocalDate.of(Year.MAX_VALUE, 12, 24), -1,
        LocalDate.of(Year.MAX_VALUE, 12, 31));
  }

  @Test
  @DisplayName("minusWeeks(1) from 01-08 of the first year gives 01-01 of the first year")
  void test_minusWeeks_minimum() {
    sum(MINUS_WEEKS, LocalDate.of(Year.MIN_VALUE, 1, 8), 1, LocalDate.of(Year.MIN_VALUE, 1, 1));
  }

  @Test
  @DisplayName("minusWeeks(-1) from 12-25 of the last year is refused")
  void test_minusWeeks_invalidTooLarge() {
    refused(MINUS_WEEKS, LocalDate.of(Year.MAX_VALUE, 12, 25), -1, DateTimeException.class);
  }

  @Test
  @DisplayName("minusWeeks(1) from 01-07 of the first year is refused")
  void test_minusWeeks_invalidTooSmall() {
    refused(MINUS_WEEKS, LocalDate.of(Year.MIN_VALUE, 1, 7), 1, DateTimeException.class);
  }

  @Test
  @DisplayName("minusWeeks(the largest long) from 12-25 of the last year is refused")
  void test_minusWeeks_invalidMaxMinusMax() {
    refused(MINUS_WEEKS, LocalDate.of(Year.MAX_VALUE, 12, 25), Long.MAX_VALUE,
        ArithmeticException.class);
  }

  @Test
  @DisplayName("minusWeeks(the least long) from 12-25 of the last year is refused")
  void test_minusWeeks_invalidMaxMinusMin() {
    refused(MINUS_WEEKS, LocalDate.of(Year.MAX_VALUE, 12, 25), Long.MIN_VALUE,
        ArithmeticException.class);
  }

  @Test
  @DisplayName("minusDays(1) from 2007-07-15 gives 2007-07-14")
  void test_minusDays_normal() {
    sum(MINUS_DAYS, JULY, 1, LocalDate.of(2007, 7, 14));
  }

  @Test
  @DisplayName("minusDays(62) from 2007-07-15 gives 2007-05-14")
  void test_minusDays_overMonths() {
    sum(MINUS_DAYS, JULY, 62, LocalDate.of(2007, 5, 14));
  }

  @Test
  @DisplayName("minusDays(367) from 2008-07-16 gives 2007-07-15")
  void test_minusDays_overYears() {
    sum(MINUS_DAYS, LocalDate.of(2008, 7, 16), 367, JULY);
  }

  @Test
  @DisplayName("minusDays(365 + 366) from 2007-07-15 two years on gives 2007-07-15")
  void test_minusDays_overLeapYears() {
    sum(MINUS_DAYS, JULY.plusYears(2), 365 + 366, JULY);
  }

  @Test
  @DisplayName("minusDays(-1) from 2007-07-15 gives 2007-07-16")
  void test_minusDays_negative() {
    sum(MINUS_DAYS, JULY, -1, LocalDate.of(2007, 7, 16));
  }

  @Test
  @DisplayName("minusDays(-169) from 2007-07-15 gives 2007-12-31")
  void test_minusDays_negativeAcrossYear() {
    sum(MINUS_DAYS, JULY, -169, LocalDate.of(2007, 12, 31));
  }

  @Test
  @DisplayName("minusDays(-731) from 2007-07-15 gives 2009-07-15")
  void test_minusDays_negativeOverYears() {
    sum(MINUS_DAYS, JULY, -731, LocalDate.of(2009, 7, 15));
  }

  @Test
  @DisplayName("minusDays(-1) from 12-30 of the last year gives 12-31 of the last year")
  void test_minusDays_maximum() {
    sum(MINUS_DAYS, LocalDate.of(Year.MAX_VALUE, 12, 30), -1, LocalDate.of(Year.MAX_VALUE, 12, 31));
  }

  @Test
  @DisplayName("minusDays(1) from 01-02 of the first year gives 01-01 of the first year")
  void test_minusDays_minimum() {
    sum(MINUS_DAYS, LocalDate.of(Year.MIN_VALUE, 1, 2), 1, LocalDate.of(Year.MIN_VALUE, 1, 1));
  }

  @Test
  @DisplayName("minusDays(-1) from 12-31 of the last year is refused")
  void test_minusDays_invalidTooLarge() {
    refused(MINUS_DAYS, LocalDate.of(Year.MAX_VALUE, 12, 31), -1, DateTimeException.class);
  }

  @Test
  @DisplayName("minusDays(1) from 01-01 of the first year is refused")
  void test_minusDays_invalidTooSmall() {
    refused(MINUS_DAYS, LocalDate.of(Year.MIN_VALUE, 1, 1), 1, DateTimeException.class);
  }

  @Test
  @DisplayName("minusDays(the least long) from 12-31 of the last year is refused")
  void test_minusDays_overflowTooLarge() {
    refused(MINUS_DAYS, LocalDate.of(Year.MAX_VALUE, 12, 31), Long.MIN_VALUE,
        ArithmeticException.class);
  }

  @Test
  @DisplayName("minusDays(the largest long) from 01-01 of the first year is refused")
  void test_minusDays_overflowTooSmall() {
    refused(MINUS_DAYS, LocalDate.of(Year.MIN_VALUE, 1, 1), Long.MAX_VALUE,
        ArithmeticException.class);
  }
}

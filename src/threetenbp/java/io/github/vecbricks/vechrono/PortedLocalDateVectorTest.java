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
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Month;
import java.time.Year;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalField;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.ToIntFunction;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The cases of threetenbp's {@code TestLocalDate} for the methods of {@link LocalDateVector}, under
 * its test names. Each loop of the source is one call, and {@link PortedRows} brings every other
 * case to each lane.
 */
@DisplayName("PortedLocalDateVectorTest: the cases of TestLocalDate, through LocalDateVector")
class PortedLocalDateVectorTest {

  private static final int[][] DATES = {
      {2008, 7, 5}, {2007, 7, 5}, {2006, 7, 5}, {2005, 7, 5}, {2004, 1, 1}, {-1, 1, 2}};

  private static LocalDateVector dates(List<LocalDate> rows) {
    return LocalDateVector.ofEpochDay(rows.stream().mapToLong(LocalDate::toEpochDay).toArray());
  }

  // plusDays is no step for these two, since it counts in epoch days itself.

  private static LocalDate next(LocalDate date) {
    int newDayOfMonth = date.getDayOfMonth() + 1;
    if (newDayOfMonth <= date.getMonth().length(Year.isLeap(date.getYear()))) {
      return date.withDayOfMonth(newDayOfMonth);
    }
    date = date.withDayOfMonth(1);
    if (date.getMonth() == Month.DECEMBER) {
      date = date.withYear(date.getYear() + 1);
    }
    return date.with(date.getMonth().plus(1));
  }

  private static LocalDate previous(LocalDate date) {
    int newDayOfMonth = date.getDayOfMonth() - 1;
    if (newDayOfMonth > 0) {
      return date.withDayOfMonth(newDayOfMonth);
    }
    date = date.with(date.getMonth().minus(1));
    if (date.getMonth() == Month.DECEMBER) {
      date = date.withYear(date.getYear() - 1);
    }
    return date.withDayOfMonth(date.getMonth().length(Year.isLeap(date.getYear())));
  }

  /** The days from {@code first} on, a day of {@code sign} each, are those that the steps give. */
  private static void walk(long first, int count, int sign, UnaryOperator<LocalDate> step) {
    long[] day = new long[count];
    long[][] expected = new long[3][count];
    LocalDate date = LocalDate.of(0, 1, 1);
    for (int i = 0; i < count; i++) {
      day[i] = first + (long) sign * i;
      assertEquals(date, LocalDate.ofEpochDay(day[i]), "java.time");
      expected[0][i] = date.getYear();
      expected[1][i] = date.getMonthValue();
      expected[2][i] = date.getDayOfMonth();
      date = step.apply(date);
    }
    var got = LocalDateVector.ofEpochDay(day);
    assertArrayEquals(expected[0], got.getYear());
    assertArrayEquals(expected[1], got.getMonthValue());
    assertArrayEquals(expected[2], got.getDayOfMonth());
  }

  @Test
  @DisplayName("ofEpochDay gives each date from the year -3506 to 3886, and both ends")
  void factory_ofEpochDay() {
    long date_0000_01_01 = -678941 - 40587;
    long[] days = {0, date_0000_01_01, date_0000_01_01 - 1, LocalDate.MAX.toEpochDay(),
        LocalDate.MIN.toEpochDay()};
    int[][] expected = {{1970, 1, 1}, {0, 1, 1}, {-1, 12, 31}, {Year.MAX_VALUE, 12, 31},
        {Year.MIN_VALUE, 1, 1}};
    for (int i = 0; i < days.length; i++) {
      int[] date = expected[i];
      assertEquals(LocalDate.of(date[0], date[1], date[2]), LocalDate.ofEpochDay(days[i]),
          "java.time");
    }
    PortedRows.everyRow(List.of(0, 1, 2, 3, 4), rows -> {
      var got = LocalDateVector.ofEpochDay(rows.stream().mapToLong(row -> days[row]).toArray());
      assertArrayEquals(rows.stream().mapToLong(row -> expected[row][0]).toArray(), got.getYear());
      assertArrayEquals(
          rows.stream().mapToLong(row -> expected[row][1]).toArray(), got.getMonthValue());
      assertArrayEquals(
          rows.stream().mapToLong(row -> expected[row][2]).toArray(), got.getDayOfMonth());
    });
    walk(date_0000_01_01, (int) (700000 - date_0000_01_01), 1,
        PortedLocalDateVectorTest::next);
    walk(date_0000_01_01, (int) (date_0000_01_01 + 2000000), -1,
        PortedLocalDateVectorTest::previous);
  }

  private static void refused(long day) {
    assertThrows(DateTimeException.class, () -> LocalDate.ofEpochDay(day), "java.time");
    PortedRows.refused(day, 0, (days, zeros) -> () -> LocalDateVector.ofEpochDay(days));
  }

  @Test
  @DisplayName("ofEpochDay throws for the day after the last")
  void factory_ofEpochDay_aboveMax() {
    refused(LocalDate.MAX.toEpochDay() + 1);
  }

  @Test
  @DisplayName("ofEpochDay throws for the day before the first")
  void factory_ofEpochDay_belowMin() {
    refused(LocalDate.MIN.toEpochDay() - 1);
  }

  /** {@code of} of the rows, each a year, a month and a day of the month. */
  private static LocalDateVector of(List<int[]> rows) {
    long[][] in = new long[3][];
    for (int f = 0; f < 3; f++) {
      int field = f;
      in[f] = rows.stream().mapToLong(row -> row[field]).toArray();
    }
    return LocalDateVector.of(in[0], in[1], in[2]);
  }

  @Test
  @DisplayName("of gives the source's 15 July 2007")
  void factory_of_ints() {
    PortedRows.everyRow(List.of(new int[] {2007, 7, 15}, new int[] {2007, 7, 16}), rows -> {
      var got = of(rows);
      assertArrayEquals(rows.stream().mapToLong(row -> row[0]).toArray(), got.getYear());
      assertArrayEquals(rows.stream().mapToLong(row -> row[1]).toArray(), got.getMonthValue());
      assertArrayEquals(rows.stream().mapToLong(row -> row[2]).toArray(), got.getDayOfMonth());
    });
  }

  private static void noDate(int year, int month, int dayOfMonth) {
    assertThrows(DateTimeException.class, () -> LocalDate.of(year, month, dayOfMonth), "java.time");
    PortedRows.everyRow(
        List.of(new int[] {year, month, dayOfMonth}, new int[] {2007, 7, 15}),
        rows -> assertThrows(DateTimeException.class, () -> of(rows)));
  }

  @Test
  @DisplayName("of refuses 29 February of 2007")
  void factory_of_ints_29febNonLeap() {
    noDate(2007, 2, 29);
  }

  @Test
  @DisplayName("of refuses 31 April")
  void factory_of_ints_31apr() {
    noDate(2007, 4, 31);
  }

  @Test
  @DisplayName("of refuses day 0 of January")
  void factory_of_ints_dayTooLow() {
    noDate(2007, 1, 0);
  }

  @Test
  @DisplayName("of refuses day 32 of January")
  void factory_of_ints_dayTooHigh() {
    noDate(2007, 1, 32);
  }

  @Test
  @DisplayName("of refuses month 0")
  void factory_of_ints_monthTooLow() {
    noDate(2007, 0, 1);
  }

  @Test
  @DisplayName("of refuses month 13")
  void factory_of_ints_monthTooHigh() {
    noDate(2007, 13, 1);
  }

  @Test
  @DisplayName("of refuses the least int as a year")
  void factory_of_ints_yearTooLow() {
    noDate(Integer.MIN_VALUE, 1, 1);
  }

  /** The dates of the steps from 0000-01-01 have days from {@code first}, {@code sign} apart. */
  private static void days(long first, int count, int sign, UnaryOperator<LocalDate> step) {
    long[] expected = new long[count];
    long[][] in = new long[3][count];
    LocalDate date = LocalDate.of(0, 1, 1);
    for (int i = 0; i < count; i++) {
      expected[i] = first + (long) sign * i;
      in[0][i] = date.getYear();
      in[1][i] = date.getMonthValue();
      in[2][i] = date.getDayOfMonth();
      date = step.apply(date);
    }
    assertArrayEquals(expected, LocalDateVector.of(in[0], in[1], in[2]).toEpochDay());
  }

  @Test
  @DisplayName("toEpochDay gives the day of each date from the year -3506 to 3886")
  void test_toEpochDay() {
    long date_0000_01_01 = -678941 - 40587;
    days(date_0000_01_01, (int) (700000 - date_0000_01_01), 1, PortedLocalDateVectorTest::next);
    days(date_0000_01_01, (int) (date_0000_01_01 + 2000000), -1,
        PortedLocalDateVectorTest::previous);
    int[][] dates = {{1858, 11, 17}, {1, 1, 1}, {1995, 9, 27}, {1970, 1, 1}, {-1, 12, 31}};
    long[] expected = {-40587, -678575 - 40587, 49987 - 40587, 0, -678942 - 40587};
    PortedRows.everyRow(List.of(0, 1, 2, 3, 4), rows -> assertArrayEquals(
        rows.stream().mapToLong(row -> expected[row]).toArray(),
        of(rows.stream().map(row -> dates[row]).toList()).toEpochDay()));
  }

  private static List<LocalDate> sampleDates() {
    return Arrays.stream(DATES).map(d -> LocalDate.of(d[0], d[1], d[2])).toList();
  }

  /** What the source's date of each row's case gives. */
  private static long[] expected(List<LocalDate> rows, ToIntFunction<int[]> of) {
    List<LocalDate> cases = sampleDates();
    return rows.stream().mapToLong(row -> of.applyAsInt(DATES[cases.indexOf(row)])).toArray();
  }

  @Test
  @DisplayName("getYear, getMonthValue and getDayOfMonth give the source's sample dates")
  void test_get() {
    PortedRows.everyRow(sampleDates(), rows -> {
      var got = dates(rows);
      assertArrayEquals(expected(rows, date -> date[0]), got.getYear());
      assertArrayEquals(expected(rows, date -> date[1]), got.getMonthValue());
      assertArrayEquals(expected(rows, date -> date[2]), got.getDayOfMonth());
    });
  }

  @Test
  @DisplayName("getDayOfYear is the days of the months before and the day of the month")
  void test_getDOY() {
    PortedRows.everyRow(sampleDates(), rows -> assertArrayEquals(expected(rows, date -> {
      int total = date[2];
      for (int month = 1; month < date[1]; month++) {
        total += Month.of(month).length(Year.isLeap(date[0]));
      }
      return total;
    }), dates(rows).getDayOfYear()));
  }

  @Test
  @DisplayName("get gives each int field of the source's sample date")
  void test_get_TemporalField() {
    var sample = LocalDate.of(2008, 6, 30);
    TemporalField[] fields = {ChronoField.YEAR, ChronoField.MONTH_OF_YEAR,
        ChronoField.DAY_OF_MONTH, ChronoField.DAY_OF_WEEK, ChronoField.DAY_OF_YEAR,
        ChronoField.YEAR_OF_ERA, ChronoField.ERA};
    long[] expected = {2008, 6, 30, 1, 182, 2008, 1};
    PortedRows.everyRow(List.of(sample, sample.plusDays(1)), rows -> {
      for (int f = 0; f < fields.length; f++) {
        long[] values = dates(rows).get(fields[f]);
        for (int i = 0; i < rows.size(); i++) {
          if (rows.get(i).equals(sample)) {
            assertEquals(expected[f], values[i], fields[f].toString());
          }
        }
      }
    });
  }

  private static void refusedField(TemporalField field) {
    LocalDate date = LocalDate.of(2007, 7, 15);
    assertThrows(DateTimeException.class, () -> date.get(field), "java.time");
    assertThrows(DateTimeException.class, () -> dates(List.of(date)).get(field));
  }

  @Test
  @DisplayName("get throws for EPOCH_DAY, which no int holds")
  void test_get_TemporalField_tooBig() {
    refusedField(ChronoField.EPOCH_DAY);
  }

  @Test
  @DisplayName("get throws for a null field")
  void test_get_TemporalField_null() {
    var in = dates(List.of(LocalDate.of(2007, 7, 15)));
    assertThrows(NullPointerException.class, () -> in.get(null));
  }

  @Test
  @DisplayName("get throws for a field of the time")
  void test_get_TemporalField_timeField() {
    refusedField(ChronoField.AMPM_OF_DAY);
  }

  @Test
  @DisplayName("get of DAY_OF_WEEK walks from Monday through every day of 2007")
  void test_getDayOfWeek() {
    var rows = new ArrayList<LocalDate>();
    for (Month month : Month.values()) {
      for (int day = 1; day <= month.length(false); day++) {
        rows.add(LocalDate.of(2007, month, day));
      }
    }
    DayOfWeek expected = DayOfWeek.MONDAY;
    for (long value : dates(rows).get(ChronoField.DAY_OF_WEEK)) {
      assertEquals(expected.getValue(), value);
      expected = expected.plus(1);
    }
  }

  private static void lengthOfMonth(int year, int february) {
    int[] lengths = {31, february, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
    var cases = Arrays.stream(Month.values()).map(month -> LocalDate.of(year, month, 1)).toList();
    PortedRows.everyRow(cases, rows -> assertArrayEquals(
        rows.stream().mapToLong(row -> lengths[row.getMonthValue() - 1]).toArray(),
        dates(rows).lengthOfMonth()));
  }

  @Test
  @DisplayName("lengthOfMonth gives the twelve lengths of 2007")
  void test_lengthOfMonth_notLeapYear() {
    lengthOfMonth(2007, 28);
  }

  @Test
  @DisplayName("lengthOfMonth gives the twelve lengths of 2008, a leap year")
  void test_lengthOfMonth_leapYear() {
    lengthOfMonth(2008, 29);
  }

  /** The source's {@code atStartOfDay(zone)}, in two steps. */
  private static void atStartOfDay(LocalDate date, ZoneId zone, LocalDateTime expected) {
    assertEquals(ZonedDateTime.of(expected, zone), date.atStartOfDay(zone), "java.time");
    PortedRows.everyRow(List.of(date, date.minusDays(1), date.plusDays(1)), rows ->
        ZonedDateTimeVectorTest.check(rows.size(), null, zone,
            i -> rows.get(i).atStartOfDay(zone), dates(rows).atStartOfDay().atZone(zone)));
  }

  @Test
  @DisplayName("atStartOfDay and atZone give midnight in Paris")
  void test_atStartOfDay() {
    atStartOfDay(LocalDate.of(2008, 6, 30), ZoneId.of("Europe/Paris"),
        LocalDateTime.of(2008, 6, 30, 0, 0));
  }

  @Test
  @DisplayName("atStartOfDay and atZone give 01:00 where a gap of Gaza starts at midnight")
  void test_atStartOfDay_dstGap() {
    atStartOfDay(LocalDate.of(2007, 4, 1), ZoneId.of("Asia/Gaza"),
        LocalDateTime.of(2007, 4, 1, 1, 0));
  }
}

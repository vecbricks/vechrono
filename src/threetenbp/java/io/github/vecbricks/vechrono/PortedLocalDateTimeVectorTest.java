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
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Month;
import java.time.Year;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalField;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.ToIntFunction;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The cases of threetenbp's {@code TestLocalDateTime} for the methods of {@link
 * LocalDateTimeVector}, under its test names. Each loop of the source is one call, and
 * {@link PortedRows} brings every other case to each lane.
 */
@DisplayName(
    "PortedLocalDateTimeVectorTest: the cases of TestLocalDateTime, through LocalDateTimeVector")
class PortedLocalDateTimeVectorTest {

  private static final int COUNT = 100_000;
  private static final ZoneOffset OFFSET_PONE = ZoneOffset.ofHours(1);
  private static final ZoneOffset OFFSET_PTWO = ZoneOffset.ofHours(2);
  private static final LocalDateTime EPOCH = LocalDateTime.of(1970, 1, 1, 0, 0);

  private static LocalDateTimeVector vector(IntFunction<LocalDateTime> row) {
    return PortedRows.locals(IntStream.range(0, COUNT).mapToObj(row).toList());
  }

  private static LocalDateTimeVector of(List<int[]> rows) {
    long[][] in = new long[7][];
    for (int f = 0; f < 7; f++) {
      int field = f;
      in[f] = rows.stream().mapToLong(row -> row[field]).toArray();
    }
    return LocalDateTimeVector.of(in[0], in[1], in[2], in[3], in[4], in[5], in[6]);
  }

  private static LocalDateTime local(int... f) {
    return LocalDateTime.of(f[0], f[1], f[2], f[3], f[4], f[5], f[6]);
  }

  @Test
  @DisplayName("of gives the source's half past twelve of 15 July 2007")
  void factory_of_7ints() {
    PortedRows.everyRow(List.of(new int[] {2007, 7, 15, 12, 30, 40, 987654321},
        new int[] {2007, 7, 16, 0, 0, 0, 0}), rows -> {
          var got = of(rows);
          List<long[]> fields = List.of(got.getYear(), got.getMonthValue(), got.getDayOfMonth(),
              got.getHour(), got.getMinute(), got.getSecond(), got.getNano());
          for (int f = 0; f < 7; f++) {
            int field = f;
            assertArrayEquals(
                rows.stream().mapToLong(row -> row[field]).toArray(), fields.get(f));
          }
        });
  }

  private static void noLocalTime(int... fields) {
    assertThrows(DateTimeException.class, () -> local(fields), "java.time");
    PortedRows.everyRow(
        List.of(fields, new int[] {2007, 7, 15, 12, 30, 40, 987654321}),
        rows -> assertThrows(DateTimeException.class, () -> of(rows)));
  }

  @Test
  @DisplayName("of refuses the least int as a year")
  void factory_of_7ints_yearTooLow() {
    noLocalTime(Integer.MIN_VALUE, 7, 15, 12, 30, 40, 987654321);
  }

  @Test
  @DisplayName("of refuses month 0")
  void factory_of_7ints_monthTooLow() {
    noLocalTime(2007, 0, 15, 12, 30, 40, 987654321);
  }

  @Test
  @DisplayName("of refuses month 13")
  void factory_of_7ints_monthTooHigh() {
    noLocalTime(2007, 13, 15, 12, 30, 40, 987654321);
  }

  @Test
  @DisplayName("of refuses day -1")
  void factory_of_7ints_dayTooLow() {
    noLocalTime(2007, 7, -1, 12, 30, 40, 987654321);
  }

  @Test
  @DisplayName("of refuses day 32 of July")
  void factory_of_7ints_dayTooHigh() {
    noLocalTime(2007, 7, 32, 12, 30, 40, 987654321);
  }

  @Test
  @DisplayName("of refuses hour -1")
  void factory_of_7ints_hourTooLow() {
    noLocalTime(2007, 7, 15, -1, 30, 40, 987654321);
  }

  @Test
  @DisplayName("of refuses hour 24")
  void factory_of_7ints_hourTooHigh() {
    noLocalTime(2007, 7, 15, 24, 30, 40, 987654321);
  }

  @Test
  @DisplayName("of refuses minute -1")
  void factory_of_7ints_minuteTooLow() {
    noLocalTime(2007, 7, 15, 12, -1, 40, 987654321);
  }

  @Test
  @DisplayName("of refuses minute 60")
  void factory_of_7ints_minuteTooHigh() {
    noLocalTime(2007, 7, 15, 12, 60, 40, 987654321);
  }

  @Test
  @DisplayName("of refuses second -1")
  void factory_of_7ints_secondTooLow() {
    noLocalTime(2007, 7, 15, 12, 30, -1, 987654321);
  }

  @Test
  @DisplayName("of refuses second 60")
  void factory_of_7ints_secondTooHigh() {
    noLocalTime(2007, 7, 15, 12, 30, 60, 987654321);
  }

  @Test
  @DisplayName("of refuses nanosecond -1")
  void factory_of_7ints_nanoTooLow() {
    noLocalTime(2007, 7, 15, 12, 30, 40, -1);
  }

  @Test
  @DisplayName("of refuses nanosecond 10^9")
  void factory_of_7ints_nanoTooHigh() {
    noLocalTime(2007, 7, 15, 12, 30, 40, 1000000000);
  }

  private static void ofInstant(long second, int nano, ZoneId zone, LocalDateTime expected) {
    Instant instant = Instant.ofEpochSecond(second, nano);
    assertEquals(expected, LocalDateTime.ofInstant(instant, zone), "java.time");
    PortedRows.aroundInstants(zone, List.of(instant), rows -> {
      var got = LocalDateTimeVector.ofInstant(PortedRows.instants(rows), zone);
      var want = PortedRows.locals(
          rows.stream().map(row -> LocalDateTime.ofInstant(row, zone)).toList());
      assertArrayEquals(want.secondArray(), got.secondArray());
      assertArrayEquals(want.nanoArray(), got.nanoArray());
    });
  }

  @Test
  @DisplayName("ofInstant gives the local time of a zone, Paris")
  void factory_ofInstant_zone() {
    ofInstant(86_400 + 3600 + 120 + 4, 500, ZoneId.of("Europe/Paris"),
        LocalDateTime.of(1970, 1, 2, 2, 2, 4, 500));
  }

  @Test
  @DisplayName("ofInstant gives the local time of an offset, on the day before")
  void factory_ofInstant_offset() {
    ofInstant(86_400 + 3600 + 120 + 4, 500, ZoneOffset.ofHours(-2),
        LocalDateTime.of(1970, 1, 1, 23, 2, 4, 500));
  }

  @Test
  @DisplayName("ofInstant gives the local time of an offset before 1970")
  void factory_ofInstant_offsetBeforeEpoch() {
    ofInstant(-86_400 + 4, 500, OFFSET_PTWO, LocalDateTime.of(1969, 12, 31, 2, 0, 4, 500));
  }

  /**
   * The source takes {@code Long.MAX_VALUE} and {@code Long.MIN_VALUE}, which {@code Instant} and
   * {@link InstantVector} refuse already. These are the seconds next to the ends of {@code
   * LocalDateTime}, which they hold, so that {@code ofInstant} is what refuses them.
   */
  private static void refusedInstant(long second) {
    Instant instant = Instant.ofEpochSecond(second);
    assertThrows(DateTimeException.class,
        () -> LocalDateTime.ofInstant(instant, ZoneOffset.UTC), "java.time");
    PortedRows.refused(second, 0, (seconds, nanos) -> {
      var in = InstantVector.wrap(seconds, nanos);
      return () -> LocalDateTimeVector.ofInstant(in, ZoneOffset.UTC);
    });
  }

  @Test
  @DisplayName("ofInstant throws for an instant past the last local time")
  void factory_ofInstant_instantTooBig() {
    refusedInstant(LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC) + 1);
  }

  @Test
  @DisplayName("ofInstant throws for an instant before the first local time")
  void factory_ofInstant_instantTooSmall() {
    refusedInstant(LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC) - 1);
  }

  @Test
  @DisplayName("ofInstant throws for null instants")
  void factory_ofInstant_nullInstant() {
    assertThrows(
        NullPointerException.class, () -> LocalDateTimeVector.ofInstant(null, ZoneOffset.UTC));
  }

  @Test
  @DisplayName("ofInstant throws for a null zone")
  void factory_ofInstant_nullZone() {
    var in = InstantVector.wrap(new long[1], new long[1]);
    assertThrows(NullPointerException.class, () -> LocalDateTimeVector.ofInstant(in, null));
  }

  private static void atZone(LocalDateTime local, ZoneId zone, LocalDateTime expected,
      ZoneOffset offset) {
    assertEquals(ZonedDateTime.ofStrict(expected, offset, zone), local.atZone(zone), "java.time");
    PortedRows.aroundLocals(zone, List.of(local), rows -> ZonedDateTimeVectorTest.check(rows.size(),
        null, zone, i -> rows.get(i).atZone(zone), PortedRows.locals(rows).atZone(zone)));
  }

  @Test
  @DisplayName("atZone gives Paris its summer offset in June")
  void test_atZone() {
    LocalDateTime local = LocalDateTime.of(2008, 6, 30, 11, 30);
    atZone(local, ZoneId.of("Europe/Paris"), local, OFFSET_PTWO);
  }

  @Test
  @DisplayName("atZone takes a fixed offset as the zone")
  void test_atZone_Offset() {
    LocalDateTime local = LocalDateTime.of(2008, 6, 30, 11, 30);
    atZone(local, OFFSET_PTWO, local, OFFSET_PTWO);
  }

  @Test
  @DisplayName("atZone moves the start of a gap of Gaza to its end")
  void test_atZone_dstGap() {
    ZoneId gaza = ZoneId.of("Asia/Gaza");
    LocalDateTime end = LocalDateTime.of(2007, 4, 1, 1, 0);
    atZone(LocalDateTime.of(2007, 4, 1, 0, 0), gaza, end, end.atZone(gaza).getOffset());
  }

  @Test
  @DisplayName("atZone takes the earlier offset in an overlap of Paris")
  void test_atZone_dstOverlap() {
    LocalDateTime local = LocalDateTime.of(2007, 10, 28, 2, 30);
    atZone(local, ZoneId.of("Europe/Paris"), local, OFFSET_PTWO);
  }

  @Test
  @DisplayName("atZone throws for a null zone")
  void test_atZone_nullTimeZone() {
    var in = LocalDateTimeVector.wrap(new long[1], new long[1]);
    assertThrows(NullPointerException.class, () -> in.atZone(null));
  }

  @Test
  @DisplayName("getHour, getMinute, getSecond and getNano give each row's time of day")
  void test_get_times() {
    List<LocalDateTime> cases = new ArrayList<>();
    // The source's table: each of the four is 0 or 1, the last one the fastest.
    for (int i = 0; i < 16; i++) {
      cases.add(LocalDateTime.of(2007, 7, 15, i >> 3, i >> 2 & 1, i >> 1 & 1, i & 1));
    }
    PortedRows.everyRow(cases, rows -> {
      var got = PortedRows.locals(rows);
      assertArrayEquals(field(rows, cases, 3), got.getHour());
      assertArrayEquals(field(rows, cases, 2), got.getMinute());
      assertArrayEquals(field(rows, cases, 1), got.getSecond());
      assertArrayEquals(field(rows, cases, 0), got.getNano());
    });
  }

  @Test
  @DisplayName("getYear, getMonthValue and getDayOfMonth give the source's sample dates")
  void test_get_dates() {
    PortedRows.everyRow(sampleDates(), rows -> {
      var got = PortedRows.locals(rows);
      assertArrayEquals(dates(rows, date -> date[0]), got.getYear());
      assertArrayEquals(dates(rows, date -> date[1]), got.getMonthValue());
      assertArrayEquals(dates(rows, date -> date[2]), got.getDayOfMonth());
    });
  }

  @Test
  @DisplayName("getDayOfYear is the days of the months before and the day of the month")
  void test_getDOY() {
    PortedRows.everyRow(sampleDates(), rows -> assertArrayEquals(dates(rows, date -> {
      int total = date[2];
      for (int month = 1; month < date[1]; month++) {
        total += Month.of(month).length(Year.isLeap(date[0]));
      }
      return total;
    }), PortedRows.locals(rows).getDayOfYear()));
  }

  @Test
  @DisplayName("get gives each int field of the source's sample time")
  void test_get_DateTimeField() {
    var sample = LocalDateTime.of(2008, 6, 30, 12, 30, 40, 987654321);
    var later = sample.plusDays(1);
    PortedRows.everyRow(List.of(sample, later), rows -> {
      var got = PortedRows.locals(rows);
      TemporalField[] fields = {ChronoField.YEAR, ChronoField.MONTH_OF_YEAR,
          ChronoField.DAY_OF_MONTH, ChronoField.DAY_OF_WEEK, ChronoField.DAY_OF_YEAR,
          ChronoField.HOUR_OF_DAY, ChronoField.MINUTE_OF_HOUR, ChronoField.SECOND_OF_MINUTE,
          ChronoField.NANO_OF_SECOND, ChronoField.HOUR_OF_AMPM, ChronoField.AMPM_OF_DAY};
      long[] expected = {2008, 6, 30, 1, 182, 12, 30, 40, 987654321, 0, 1};
      for (int f = 0; f < fields.length; f++) {
        long[] values = got.get(fields[f]);
        for (int i = 0; i < rows.size(); i++) {
          if (rows.get(i).equals(sample)) {
            assertEquals(expected[f], values[i], fields[f].toString());
          }
        }
      }
    });
  }

  @Test
  @DisplayName("get of DAY_OF_WEEK walks from Monday through every day of 2007")
  void test_getDayOfWeek() {
    var rows = new ArrayList<LocalDateTime>();
    for (var day = LocalDate.of(2007, 1, 1); day.getYear() == 2007; day = day.plusDays(1)) {
      rows.add(day.atTime(12, 30, 40, 987654321));
    }
    long[] got = PortedRows.locals(rows).get(ChronoField.DAY_OF_WEEK);
    DayOfWeek expected = DayOfWeek.MONDAY;
    for (long value : got) {
      assertEquals(expected.getValue(), value);
      expected = expected.plus(1);
    }
  }

  private static final int[][] DATES = {
      {2008, 7, 5}, {2007, 7, 5}, {2006, 7, 5}, {2005, 7, 5}, {2004, 1, 1}, {-1, 1, 2}};

  private static List<LocalDateTime> sampleDates() {
    return Arrays.stream(DATES)
        .map(d -> LocalDateTime.of(d[0], d[1], d[2], 12, 30)).toList();
  }

  /** What the source's date of each row's case gives. */
  private static long[] dates(List<LocalDateTime> rows, ToIntFunction<int[]> of) {
    List<LocalDateTime> cases = sampleDates();
    return rows.stream().mapToLong(row -> of.applyAsInt(DATES[cases.indexOf(row)])).toArray();
  }

  /** Bit {@code bit} of the number of each row's case, as the source's table has its fields. */
  private static long[] field(List<LocalDateTime> rows, List<LocalDateTime> cases, int bit) {
    return rows.stream().mapToLong(row -> cases.indexOf(row) >> bit & 1).toArray();
  }

  private static void ofEpochSecond(int sign) {
    LocalDateTime base = LocalDateTime.of(1970, 1, 1, 2, 0, 0, 500);
    long[] nano = new long[COUNT];
    Arrays.fill(nano, 500);
    var got = LocalDateTimeVector.ofEpochSecond(
        LongStream.range(0, COUNT).map(i -> sign * i).toArray(), nano, OFFSET_PTWO);
    var expected = vector(i -> base.plusSeconds(sign * i));
    assertArrayEquals(expected.secondArray(), got.secondArray());
    assertArrayEquals(expected.nanoArray(), got.nanoArray());
  }

  @Test
  @DisplayName("ofEpochSecond is right for 100,000 seconds from 1970 on")
  void factory_ofEpochSecond_longOffset_afterEpoch() {
    ofEpochSecond(1);
  }

  @Test
  @DisplayName("ofEpochSecond is right for 100,000 seconds back from 1970")
  void factory_ofEpochSecond_longOffset_beforeEpoch() {
    ofEpochSecond(-1);
  }

  private static void refused(long second, int nano) {
    assertThrows(DateTimeException.class,
        () -> LocalDateTime.ofEpochSecond(second, nano, OFFSET_PONE), "java.time");
    PortedRows.refused(second, nano, (seconds, nanos) ->
        () -> LocalDateTimeVector.ofEpochSecond(seconds, nanos, OFFSET_PONE));
  }

  @Test
  @DisplayName("ofEpochSecond throws for the greatest long of seconds")
  void factory_ofEpochSecond_longOffset_tooBig() {
    refused(Long.MAX_VALUE, 500);
  }

  @Test
  @DisplayName("ofEpochSecond throws for the least long of seconds")
  void factory_ofEpochSecond_longOffset_tooSmall() {
    refused(Long.MIN_VALUE, 500);
  }

  @Test
  @DisplayName("ofEpochSecond throws for a nanosecond of a whole second")
  void factory_ofEpochSecond_badNanos_toBig() {
    refused(0, 1000000000);
  }

  @Test
  @DisplayName("ofEpochSecond throws for a nanosecond of -1")
  void factory_ofEpochSecond_badNanos_toSmall() {
    refused(0, -1);
  }

  @Test
  @DisplayName("ofEpochSecond throws for a null offset")
  void factory_ofEpochSecond_longOffset_nullOffset() {
    assertThrows(NullPointerException.class, () -> LocalDateTimeVector.ofEpochSecond(
        new long[] {0}, new long[] {500}, (ZoneOffset) null));
  }

  @Test
  @DisplayName("toEpochSecond is right for 100,000 seconds from 1970 on, at ten offsets")
  void test_toEpochSecond_afterEpoch() {
    var in = vector(EPOCH::plusSeconds);
    for (int hours = -5; hours < 5; hours++) {
      int seconds = hours * 3600;
      assertArrayEquals(LongStream.range(0, COUNT).map(j -> j - seconds).toArray(),
          in.toEpochSecond(ZoneOffset.ofHours(hours)));
    }
  }

  @Test
  @DisplayName("toEpochSecond is right for 100,000 seconds back from 1970, at UTC")
  void test_toEpochSecond_beforeEpoch() {
    assertArrayEquals(LongStream.range(0, COUNT).map(i -> -i).toArray(),
        vector(EPOCH::minusSeconds).toEpochSecond(ZoneOffset.UTC));
  }
}

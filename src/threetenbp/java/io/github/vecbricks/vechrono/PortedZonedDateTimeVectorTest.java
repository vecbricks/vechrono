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
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.Year;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The cases of threetenbp's {@code TestZonedDateTime} for the methods that make a {@link
 * ZonedDateTimeVector} and for its own, under its test names. Each loop of the source is one call,
 * and {@link PortedRows} brings every other case to each lane.
 */
@DisplayName(
    "PortedZonedDateTimeVectorTest: the cases of TestZonedDateTime, through ZonedDateTimeVector")
class PortedZonedDateTimeVectorTest {

  private static final int COUNT = 100_000;
  private static final long DAY = 24L * 60L * 60L;
  private static final ZoneOffset OFFSET_0100 = ZoneOffset.ofHours(1);
  private static final ZoneOffset OFFSET_0200 = ZoneOffset.ofHours(2);
  private static final ZoneOffset OFFSET_0130 = ZoneOffset.of("+01:30");
  private static final ZoneOffset OFFSET_M0100 = ZoneOffset.ofHours(-1);
  private static final ZoneOffset OFFSET_MAX = ZoneOffset.ofHours(18);
  private static final ZoneOffset OFFSET_MIN = ZoneOffset.ofHours(-18);
  private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
  private static final LocalDateTime PARIS_GAP = LocalDateTime.of(2008, 3, 30, 2, 30);
  private static final LocalDateTime PARIS_OVERLAP = LocalDateTime.of(2008, 10, 26, 2, 30);

  // LocalDateTimeVector.atZone, for ZonedDateTime.of

  /** Local times that are in neither a gap nor an overlap, so each is the one of its result. */
  private static void ofLocal(ZoneId zone, List<ZonedDateTime> expected) {
    for (ZonedDateTime one : expected) {
      assertEquals(one, one.toLocalDateTime().atZone(zone), "java.time");
    }
    PortedRows.aroundLocals(zone, expected.stream().map(ZonedDateTime::toLocalDateTime).toList(),
        rows -> ZonedDateTimeVectorTest.check(rows.size(), null, zone,
            i -> rows.get(i).atZone(zone), PortedRows.locals(rows).atZone(zone)));
  }

  @Test
  @DisplayName("a local time in June gets the summer offset of Paris")
  void factory_of_LocalDateTime() {
    LocalDateTime base = LocalDateTime.of(2008, 6, 30, 11, 30, 10, 500);
    ofLocal(PARIS, List.of(ZonedDateTime.ofStrict(base, OFFSET_0200, PARIS)));
  }

  @Test
  @DisplayName("a local time with a null zone throws")
  void factory_of_LocalDateTime_nullZone() {
    var in = PortedRows.locals(List.of(LocalDateTime.of(2008, 6, 30, 11, 30, 10, 500)));
    assertThrows(NullPointerException.class, () -> in.atZone(null));
  }

  // InstantVector.atZone, for ZonedDateTime.ofInstant

  private static void ofInstant(ZoneId zone, List<Instant> in, List<ZonedDateTime> expected) {
    for (int i = 0; i < in.size(); i++) {
      assertEquals(expected.get(i), in.get(i).atZone(zone), "java.time");
    }
    ZonedDateTimeVectorTest.check(
        in.size(), null, zone, expected::get, PortedRows.instants(in).atZone(zone));
  }

  /** One instant, with the local time and the offset that the source expects of it. */
  private static void ofInstant(
      ZoneId zone, Instant instant, LocalDateTime local, ZoneOffset offset) {
    assertEquals(ZonedDateTime.ofStrict(local, offset, zone), instant.atZone(zone), "java.time");
    PortedRows.aroundInstants(zone, List.of(instant),
        rows -> ofInstant(zone, rows, rows.stream().map(row -> row.atZone(zone)).toList()));
  }

  @Test
  @DisplayName("an instant in June gets the summer offset of Paris")
  void factory_ofInstant_Instant_ZR() {
    LocalDateTime local = LocalDateTime.of(2008, 6, 30, 11, 30, 10, 35);
    ofInstant(PARIS, local.toInstant(OFFSET_0200), local, OFFSET_0200);
  }

  @Test
  @DisplayName("an instant gets a fixed offset")
  void factory_ofInstant_Instant_ZO() {
    LocalDateTime local = LocalDateTime.of(2008, 6, 30, 11, 30, 10, 45);
    ofInstant(OFFSET_0200, local.toInstant(OFFSET_0200), local, OFFSET_0200);
  }

  /** The local time is one hour later, with the offset of summer. */
  @Test
  @DisplayName("an instant after a gap of Paris starts is an hour later in local time")
  void factory_ofInstant_Instant_inGap() {
    ofInstant(PARIS, PARIS_GAP.toInstant(OFFSET_0100), LocalDateTime.of(2008, 3, 30, 3, 30),
        OFFSET_0200);
  }

  @Test
  @DisplayName("an instant early in an overlap of Paris has the earlier offset")
  void factory_ofInstant_Instant_inOverlap_earlier() {
    ofInstant(PARIS, PARIS_OVERLAP.toInstant(OFFSET_0200), PARIS_OVERLAP, OFFSET_0200);
  }

  @Test
  @DisplayName("an instant late in an overlap of Paris has the later offset")
  void factory_ofInstant_Instant_inOverlap_later() {
    ofInstant(PARIS, PARIS_OVERLAP.toInstant(OFFSET_0100), PARIS_OVERLAP, OFFSET_0100);
  }

  /** Paris is not at the offset the instant is made with, so the local time is another one. */
  @Test
  @DisplayName("an instant made with an offset that Paris lacks gets the one of Paris")
  void factory_ofInstant_Instant_invalidOffset() {
    ofInstant(PARIS, LocalDateTime.of(2008, 6, 30, 11, 30, 10, 500).toInstant(OFFSET_0130),
        LocalDateTime.of(2008, 6, 30, 12, 0, 10, 500), OFFSET_0200);
  }

  @Test
  @DisplayName("atZone is right for every second of a day")
  void factory_ofInstant_allSecsInDay() {
    List<Instant> in = new ArrayList<>();
    List<ZonedDateTime> expected = new ArrayList<>();
    for (int i = 0; i < 24 * 60 * 60; i++) {
      in.add(Instant.ofEpochSecond(i));
      LocalDateTime local = LocalDateTime.of(1970, 1, 1 + (i >= 23 * 60 * 60 ? 1 : 0),
          (i / (60 * 60) + 1) % 24, i / 60 % 60, i % 60);
      expected.add(ZonedDateTime.ofStrict(local, OFFSET_0100, OFFSET_0100));
    }
    ofInstant(OFFSET_0100, in, expected);
  }

  @Test
  @DisplayName("atZone is right for every day of a 400-year cycle")
  void factory_ofInstant_allDaysInCycle() {
    List<Instant> in = new ArrayList<>();
    List<ZonedDateTime> expected = new ArrayList<>();
    // The source counts by adding a day, a way of its own to the same dates.
    ZonedDateTime day = LocalDateTime.of(1970, 1, 1, 0, 0).atZone(ZoneOffset.UTC);
    for (long i = 0; i < 146_097; i++) {
      in.add(Instant.ofEpochSecond(i * DAY));
      expected.add(day);
      day = day.plusDays(1);
    }
    ofInstant(ZoneOffset.UTC, in, expected);
  }

  /** The days from 1970 to a year, as the source counts them. */
  private static long days(long year) {
    long days0000To1970 = (146097 * 5) - (30 * 365 + 7);
    return (year * 365L + (year / 4 - year / 100 + year / 400)) - days0000To1970;
  }

  /** The first midnight that a {@code LocalDateTime} holds, whose instant depends on the offset. */
  private static void min(ZoneOffset offset) {
    ofInstant(offset,
        Instant.ofEpochSecond(days(Year.MIN_VALUE) * DAY - offset.getTotalSeconds()),
        LocalDateTime.of(Year.MIN_VALUE, 1, 1, 0, 0), offset);
  }

  /** The last whole second that a {@code LocalDateTime} holds. */
  private static void max(ZoneOffset offset) {
    long days = days(Year.MAX_VALUE) + 365;
    ofInstant(offset,
        Instant.ofEpochSecond((days + 1) * DAY - 1 - offset.getTotalSeconds()),
        LocalDateTime.of(Year.MAX_VALUE, 12, 31, 23, 59, 59), offset);
  }

  @Test
  @DisplayName("atZone reaches the first midnight at -18:00")
  void factory_ofInstant_minWithMinOffset() {
    min(OFFSET_MIN);
  }

  @Test
  @DisplayName("atZone reaches the first midnight at +18:00")
  void factory_ofInstant_minWithMaxOffset() {
    min(OFFSET_MAX);
  }

  @Test
  @DisplayName("atZone reaches the last second at -18:00")
  void factory_ofInstant_maxWithMinOffset() {
    max(OFFSET_MIN);
  }

  @Test
  @DisplayName("atZone reaches the last second at +18:00")
  void factory_ofInstant_maxWithMaxOffset() {
    max(OFFSET_MAX);
  }

  /** {@code InstantVector.ofEpochSecond} refuses the row, as {@code Instant} does in the source. */
  private static void maxInstant(ZoneOffset offset) {
    assertThrows(DateTimeException.class,
        () -> Instant.ofEpochSecond(Long.MAX_VALUE).atZone(offset), "java.time");
    PortedRows.refused(Long.MAX_VALUE, 0,
        (second, nano) -> () -> InstantVector.ofEpochSecond(second, nano).atZone(offset));
  }

  @Test
  @DisplayName("the greatest long of seconds is refused before atZone, at +18:00")
  void factory_ofInstant_maxInstantWithMaxOffset() {
    maxInstant(OFFSET_MAX);
  }

  @Test
  @DisplayName("the greatest long of seconds is refused before atZone, at -18:00")
  void factory_ofInstant_maxInstantWithMinOffset() {
    maxInstant(OFFSET_MIN);
  }

  /** The first day of a year that an {@code Instant} holds and a {@code ZonedDateTime} does not. */
  private static void outside(long year) {
    Instant instant = Instant.ofEpochSecond(days(year) * DAY);
    assertThrows(DateTimeException.class, () -> instant.atZone(ZoneOffset.UTC), "java.time");
    PortedRows.refused(instant.getEpochSecond(), 0, (second, nano) -> {
      var in = InstantVector.wrap(second, nano);
      return () -> in.atZone(ZoneOffset.UTC);
    });
  }

  @Test
  @DisplayName("atZone throws in the year after the last one")
  void factory_ofInstant_tooBig() {
    outside(Year.MAX_VALUE + 1L);
  }

  @Test
  @DisplayName("atZone throws in the year before the first one")
  void factory_ofInstant_tooLow() {
    outside(Year.MIN_VALUE - 1);
  }

  @Test
  @DisplayName("an instant with a null zone throws")
  void factory_ofInstant_Instant_nullZone() {
    var in = PortedRows.instants(List.of(Instant.EPOCH));
    assertThrows(NullPointerException.class, () -> in.atZone(null));
  }

  // The getters and the conversions

  private static ZonedDateTime sample(
      int year, int hour, int minute, int second, int nano, ZoneId zone) {
    LocalDateTime local = year == 2008 ? LocalDateTime.of(2008, 6, 30, hour, minute, second, nano)
        : LocalDateTime.of(year, 1, 1, hour, minute, second, nano);
    return ZonedDateTime.ofStrict(local, zone.getRules().getOffset(local), zone);
  }

  /** The source's sample times: each getter, but those that give a date, a time or text. */
  @Test
  @DisplayName("the getters give the fields of each sample time, at an offset and in Paris")
  void test_get() {
    getters(OFFSET_0100, List.of(
        sample(2008, 11, 30, 20, 500, OFFSET_0100),
        sample(2008, 11, 0, 0, 0, OFFSET_0100),
        sample(2008, 23, 59, 59, 999999999, OFFSET_0100),
        sample(-1, 0, 0, 0, 0, OFFSET_0100)));
    getters(PARIS, List.of(
        sample(2008, 11, 30, 20, 500, PARIS),
        sample(2008, 11, 0, 0, 0, PARIS)));
  }

  private static void getters(ZoneId zone, List<ZonedDateTime> expected) {
    ofLocal(zone, expected);
    PortedRows.aroundLocals(zone, expected.stream().map(ZonedDateTime::toLocalDateTime).toList(),
        rows -> {
          var zoned = PortedRows.locals(rows).atZone(zone);
          long[] year = zoned.getYear();
          long[] month = zoned.getMonthValue();
          long[] day = zoned.getDayOfMonth();
          long[] dayOfYear = zoned.getDayOfYear();
          long[] hour = zoned.getHour();
          long[] minute = zoned.getMinute();
          long[] second = zoned.getSecond();
          long[] nano = zoned.getNano();
          for (int i = 0; i < rows.size(); i++) {
            LocalDateTime local = rows.get(i).atZone(zone).toLocalDateTime();
            assertEquals(local.getYear(), year[i]);
            assertEquals(local.getMonthValue(), month[i]);
            assertEquals(local.getDayOfMonth(), day[i]);
            assertEquals(local.getDayOfYear(), dayOfYear[i]);
            assertEquals(local.getHour(), hour[i]);
            assertEquals(local.getMinute(), minute[i]);
            assertEquals(local.getSecond(), second[i]);
            assertEquals(local.getNano(), nano[i]);
          }
        });
  }

  /** A local time, and the instant that the source expects of it at UTC. */
  private record Case(LocalDateTime local, long second, int nano) {}

  private static final List<Case> TO_INSTANT = List.of(
      new Case(LocalDateTime.of(1970, 1, 1, 0, 0, 0, 0), 0L, 0),
      new Case(LocalDateTime.of(1970, 1, 1, 0, 0, 0, 1), 0L, 1),
      new Case(LocalDateTime.of(1970, 1, 1, 0, 0, 0, 999999999), 0L, 999999999),
      new Case(LocalDateTime.of(1970, 1, 1, 0, 0, 1, 0), 1L, 0),
      new Case(LocalDateTime.of(1970, 1, 1, 0, 0, 1, 1), 1L, 1),
      new Case(LocalDateTime.of(1969, 12, 31, 23, 59, 59, 999999999), -1L, 999999999),
      new Case(LocalDateTime.of(1970, 1, 2, 0, 0), 24L * 60L * 60L, 0),
      new Case(LocalDateTime.of(1969, 12, 31, 0, 0), -24L * 60L * 60L, 0));

  private static ZonedDateTimeVector zoned(List<Case> rows, ZoneOffset zone) {
    return PortedRows.locals(rows.stream().map(Case::local).toList()).atZone(zone);
  }

  private static long[] seconds(List<Case> rows, long later) {
    return rows.stream().mapToLong(row -> row.second() + later).toArray();
  }

  /** {@code later} is how far the instant is after the one at UTC, in seconds. */
  private static void toInstant(ZoneOffset zone, long later) {
    for (Case one : TO_INSTANT) {
      assertEquals(Instant.ofEpochSecond(one.second() + later, one.nano()),
          one.local().atZone(zone).toInstant(), "java.time");
    }
    PortedRows.everyRow(TO_INSTANT, rows -> {
      InstantVector got = zoned(rows, zone).toInstant();
      assertArrayEquals(seconds(rows, later), got.getEpochSecond());
      assertArrayEquals(rows.stream().mapToLong(Case::nano).toArray(), got.getNano());
    });
  }

  @Test
  @DisplayName("toInstant is right around 1970 at UTC")
  void test_toInstant_UTC() {
    toInstant(ZoneOffset.UTC, 0);
  }

  @Test
  @DisplayName("toInstant is right around 1970 at +01:00")
  void test_toInstant_P0100() {
    toInstant(OFFSET_0100, -3600);
  }

  @Test
  @DisplayName("toInstant is right around 1970 at -01:00")
  void test_toInstant_M0100() {
    toInstant(OFFSET_M0100, 3600);
  }

  /** The seconds from 1970 on, or back from it, in Paris, which was an hour ahead of UTC. */
  private static void toEpochSecond(int sign) {
    LocalDateTime first = LocalDateTime.of(1970, 1, 1, 0, 0).plusHours(1);
    long[] expected = LongStream.range(0, COUNT).map(i -> sign * i).toArray();
    List<LocalDateTime> in =
        IntStream.range(0, COUNT).mapToObj(i -> first.plusSeconds(sign * i)).toList();
    assertArrayEquals(expected,
        in.stream().mapToLong(row -> row.atZone(PARIS).toEpochSecond()).toArray(), "java.time");
    assertArrayEquals(expected, PortedRows.locals(in).atZone(PARIS).toEpochSecond());
  }

  @Test
  @DisplayName("toEpochSecond is right for 100,000 seconds from 1970 on, in Paris")
  void test_toEpochSecond_afterEpoch() {
    toEpochSecond(1);
  }

  @Test
  @DisplayName("toEpochSecond is right for 100,000 seconds back from 1970, in Paris")
  void test_toEpochSecond_beforeEpoch() {
    toEpochSecond(-1);
  }

  private static void toEpochSecond(ZoneOffset zone, long later) {
    for (Case one : TO_INSTANT) {
      assertEquals(
          one.second() + later, one.local().atZone(zone).toEpochSecond(), "java.time");
    }
    PortedRows.everyRow(TO_INSTANT,
        rows -> assertArrayEquals(seconds(rows, later), zoned(rows, zone).toEpochSecond()));
  }

  @Test
  @DisplayName("toEpochSecond is right around 1970 at UTC")
  void test_toEpochSecond_UTC() {
    toEpochSecond(ZoneOffset.UTC, 0);
  }

  @Test
  @DisplayName("toEpochSecond is right around 1970 at +01:00")
  void test_toEpochSecond_P0100() {
    toEpochSecond(OFFSET_0100, -3600);
  }

  @Test
  @DisplayName("toEpochSecond is right around 1970 at -01:00")
  void test_toEpochSecond_M0100() {
    toEpochSecond(OFFSET_M0100, 3600);
  }

  // The getters and get

  private static ZonedDateTimeVector at0100() {
    return PortedRows.locals(List.of(LocalDateTime.of(2008, 6, 30, 12, 30, 40, 987654321)))
        .atZone(OFFSET_0100);
  }

  @Test
  @DisplayName("get gives each field of a date-time at +01:00, the offset too")
  void test_get_DateTimeField() {
    ZonedDateTime one = ZonedDateTime.of(
        LocalDateTime.of(2008, 6, 30, 12, 30, 40, 987654321), OFFSET_0100);
    ChronoField[] fields = {ChronoField.YEAR, ChronoField.MONTH_OF_YEAR, ChronoField.DAY_OF_MONTH,
        ChronoField.DAY_OF_WEEK, ChronoField.DAY_OF_YEAR, ChronoField.HOUR_OF_DAY,
        ChronoField.MINUTE_OF_HOUR, ChronoField.SECOND_OF_MINUTE, ChronoField.NANO_OF_SECOND,
        ChronoField.HOUR_OF_AMPM, ChronoField.AMPM_OF_DAY, ChronoField.OFFSET_SECONDS};
    int[] expected = {2008, 6, 30, 1, 182, 12, 30, 40, 987654321, 0, 1, 3600};
    for (int i = 0; i < fields.length; i++) {
      assertEquals(expected[i], one.get(fields[i]), "java.time");
      assertArrayEquals(new long[] {expected[i]}, at0100().get(fields[i]), fields[i].toString());
    }
  }

  @Test
  @DisplayName("get throws for INSTANT_SECONDS, which is too large for an int")
  void test_get_DateTimeField_long() {
    ZonedDateTime one = ZonedDateTime.of(LocalDateTime.of(2008, 6, 30, 11, 30), OFFSET_0100);
    assertThrows(DateTimeException.class, () -> one.get(ChronoField.INSTANT_SECONDS), "java.time");
    assertThrows(DateTimeException.class, () -> at0100().get(ChronoField.INSTANT_SECONDS));
  }
}

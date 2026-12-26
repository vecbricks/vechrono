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

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.Year;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The cases of threetenbp's {@code TestZonedDateTime} on instants, offsets and sums, under its
 * test names. A {@code ZonedDateTime} is a local time and the offset kept with it.
 */
@DisplayName("PortedZonedDateTimeTest: the cases of TestZonedDateTime, through VChrono")
class PortedZonedDateTimeTest {

  private static final ZoneOffset PONE = ZoneOffset.ofHours(1);
  private static final ZoneOffset PTWO = ZoneOffset.ofHours(2);
  private static final ZoneOffset MONE = ZoneOffset.ofHours(-1);
  private static final ZoneOffset OFFSET_0130 = ZoneOffset.of("+01:30");
  private static final ZoneOffset OFFSET_MAX = ZoneOffset.ofHours(18);
  private static final ZoneOffset OFFSET_MIN = ZoneOffset.ofHours(-18);
  private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
  private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
  private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
  private static final LocalDateTime PARIS_GAP = LocalDateTime.of(2008, 3, 30, 2, 30);
  private static final LocalDateTime PARIS_OVERLAP = LocalDateTime.of(2008, 10, 26, 2, 30);
  private static final LocalDateTime LOCAL = LocalDateTime.of(2008, 6, 30, 11, 30, 59, 500);

  /** One instant in a zone, with the local time and the offset that the source expects of it. */
  private static void ofInstant(VectorWidth width, ZoneId zone, Instant instant,
      LocalDateTime expected, ZoneOffset offset) {
    var cases = new PortedCases(width, zone);
    cases.localAt(instant, expected);
    cases.offsetAt(instant, offset);
    cases.check(2, 0);
  }

  /** One local time with the offset kept, and the offset that the source expects of it. */
  private static void kept(VectorWidth width, ZoneId zone, LocalDateTime local, ZoneOffset kept,
      ZoneOffset expected) {
    var cases = new PortedCases(width, zone);
    cases.keptAt(local, kept, local.toInstant(expected));
    cases.checkKept(1);
  }

  /** One case of a method of {@code ZonedDateTimeVector}, which keeps the local time. */
  private static void offsetChanged(LocalDateTime local, ZoneOffset offset,
      UnaryOperator<ZonedDateTimeVector> method, ZoneOffset expected) {
    Instant base = ZonedDateTime.ofStrict(local, offset, PARIS).toInstant();
    var got = method.apply(InstantVector.wrap(
        new long[] {base.getEpochSecond()}, new long[] {base.getNano()}).atZone(PARIS));
    assertArrayEquals(new long[] {expected.getTotalSeconds()}, got.getOffset());
    assertArrayEquals(new long[] {local.toEpochSecond(expected)}, got.toEpochSecond());
    assertArrayEquals(new long[] {local.getNano()}, got.getNano());
  }

  @ParameterizedTest
  @DisplayName("a local time in June gets the summer offset of Paris, with none kept")
  @EnumSource(VectorWidth.class)
  void factory_of_LocalDateTime(VectorWidth width) {
    kept(width, PARIS, LocalDateTime.of(2008, 6, 30, 11, 30, 10, 500), null, PTWO);
  }

  // ofInstant

  @ParameterizedTest
  @DisplayName("an instant in June gets the summer offset of Paris")
  @EnumSource(VectorWidth.class)
  void factory_ofInstant_Instant_ZR(VectorWidth width) {
    LocalDateTime local = LocalDateTime.of(2008, 6, 30, 11, 30, 10, 35);
    ofInstant(width, PARIS, local.toInstant(PTWO), local, PTWO);
  }

  @ParameterizedTest
  @DisplayName("an instant gets a fixed offset")
  @EnumSource(VectorWidth.class)
  void factory_ofInstant_Instant_ZO(VectorWidth width) {
    LocalDateTime local = LocalDateTime.of(2008, 6, 30, 11, 30, 10, 45);
    ofInstant(width, PTWO, local.toInstant(PTWO), local, PTWO);
  }

  @ParameterizedTest
  @DisplayName("an instant after a gap of Paris starts is an hour later in local time")
  @EnumSource(VectorWidth.class)
  void factory_ofInstant_Instant_inGap(VectorWidth width) {
    ofInstant(width, PARIS, PARIS_GAP.toInstant(PONE), LocalDateTime.of(2008, 3, 30, 3, 30), PTWO);
  }

  @ParameterizedTest
  @DisplayName("an instant early in an overlap of Paris has the earlier offset")
  @EnumSource(VectorWidth.class)
  void factory_ofInstant_Instant_inOverlap_earlier(VectorWidth width) {
    ofInstant(width, PARIS, PARIS_OVERLAP.toInstant(PTWO), PARIS_OVERLAP, PTWO);
  }

  @ParameterizedTest
  @DisplayName("an instant late in an overlap of Paris has the later offset")
  @EnumSource(VectorWidth.class)
  void factory_ofInstant_Instant_inOverlap_later(VectorWidth width) {
    ofInstant(width, PARIS, PARIS_OVERLAP.toInstant(PONE), PARIS_OVERLAP, PONE);
  }

  @ParameterizedTest
  @DisplayName("an instant made with an offset that Paris lacks gets the one of Paris")
  @EnumSource(VectorWidth.class)
  void factory_ofInstant_Instant_invalidOffset(VectorWidth width) {
    ofInstant(width, PARIS, LocalDateTime.of(2008, 6, 30, 11, 30, 10, 500).toInstant(OFFSET_0130),
        LocalDateTime.of(2008, 6, 30, 12, 0, 10, 500), PTWO);
  }

  @ParameterizedTest
  @DisplayName("toLocal is right for every second of a day")
  @EnumSource(VectorWidth.class)
  void factory_ofInstant_allSecsInDay(VectorWidth width) {
    var cases = new PortedCases(width, PONE);
    for (int i = 0; i < 24 * 60 * 60; i++) {
      cases.localAt(Instant.ofEpochSecond(i), LocalDateTime.of(1970, 1,
          1 + (i >= 23 * 60 * 60 ? 1 : 0), (i / (60 * 60) + 1) % 24, i / 60 % 60, i % 60));
    }
    cases.check(86_400, 0);
  }

  @ParameterizedTest
  @DisplayName("toLocal is right for every day of a 400-year cycle")
  @EnumSource(VectorWidth.class)
  void factory_ofInstant_allDaysInCycle(VectorWidth width) {
    var cases = new PortedCases(width, ZoneOffset.UTC);
    LocalDateTime expected = LocalDateTime.of(1970, 1, 1, 0, 0);
    for (long i = 0; i < 146_097; i++) {
      cases.localAt(Instant.ofEpochSecond(i * 24 * 60 * 60), expected);
      expected = expected.plusDays(1);
    }
    // A long of nanoseconds holds the days before April 2262.
    cases.checkToLocal(146_097, 146_097, 106_750);
  }

  /** The first midnight and the last second of {@code java.time}, which only seconds hold. */
  private static void end(VectorWidth width, int year, ZoneOffset offset) {
    long days = year * 365L + (year / 4 - year / 100 + year / 400)
        - (146_097 * 5 - (30 * 365 + 7));
    boolean last = year == Year.MAX_VALUE;
    long second = last ? (days + 365 + 1) * 24 * 60 * 60 - 1 : days * 24 * 60 * 60;
    var cases = new PortedCases(width, offset);
    cases.localAt(Instant.ofEpochSecond(second - offset.getTotalSeconds()),
        last ? LocalDateTime.of(year, 12, 31, 23, 59, 59) : LocalDateTime.of(year, 1, 1, 0, 0));
    cases.checkToLocal(1, 0, 0);
  }

  @ParameterizedTest
  @DisplayName("toLocal reaches the first midnight at -18:00")
  @EnumSource(VectorWidth.class)
  void factory_ofInstant_minWithMinOffset(VectorWidth width) {
    end(width, Year.MIN_VALUE, OFFSET_MIN);
  }

  @ParameterizedTest
  @DisplayName("toLocal reaches the first midnight at +18:00")
  @EnumSource(VectorWidth.class)
  void factory_ofInstant_minWithMaxOffset(VectorWidth width) {
    end(width, Year.MIN_VALUE, OFFSET_MAX);
  }

  @ParameterizedTest
  @DisplayName("toLocal reaches the last second at -18:00")
  @EnumSource(VectorWidth.class)
  void factory_ofInstant_maxWithMinOffset(VectorWidth width) {
    end(width, Year.MAX_VALUE, OFFSET_MIN);
  }

  @ParameterizedTest
  @DisplayName("toLocal reaches the last second at +18:00")
  @EnumSource(VectorWidth.class)
  void factory_ofInstant_maxWithMaxOffset(VectorWidth width) {
    end(width, Year.MAX_VALUE, OFFSET_MAX);
  }

  // The offset that is kept

  @ParameterizedTest
  @DisplayName("a valid offset of Paris is kept")
  @EnumSource(VectorWidth.class)
  void factory_ofStrict_LDT_ZI_ZO(VectorWidth width) {
    kept(width, PARIS, LocalDateTime.of(2008, 6, 30, 11, 30, 10, 500), PTWO, PTWO);
  }

  @ParameterizedTest
  @DisplayName("withEarlierOffsetAtOverlap changes nothing away from an overlap")
  @EnumSource(VectorWidth.class)
  void test_withEarlierOffsetAtOverlap_notAtOverlap(VectorWidth width) {
    kept(width, PARIS, LOCAL, PTWO, PTWO);
    offsetChanged(LOCAL, PTWO, ZonedDateTimeVector::withEarlierOffsetAtOverlap, PTWO);
  }

  @Test
  @DisplayName("withLaterOffsetAtOverlap changes nothing away from an overlap")
  void test_withLaterOffsetAtOverlap_notAtOverlap() {
    offsetChanged(LOCAL, PTWO, ZonedDateTimeVector::withLaterOffsetAtOverlap, PTWO);
  }

  /** The offset before the change is asked for, as the method does. */
  @ParameterizedTest
  @DisplayName("withEarlierOffsetAtOverlap takes the earlier offset in an overlap")
  @EnumSource(VectorWidth.class)
  void test_withEarlierOffsetAtOverlap_atOverlap(VectorWidth width) {
    var cases = new PortedCases(width, PARIS);
    cases.instantOf(PARIS_OVERLAP, PARIS_OVERLAP.toInstant(PTWO));
    cases.check(0, 1);
    offsetChanged(PARIS_OVERLAP, PONE, ZonedDateTimeVector::withEarlierOffsetAtOverlap, PTWO);
  }

  @ParameterizedTest
  @DisplayName("withEarlierOffsetAtOverlap keeps the earlier offset in an overlap")
  @EnumSource(VectorWidth.class)
  void test_withEarlierOffsetAtOverlap_atOverlap_noChange(VectorWidth width) {
    kept(width, PARIS, PARIS_OVERLAP, PTWO, PTWO);
    offsetChanged(PARIS_OVERLAP, PTWO, ZonedDateTimeVector::withEarlierOffsetAtOverlap, PTWO);
  }

  /** Also {@code test_withLaterOffsetAtOverlap_atOverlap_noChange}, which keeps the same one. */
  @ParameterizedTest
  @DisplayName("withLaterOffsetAtOverlap takes the later offset in an overlap, or keeps it")
  @EnumSource(VectorWidth.class)
  void test_withLaterOffsetAtOverlap_atOverlap(VectorWidth width) {
    kept(width, PARIS, PARIS_OVERLAP, PONE, PONE);
    offsetChanged(PARIS_OVERLAP, PTWO, ZonedDateTimeVector::withLaterOffsetAtOverlap, PONE);
    offsetChanged(PARIS_OVERLAP, PONE, ZonedDateTimeVector::withLaterOffsetAtOverlap, PONE);
  }

  @ParameterizedTest
  @DisplayName("a change of the zone keeps -04:00, the earlier offset, in New York's overlap")
  @EnumSource(VectorWidth.class)
  void test_withZoneSameLocal_retainOffset1(VectorWidth width) {
    kept(width, NEW_YORK, LocalDateTime.of(2008, 11, 2, 1, 30, 59), ZoneOffset.ofHours(-4),
        ZoneOffset.ofHours(-4));
  }

  @ParameterizedTest
  @DisplayName("a change of the zone keeps -05:00, the later offset, in New York's overlap")
  @EnumSource(VectorWidth.class)
  void test_withZoneSameLocal_retainOffset2(VectorWidth width) {
    kept(width, NEW_YORK, LocalDateTime.of(2008, 11, 2, 1, 30, 59), ZoneOffset.ofHours(-5),
        ZoneOffset.ofHours(-5));
  }

  @ParameterizedTest
  @DisplayName("the same instant an offset further east is an hour later in local time")
  @EnumSource(VectorWidth.class)
  void test_withZoneSameInstant(VectorWidth width) {
    ofInstant(width, PTWO, LOCAL.toInstant(PONE), LOCAL.plusHours(1), PTWO);
  }

  @ParameterizedTest
  @DisplayName("the same instant at the same offset has the same local time")
  @EnumSource(VectorWidth.class)
  void test_withZoneSameInstant_noChange(VectorWidth width) {
    ofInstant(width, PONE, LOCAL.toInstant(PONE), LOCAL, PONE);
  }

  // with(TemporalAdjuster): the local time it gives, and the offset kept from the one before

  @ParameterizedTest
  @DisplayName("another date-time in summer keeps the summer offset of Paris")
  @EnumSource(VectorWidth.class)
  void test_with_WithAdjuster_LocalDateTime_sameOffset(VectorWidth width) {
    kept(width, PARIS, LocalDateTime.of(2012, 7, 15, 14, 30), PTWO, PTWO);
  }

  @ParameterizedTest
  @DisplayName("another date-time in winter replaces the summer offset of Paris")
  @EnumSource(VectorWidth.class)
  void test_with_WithAdjuster_LocalDateTime_adjustedOffset(VectorWidth width) {
    kept(width, PARIS, LocalDateTime.of(2012, 1, 15, 14, 30), PTWO, PONE);
  }

  @ParameterizedTest
  @DisplayName("another date in summer keeps the summer offset of Paris")
  @EnumSource(VectorWidth.class)
  void test_with_WithAdjuster_LocalDate(VectorWidth width) {
    kept(width, PARIS, LocalDateTime.of(2012, 7, 28, 11, 30, 59, 500), PTWO, PTWO);
  }

  @ParameterizedTest
  @DisplayName("another time in an overlap of Paris keeps the earlier offset")
  @EnumSource(VectorWidth.class)
  void test_with_WithAdjuster_LocalTime(VectorWidth width) {
    kept(width, PARIS, LocalDateTime.of(2008, 10, 26, 2, 29), PTWO, PTWO);
  }

  @ParameterizedTest
  @DisplayName("the last day of another month keeps the summer offset of Paris")
  @EnumSource(VectorWidth.class)
  void test_with_WithAdjuster_Month_adjustedDayOfMonth(VectorWidth width) {
    kept(width, PARIS, LocalDateTime.of(2012, 6, 30, 0, 0), PTWO, PTWO);
  }

  @ParameterizedTest
  @DisplayName("an offset that Paris has at that time is kept")
  @EnumSource(VectorWidth.class)
  void test_with_WithAdjuster_Offset_same(VectorWidth width) {
    kept(width, PARIS, LocalDateTime.of(2012, 7, 31, 0, 0), PTWO, PTWO);
  }

  @ParameterizedTest
  @DisplayName("an offset that Paris lacks at that time is replaced")
  @EnumSource(VectorWidth.class)
  void test_with_WithAdjuster_Offset_ignored(VectorWidth width) {
    kept(width, PARIS, LocalDateTime.of(2012, 7, 31, 0, 0), PONE, PTWO);
  }

  @ParameterizedTest
  @DisplayName("a change of the date keeps -04:00, the earlier offset, in New York's overlap")
  @EnumSource(VectorWidth.class)
  void test_with_WithAdjuster_LocalDate_retainOffset1(VectorWidth width) {
    kept(width, NEW_YORK, LocalDateTime.of(2008, 11, 2, 1, 30), ZoneOffset.ofHours(-4),
        ZoneOffset.ofHours(-4));
  }

  @ParameterizedTest
  @DisplayName("a change of the date keeps -05:00, the later offset, in New York's overlap")
  @EnumSource(VectorWidth.class)
  void test_with_WithAdjuster_LocalDate_retainOffset2(VectorWidth width) {
    kept(width, NEW_YORK, LocalDateTime.of(2008, 11, 2, 1, 30), ZoneOffset.ofHours(-5),
        ZoneOffset.ofHours(-5));
  }

  // toInstant and toEpochSecond

  /** The instants of the source's strings, each with an offset that is valid there. */
  @ParameterizedTest
  @DisplayName("overlaps of New York and Berlin give the instants of the offsets kept")
  @EnumSource(VectorWidth.class)
  void test_parseWithZoneAndOffsetToInstant(VectorWidth width) {
    toInstants(width, NEW_YORK,
        "2016-11-06T01:00-04:00", "2016-11-06T05:00:00Z",
        "2016-11-06T01:30-04:00", "2016-11-06T05:30:00Z",
        "2016-11-06T01:00-05:00", "2016-11-06T06:00:00Z",
        "2016-11-06T01:30-05:00", "2016-11-06T06:30:00Z",
        "2016-11-06T02:00-05:00", "2016-11-06T07:00:00Z");
    toInstants(width, BERLIN,
        "2016-10-30T02:00+02:00", "2016-10-30T00:00:00Z",
        "2016-10-30T02:30+02:00", "2016-10-30T00:30:00Z",
        "2016-10-30T02:00+01:00", "2016-10-30T01:00:00Z",
        "2016-10-30T02:30+01:00", "2016-10-30T01:30:00Z",
        "2016-10-30T03:00+01:00", "2016-10-30T02:00:00Z");
  }

  private static void toInstants(VectorWidth width, ZoneId zone, String... rows) {
    var cases = new PortedCases(width, zone);
    for (int i = 0; i < rows.length; i += 2) {
      cases.keptAt(LocalDateTime.parse(rows[i].substring(0, 16)),
          ZoneOffset.of(rows[i].substring(16)), Instant.parse(rows[i + 1]));
    }
    cases.checkKept(rows.length / 2);
  }

  /** Also {@code test_toEpochSecond_UTC}, whose data are the same. */
  @ParameterizedTest
  @DisplayName("toInstant is right around 1970 at UTC")
  @EnumSource(VectorWidth.class)
  void test_toInstant_UTC(VectorWidth width) {
    toInstant(width, ZoneOffset.UTC);
  }

  /** Also {@code test_toEpochSecond_P0100}. */
  @ParameterizedTest
  @DisplayName("toInstant is right around 1970 at +01:00")
  @EnumSource(VectorWidth.class)
  void test_toInstant_P0100(VectorWidth width) {
    toInstant(width, PONE);
  }

  /** Also {@code test_toEpochSecond_M0100}. */
  @ParameterizedTest
  @DisplayName("toInstant is right around 1970 at -01:00")
  @EnumSource(VectorWidth.class)
  void test_toInstant_M0100(VectorWidth width) {
    toInstant(width, MONE);
  }

  private static void toInstant(VectorWidth width, ZoneOffset offset) {
    var cases = new PortedCases(width, offset);
    long east = offset.getTotalSeconds();
    cases.instantOf(LocalDateTime.of(1970, 1, 1, 0, 0, 0, 0), Instant.ofEpochSecond(-east, 0));
    cases.instantOf(LocalDateTime.of(1970, 1, 1, 0, 0, 0, 1), Instant.ofEpochSecond(-east, 1));
    cases.instantOf(LocalDateTime.of(1970, 1, 1, 0, 0, 0, 999_999_999),
        Instant.ofEpochSecond(-east, 999_999_999));
    cases.instantOf(LocalDateTime.of(1970, 1, 1, 0, 0, 1, 0), Instant.ofEpochSecond(1 - east, 0));
    cases.instantOf(LocalDateTime.of(1970, 1, 1, 0, 0, 1, 1), Instant.ofEpochSecond(1 - east, 1));
    cases.instantOf(LocalDateTime.of(1969, 12, 31, 23, 59, 59, 999_999_999),
        Instant.ofEpochSecond(-1 - east, 999_999_999));
    cases.instantOf(LocalDateTime.of(1970, 1, 2, 0, 0), Instant.ofEpochSecond(86_400 - east));
    cases.instantOf(LocalDateTime.of(1969, 12, 31, 0, 0), Instant.ofEpochSecond(-86_400 - east));
    cases.check(0, 8);
  }

  @ParameterizedTest
  @DisplayName("toInstant is right for 100,000 seconds from 1970 on, in Paris")
  @EnumSource(VectorWidth.class)
  void test_toEpochSecond_afterEpoch(VectorWidth width) {
    toEpochSecond(width, 1);
  }

  @ParameterizedTest
  @DisplayName("toInstant is right for 100,000 seconds back from 1970, in Paris")
  @EnumSource(VectorWidth.class)
  void test_toEpochSecond_beforeEpoch(VectorWidth width) {
    toEpochSecond(width, -1);
  }

  private static void toEpochSecond(VectorWidth width, int sign) {
    var cases = new PortedCases(width, PARIS);
    LocalDateTime local = LocalDateTime.of(1970, 1, 1, 1, 0);
    for (int i = 0; i < 100_000; i++) {
      cases.instantOf(local, Instant.ofEpochSecond(sign * i));
      local = local.plusSeconds(sign);
    }
    cases.check(0, 100_000);
  }

  // plusSeconds, plusNanos and plus(Duration): to the instant, a sum, and back to the local time

  /** One sum on a {@code ZonedDateTime}, a step at a time. */
  private static void plus(VectorWidth width, ZoneId zone, LocalDateTime local, ZoneOffset offset,
      Duration delta, LocalDateTime expected, ZoneOffset after) {
    Instant start = local.toInstant(offset);
    Instant sum = expected.toInstant(after);
    kept(width, zone, local, offset, offset);
    var sums = new PortedSums(width);
    sums.add(Pair.of(start), new Pair(delta.getSeconds(), delta.getNano()), Pair.of(sum),
        ZonedDateTime.ofStrict(local, offset, zone).plus(delta).toInstant());
    sums.check(1, 1, 1);
    ofInstant(width, zone, sum, expected, after);
  }

  @ParameterizedTest
  @DisplayName("a Duration of hours, minutes and seconds adds to a zoned time")
  @EnumSource(VectorWidth.class)
  void test_plus_adjuster_Duration(VectorWidth width) {
    plus(width, PONE, LocalDateTime.of(2008, 6, 1, 12, 30, 59, 500), PONE,
        Duration.ofSeconds(4 * 60 * 60 + 5 * 60 + 6),
        LocalDateTime.of(2008, 6, 1, 16, 36, 5, 500), PONE);
  }

  @ParameterizedTest
  @DisplayName("a zero Duration changes nothing")
  @EnumSource(VectorWidth.class)
  void test_plus_adjuster_Duration_zero(VectorWidth width) {
    plus(width, PONE, LOCAL, PONE, Duration.ZERO, LOCAL, PONE);
  }

  /** Each row: the local time and its offset, the hours to add, and what the source expects. */
  private static final Object[][] PLUS_TIME = {
      {LocalDateTime.of(2008, 6, 30, 23, 30, 59), PONE, 0,
          LocalDateTime.of(2008, 6, 30, 23, 30, 59), PONE, PONE},
      {LocalDateTime.of(2008, 6, 30, 23, 30, 59), PONE, 1,
          LocalDateTime.of(2008, 7, 1, 0, 30, 59), PONE, PONE},
      {LocalDateTime.of(2008, 6, 30, 23, 30, 59), PONE, -1,
          LocalDateTime.of(2008, 6, 30, 22, 30, 59), PONE, PONE},
      // gap
      {LocalDateTime.of(2008, 3, 30, 1, 30), PONE, 1,
          LocalDateTime.of(2008, 3, 30, 3, 30), PTWO, PARIS},
      {LocalDateTime.of(2008, 3, 30, 3, 30), PTWO, -1,
          LocalDateTime.of(2008, 3, 30, 1, 30), PONE, PARIS},
      // overlap
      {LocalDateTime.of(2008, 10, 26, 1, 30), PTWO, 1,
          LocalDateTime.of(2008, 10, 26, 2, 30), PTWO, PARIS},
      {LocalDateTime.of(2008, 10, 26, 1, 30), PTWO, 2,
          LocalDateTime.of(2008, 10, 26, 2, 30), PONE, PARIS},
      {LocalDateTime.of(2008, 10, 26, 1, 30), PTWO, 3,
          LocalDateTime.of(2008, 10, 26, 3, 30), PONE, PARIS},
      {LocalDateTime.of(2008, 10, 26, 2, 30), PTWO, 1,
          LocalDateTime.of(2008, 10, 26, 2, 30), PONE, PARIS},
      {LocalDateTime.of(2008, 10, 26, 2, 30), PTWO, 2,
          LocalDateTime.of(2008, 10, 26, 3, 30), PONE, PARIS},
  };

  /** Also the same rows added as hours, minutes, nanoseconds or a unit: one delta here. */
  @ParameterizedTest
  @DisplayName(
      "hours added across a gap and an overlap of Paris give the right local time and offset")
  @EnumSource(VectorWidth.class)
  void test_plusSeconds(VectorWidth width) {
    for (Object[] r : PLUS_TIME) {
      plus(width, (ZoneId) r[5], (LocalDateTime) r[0], (ZoneOffset) r[1],
          Duration.ofHours((int) r[2]), (LocalDateTime) r[3], (ZoneOffset) r[4]);
    }
  }
}

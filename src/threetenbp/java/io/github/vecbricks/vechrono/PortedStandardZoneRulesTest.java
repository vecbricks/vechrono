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

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The cases of threetenbp's {@code TestStandardZoneRules}, under its test names. Each run of
 * dates is a row here, with an offset for each date.
 */
@DisplayName("PortedStandardZoneRulesTest: the cases of TestStandardZoneRules, through VChrono")
class PortedStandardZoneRulesTest {

  private static final ZoneId LONDON = ZoneId.of("Europe/London");
  private static final ZoneId DUBLIN = ZoneId.of("Europe/Dublin");
  private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
  private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
  private static final ZoneOffset UTC = ZoneOffset.UTC;
  private static final ZoneOffset PONE = ZoneOffset.ofHours(1);
  private static final ZoneOffset PTWO = ZoneOffset.ofHours(2);
  private static final ZoneOffset MFOUR = ZoneOffset.ofHours(-4);
  private static final ZoneOffset MFIVE = ZoneOffset.ofHours(-5);
  private static final int LAST_NANO = 999_999_999;

  private static LocalDateTime at(int month, int day, int hour, int minute) {
    return LocalDateTime.of(2008, month, day, hour, minute);
  }

  /** The nanosecond before an hour of 2008. */
  private static LocalDateTime before(int month, int day, int hour) {
    return LocalDateTime.of(2008, month, day, hour - 1, 59, 59, LAST_NANO);
  }

  /** The offsets, in hours, at midnight of a day of each month of 2008. */
  private static void months(
      PortedCases cases, boolean local, int day, ZoneOffset asOf, int... hours) {
    for (int m = 1; m <= 12; m++) {
      add(cases, local, at(m, day, 0, 0), asOf, ZoneOffset.ofHours(hours[m - 1]));
    }
  }

  /** The offsets, in hours, at midnight of consecutive days of 2008. */
  private static void days(PortedCases cases, boolean local, int month, int firstDay,
      ZoneOffset asOf, int... hours) {
    for (int d = 0; d < hours.length; d++) {
      add(cases, local, at(month, firstDay + d, 0, 0), asOf, ZoneOffset.ofHours(hours[d]));
    }
  }

  private static void add(PortedCases cases, boolean local, LocalDateTime dateTime,
      ZoneOffset asOf, ZoneOffset expected) {
    if (local) {
      cases.oneOffset(dateTime, expected);
    } else {
      cases.offsetAt(dateTime.toInstant(asOf), expected);
    }
  }

  private static void preTimeZones(VectorWidth width, ZoneId zone, ZoneOffset expected) {
    var cases = new PortedCases(width, zone);
    LocalDateTime old = LocalDateTime.of(1800, 1, 1, 0, 0);
    cases.offsetAt(old.toInstant(UTC), expected);
    cases.oneOffset(old, expected);
    cases.check(1, 1);
  }

  // Europe/London

  @ParameterizedTest
  @DisplayName("London is at -00:01:15 in 1800, before it had a time zone")
  @EnumSource(VectorWidth.class)
  void test_London_preTimeZones(VectorWidth width) {
    preTimeZones(width, LONDON, ZoneOffset.ofHoursMinutesSeconds(0, -1, -15));
  }

  @ParameterizedTest
  @DisplayName("London has the right offset at instants of each month of 2008")
  @EnumSource(VectorWidth.class)
  void test_London_getOffset(VectorWidth width) {
    getOffset(width, LONDON);
  }

  @ParameterizedTest
  @DisplayName("London goes to summer time at the right instant of March 2008")
  @EnumSource(VectorWidth.class)
  void test_London_getOffset_toDST(VectorWidth width) {
    getOffsetToDst(width, LONDON);
  }

  @ParameterizedTest
  @DisplayName("London goes to winter time at the right instant of October 2008")
  @EnumSource(VectorWidth.class)
  void test_London_getOffset_fromDST(VectorWidth width) {
    getOffsetFromDst(width, LONDON);
  }

  @ParameterizedTest
  @DisplayName("London has one offset, the right one, at midnights of each month of 2008")
  @EnumSource(VectorWidth.class)
  void test_London_getOffsetInfo(VectorWidth width) {
    getOffsetInfo(width, LONDON);
  }

  @ParameterizedTest
  @DisplayName("London has one offset on both sides of the gap of March 2008")
  @EnumSource(VectorWidth.class)
  void test_London_getOffsetInfo_toDST(VectorWidth width) {
    getOffsetInfoToDst(width, LONDON);
  }

  @ParameterizedTest
  @DisplayName("London has one offset on both sides of the overlap of October 2008")
  @EnumSource(VectorWidth.class)
  void test_London_getOffsetInfo_fromDST(VectorWidth width) {
    getOffsetInfoFromDst(width, LONDON);
  }

  @ParameterizedTest
  @DisplayName("each rule resolves the start of the gap of London in March 2008")
  @EnumSource(VectorWidth.class)
  void test_London_getOffsetInfo_gap(VectorWidth width) {
    getOffsetInfoGap(width, LONDON);
  }

  @ParameterizedTest
  @DisplayName("each rule resolves the start of the overlap of London in October 2008")
  @EnumSource(VectorWidth.class)
  void test_London_getOffsetInfo_overlap(VectorWidth width) {
    getOffsetInfoOverlap(width, LONDON);
  }

  // Europe/Dublin, whose tests hold the same cases as London's.

  @ParameterizedTest
  @DisplayName("Dublin has the right offset at instants of each month of 2008")
  @EnumSource(VectorWidth.class)
  void test_Dublin_getOffset(VectorWidth width) {
    getOffset(width, DUBLIN);
  }

  @ParameterizedTest
  @DisplayName("Dublin goes to summer time at the right instant of March 2008")
  @EnumSource(VectorWidth.class)
  void test_Dublin_getOffset_toDST(VectorWidth width) {
    getOffsetToDst(width, DUBLIN);
  }

  @ParameterizedTest
  @DisplayName("Dublin goes to winter time at the right instant of October 2008")
  @EnumSource(VectorWidth.class)
  void test_Dublin_getOffset_fromDST(VectorWidth width) {
    getOffsetFromDst(width, DUBLIN);
  }

  @ParameterizedTest
  @DisplayName("Dublin has one offset, the right one, at midnights of each month of 2008")
  @EnumSource(VectorWidth.class)
  void test_Dublin_getOffsetInfo(VectorWidth width) {
    getOffsetInfo(width, DUBLIN);
  }

  @ParameterizedTest
  @DisplayName("Dublin has one offset on both sides of the gap of March 2008")
  @EnumSource(VectorWidth.class)
  void test_Dublin_getOffsetInfo_toDST(VectorWidth width) {
    getOffsetInfoToDst(width, DUBLIN);
  }

  @ParameterizedTest
  @DisplayName("Dublin has one offset on both sides of the overlap of October 2008")
  @EnumSource(VectorWidth.class)
  void test_Dublin_getOffsetInfo_fromDST(VectorWidth width) {
    getOffsetInfoFromDst(width, DUBLIN);
  }

  @ParameterizedTest
  @DisplayName("each rule resolves the start of the gap of Dublin in March 2008")
  @EnumSource(VectorWidth.class)
  void test_Dublin_getOffsetInfo_gap(VectorWidth width) {
    getOffsetInfoGap(width, DUBLIN);
  }

  @ParameterizedTest
  @DisplayName("each rule resolves the start of the overlap of Dublin in October 2008")
  @EnumSource(VectorWidth.class)
  void test_Dublin_getOffsetInfo_overlap(VectorWidth width) {
    getOffsetInfoOverlap(width, DUBLIN);
  }

  /** The offsets that this test checks from 1969 on; the standard offsets have no form here. */
  @ParameterizedTest
  @DisplayName("Dublin has the right wall offset each January and July from 1969 to 2009")
  @EnumSource(VectorWidth.class)
  void test_Dublin_getStandardOffset(VectorWidth width) {
    var cases = new PortedCases(width, DUBLIN);
    for (int year = 1969; year < 1972; year++) {
      cases.offsetAt(LocalDateTime.of(year, 1, 1, 0, 0).toInstant(UTC), PONE);
      cases.offsetAt(LocalDateTime.of(year, 7, 1, 0, 0).toInstant(UTC), PONE);
    }
    cases.check(6, 0);
    for (int year = 1972; year < 2010; year++) {
      cases = new PortedCases(width, DUBLIN);
      cases.offsetAt(LocalDateTime.of(year, 1, 1, 0, 0).toInstant(UTC), UTC);
      cases.offsetAt(LocalDateTime.of(year, 7, 1, 0, 0).toInstant(UTC), PONE);
      cases.check(2, 0);
    }
  }

  private static void getOffset(VectorWidth width, ZoneId zone) {
    var cases = new PortedCases(width, zone);
    months(cases, false, 1, UTC, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0, 0);
    cases.check(12, 0);
  }

  private static void getOffsetToDst(VectorWidth width, ZoneId zone) {
    var cases = new PortedCases(width, zone);
    days(cases, false, 3, 24, UTC, 0, 0, 0, 0, 0, 0, 0, 1);
    // The change is at 01:00Z.
    cases.offsetAt(before(3, 30, 1).toInstant(UTC), UTC);
    cases.offsetAt(at(3, 30, 1, 0).toInstant(UTC), PONE);
    cases.check(10, 0);
  }

  private static void getOffsetFromDst(VectorWidth width, ZoneId zone) {
    var cases = new PortedCases(width, zone);
    days(cases, false, 10, 24, UTC, 1, 1, 1, 0, 0, 0, 0, 0);
    // The change is at 01:00Z.
    cases.offsetAt(before(10, 26, 1).toInstant(UTC), PONE);
    cases.offsetAt(at(10, 26, 1, 0).toInstant(UTC), UTC);
    cases.check(10, 0);
  }

  private static void getOffsetInfo(VectorWidth width, ZoneId zone) {
    var cases = new PortedCases(width, zone);
    months(cases, true, 1, UTC, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0, 0);
    cases.check(0, 12);
  }

  private static void getOffsetInfoToDst(VectorWidth width, ZoneId zone) {
    var cases = new PortedCases(width, zone);
    days(cases, true, 3, 24, UTC, 0, 0, 0, 0, 0, 0, 0, 1);
    cases.oneOffset(before(3, 30, 1), UTC);
    cases.oneOffset(at(3, 30, 2, 0), PONE);
    cases.check(0, 10);
  }

  private static void getOffsetInfoFromDst(VectorWidth width, ZoneId zone) {
    var cases = new PortedCases(width, zone);
    days(cases, true, 10, 24, UTC, 1, 1, 1, 0, 0, 0, 0, 0);
    cases.oneOffset(before(10, 26, 1), PONE);
    cases.oneOffset(at(10, 26, 2, 0), UTC);
    cases.check(0, 10);
  }

  private static void getOffsetInfoGap(VectorWidth width, ZoneId zone) {
    var cases = new PortedCases(width, zone);
    cases.gap(at(3, 30, 1, 0), UTC, PONE, at(3, 30, 1, 0).toInstant(UTC), UTC, PONE, PTWO);
    cases.check(0, 1);
  }

  private static void getOffsetInfoOverlap(VectorWidth width, ZoneId zone) {
    var cases = new PortedCases(width, zone);
    cases.overlap(at(10, 26, 1, 0), PONE, UTC, ZoneOffset.ofHours(-1), PTWO);
    cases.check(0, 1);
  }

  // Europe/Paris

  @ParameterizedTest
  @DisplayName("Paris is at +00:09:21 in 1800, before it had a time zone")
  @EnumSource(VectorWidth.class)
  void test_Paris_preTimeZones(VectorWidth width) {
    preTimeZones(width, PARIS, ZoneOffset.ofHoursMinutesSeconds(0, 9, 21));
  }

  @ParameterizedTest
  @DisplayName("Paris has the right offset at instants of each month of 2008")
  @EnumSource(VectorWidth.class)
  void test_Paris_getOffset(VectorWidth width) {
    var cases = new PortedCases(width, PARIS);
    months(cases, false, 1, UTC, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 1, 1);
    cases.check(12, 0);
  }

  @ParameterizedTest
  @DisplayName("Paris goes to summer time at the right instant of March 2008")
  @EnumSource(VectorWidth.class)
  void test_Paris_getOffset_toDST(VectorWidth width) {
    var cases = new PortedCases(width, PARIS);
    days(cases, false, 3, 24, UTC, 1, 1, 1, 1, 1, 1, 1, 2);
    // The change is at 01:00Z.
    cases.offsetAt(before(3, 30, 1).toInstant(UTC), PONE);
    cases.offsetAt(at(3, 30, 1, 0).toInstant(UTC), PTWO);
    cases.check(10, 0);
  }

  @ParameterizedTest
  @DisplayName("Paris goes to winter time at the right instant of October 2008")
  @EnumSource(VectorWidth.class)
  void test_Paris_getOffset_fromDST(VectorWidth width) {
    var cases = new PortedCases(width, PARIS);
    days(cases, false, 10, 24, UTC, 2, 2, 2, 1, 1, 1, 1, 1);
    // The change is at 01:00Z.
    cases.offsetAt(before(10, 26, 1).toInstant(UTC), PTWO);
    cases.offsetAt(at(10, 26, 1, 0).toInstant(UTC), PONE);
    cases.check(10, 0);
  }

  @ParameterizedTest
  @DisplayName("Paris has one offset, the right one, at midnights of each month of 2008")
  @EnumSource(VectorWidth.class)
  void test_Paris_getOffsetInfo(VectorWidth width) {
    var cases = new PortedCases(width, PARIS);
    months(cases, true, 1, UTC, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 1, 1);
    cases.check(0, 12);
  }

  @ParameterizedTest
  @DisplayName("Paris has one offset on both sides of the gap of March 2008")
  @EnumSource(VectorWidth.class)
  void test_Paris_getOffsetInfo_toDST(VectorWidth width) {
    var cases = new PortedCases(width, PARIS);
    days(cases, true, 3, 24, UTC, 1, 1, 1, 1, 1, 1, 1, 2);
    // The change is at 02:00 of Paris.
    cases.oneOffset(before(3, 30, 2), PONE);
    cases.oneOffset(at(3, 30, 3, 0), PTWO);
    cases.check(0, 10);
  }

  @ParameterizedTest
  @DisplayName("Paris has one offset on both sides of the overlap of October 2008")
  @EnumSource(VectorWidth.class)
  void test_Paris_getOffsetInfo_fromDST(VectorWidth width) {
    var cases = new PortedCases(width, PARIS);
    days(cases, true, 10, 24, UTC, 2, 2, 2, 1, 1, 1, 1, 1);
    // The change is at 03:00 of Paris, back to 02:00.
    cases.oneOffset(before(10, 26, 2), PTWO);
    cases.oneOffset(at(10, 26, 3, 0), PONE);
    cases.check(0, 10);
  }

  @ParameterizedTest
  @DisplayName("each rule resolves the start of the gap of Paris in March 2008")
  @EnumSource(VectorWidth.class)
  void test_Paris_getOffsetInfo_gap(VectorWidth width) {
    var cases = new PortedCases(width, PARIS);
    cases.gap(at(3, 30, 2, 0), PONE, PTWO, at(3, 30, 1, 0).toInstant(UTC), UTC, PONE, PTWO);
    cases.check(0, 1);
  }

  @ParameterizedTest
  @DisplayName("each rule resolves the start of the overlap of Paris in October 2008")
  @EnumSource(VectorWidth.class)
  void test_Paris_getOffsetInfo_overlap(VectorWidth width) {
    var cases = new PortedCases(width, PARIS);
    cases.overlap(at(10, 26, 2, 0), PTWO, PONE, UTC, ZoneOffset.ofHours(3));
    cases.check(0, 1);
  }

  // America/New_York

  @ParameterizedTest
  @DisplayName("New York is at -04:56:02 in 1800, before it had a time zone")
  @EnumSource(VectorWidth.class)
  void test_NewYork_preTimeZones(VectorWidth width) {
    preTimeZones(width, NEW_YORK, ZoneOffset.of("-04:56:02"));
  }

  @ParameterizedTest
  @DisplayName("New York has the right offset at instants of each month of 2008")
  @EnumSource(VectorWidth.class)
  void test_NewYork_getOffset(VectorWidth width) {
    var cases = new PortedCases(width, NEW_YORK);
    months(cases, false, 1, MFIVE, -5, -5, -5, -4, -4, -4, -4, -4, -4, -4, -4, -5);
    months(cases, false, 28, MFIVE, -5, -5, -4, -4, -4, -4, -4, -4, -4, -4, -5, -5);
    cases.check(24, 0);
  }

  @ParameterizedTest
  @DisplayName("New York goes to summer time at the right instant of March 2008")
  @EnumSource(VectorWidth.class)
  void test_NewYork_getOffset_toDST(VectorWidth width) {
    var cases = new PortedCases(width, NEW_YORK);
    days(cases, false, 3, 8, MFIVE, -5, -5, -4, -4, -4, -4, -4);
    // The change is at 02:00 of New York.
    cases.offsetAt(before(3, 9, 2).toInstant(MFIVE), MFIVE);
    cases.offsetAt(at(3, 9, 2, 0).toInstant(MFIVE), MFOUR);
    cases.check(9, 0);
  }

  @ParameterizedTest
  @DisplayName("New York goes to winter time at the right instant of November 2008")
  @EnumSource(VectorWidth.class)
  void test_NewYork_getOffset_fromDST(VectorWidth width) {
    var cases = new PortedCases(width, NEW_YORK);
    days(cases, false, 11, 1, MFOUR, -4, -4, -5, -5, -5, -5, -5);
    // The change is at 02:00 of New York.
    cases.offsetAt(before(11, 2, 2).toInstant(MFOUR), MFOUR);
    cases.offsetAt(at(11, 2, 2, 0).toInstant(MFOUR), MFIVE);
    cases.check(9, 0);
  }

  @ParameterizedTest
  @DisplayName("New York has one offset, the right one, at midnights of each month of 2008")
  @EnumSource(VectorWidth.class)
  void test_NewYork_getOffsetInfo(VectorWidth width) {
    var cases = new PortedCases(width, NEW_YORK);
    months(cases, true, 1, UTC, -5, -5, -5, -4, -4, -4, -4, -4, -4, -4, -4, -5);
    months(cases, true, 28, UTC, -5, -5, -4, -4, -4, -4, -4, -4, -4, -4, -5, -5);
    cases.check(0, 24);
  }

  @ParameterizedTest
  @DisplayName("New York has one offset on both sides of the gap of March 2008")
  @EnumSource(VectorWidth.class)
  void test_NewYork_getOffsetInfo_toDST(VectorWidth width) {
    var cases = new PortedCases(width, NEW_YORK);
    days(cases, true, 3, 8, UTC, -5, -5, -4, -4, -4, -4, -4);
    cases.oneOffset(before(3, 9, 2), MFIVE);
    cases.oneOffset(at(3, 9, 3, 0), MFOUR);
    cases.check(0, 9);
  }

  @ParameterizedTest
  @DisplayName("New York has one offset on both sides of the overlap of November 2008")
  @EnumSource(VectorWidth.class)
  void test_NewYork_getOffsetInfo_fromDST(VectorWidth width) {
    var cases = new PortedCases(width, NEW_YORK);
    days(cases, true, 11, 1, UTC, -4, -4, -5, -5, -5, -5, -5);
    cases.oneOffset(before(11, 2, 1), MFOUR);
    cases.oneOffset(at(11, 2, 2, 0), MFIVE);
    cases.check(0, 9);
  }

  @ParameterizedTest
  @DisplayName("each rule resolves the start of the gap of New York in March 2008")
  @EnumSource(VectorWidth.class)
  void test_NewYork_getOffsetInfo_gap(VectorWidth width) {
    var cases = new PortedCases(width, NEW_YORK);
    cases.gap(
        at(3, 9, 2, 0), MFIVE, MFOUR, at(3, 9, 2, 0).toInstant(MFIVE), PTWO, MFIVE, MFOUR);
    cases.check(0, 1);
  }

  @ParameterizedTest
  @DisplayName("each rule resolves the start of the overlap of New York in November 2008")
  @EnumSource(VectorWidth.class)
  void test_NewYork_getOffsetInfo_overlap(VectorWidth width) {
    var cases = new PortedCases(width, NEW_YORK);
    cases.overlap(at(11, 2, 1, 0), MFOUR, MFIVE, ZoneOffset.ofHours(-1), PTWO);
    cases.check(0, 1);
  }
}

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

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The cases of threetenbp's {@code TestZonedDateTime} for {@link ZonedDateTimeVector#ofLocal},
 * under its test names: a local time put in a zone, with an offset to retain or with none.
 */
@DisplayName(
    "PortedOfLocalTest: the cases of TestZonedDateTime, through ZonedDateTimeVector.ofLocal")
class PortedOfLocalTest {

  private static final ZoneOffset PONE = ZoneOffset.ofHours(1);
  private static final ZoneOffset PTWO = ZoneOffset.ofHours(2);
  private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
  private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
  private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
  private static final LocalDateTime LOCAL = LocalDateTime.of(2008, 6, 30, 23, 30, 59, 0);

  private static LocalDateTimeVector vector(LocalDateTime local) {
    return LocalDateTimeVector.wrap(
        new long[] {local.toEpochSecond(ZoneOffset.UTC)}, new long[] {local.getNano()});
  }

  /** The local time stays, with the offset that the source expects. */
  private static void ofLocal(
      LocalDateTime local, ZoneId zone, ZoneOffset preferred, ZoneOffset expected) {
    assertEquals(ZonedDateTime.ofStrict(local, expected, zone),
        ZonedDateTime.ofLocal(local, zone, preferred), "java.time");
    var got = ZonedDateTimeVector.ofLocal(vector(local), zone,
        preferred == null ? null : new long[] {preferred.getTotalSeconds()});
    assertEquals(zone, got.getZone());
    assertEquals(expected.getTotalSeconds(), got.getOffset()[0]);
    assertEquals(local.toEpochSecond(expected), got.toEpochSecond()[0]);
    assertEquals(local.getNano(), got.getNano()[0]);
  }

  @Test
  @DisplayName("a local time in June gets the summer offset of Paris, with none preferred")
  void factory_of_LocalDateTime() {
    ofLocal(LocalDateTime.of(2008, 6, 30, 11, 30, 10, 500), PARIS, null, PTWO);
  }

  @Test
  @DisplayName("ofLocal throws for null local times")
  void factory_of_LocalDateTime_nullDateTime() {
    assertThrows(
        NullPointerException.class, () -> ZonedDateTimeVector.ofLocal(null, PARIS, null));
  }

  @Test
  @DisplayName("ofLocal throws for a null zone, with no offset preferred")
  void factory_of_LocalDateTime_nullZone() {
    assertThrows(
        NullPointerException.class, () -> ZonedDateTimeVector.ofLocal(vector(LOCAL), null, null));
  }

  @Test
  @DisplayName("a valid offset of Paris is kept")
  void factory_ofStrict_LDT_ZI_ZO() {
    ofLocal(LocalDateTime.of(2008, 6, 30, 11, 30, 10, 500), PARIS, PTWO, PTWO);
  }

  @Test
  @DisplayName("a fixed offset as the zone replaces another preferred offset")
  void test_withZoneSameLocal() {
    ofLocal(LOCAL, PTWO, PONE, PTWO);
  }

  @Test
  @DisplayName("a fixed offset as the zone keeps itself")
  void test_withZoneSameLocal_noChange() {
    ofLocal(LOCAL, PONE, PONE, PONE);
  }

  @Test
  @DisplayName("a change of the zone keeps -04:00, the earlier offset, in New York's overlap")
  void test_withZoneSameLocal_retainOffset1() {
    ZoneOffset four = ZoneOffset.ofHours(-4);
    ofLocal(LocalDateTime.of(2008, 11, 2, 1, 30, 59), NEW_YORK, four, four);
  }

  @Test
  @DisplayName("a change of the zone keeps -05:00, the later offset, in New York's overlap")
  void test_withZoneSameLocal_retainOffset2() {
    ZoneOffset five = ZoneOffset.ofHours(-5);
    ofLocal(LocalDateTime.of(2008, 11, 2, 1, 30, 59), NEW_YORK, five, five);
  }

  @Test
  @DisplayName("ofLocal throws for a null zone, with an offset preferred")
  void test_withZoneSameLocal_null() {
    assertThrows(NullPointerException.class,
        () -> ZonedDateTimeVector.ofLocal(vector(LOCAL), null, new long[] {3600}));
  }

  // with(TemporalAdjuster): the local time it gives, and the offset kept from the one before

  @Test
  @DisplayName("another date-time in summer keeps the summer offset of Paris")
  void test_with_WithAdjuster_LocalDateTime_sameOffset() {
    ofLocal(LocalDateTime.of(2012, 7, 15, 14, 30), PARIS, PTWO, PTWO);
  }

  @Test
  @DisplayName("another date-time in winter replaces the summer offset of Paris")
  void test_with_WithAdjuster_LocalDateTime_adjustedOffset() {
    ofLocal(LocalDateTime.of(2012, 1, 15, 14, 30), PARIS, PTWO, PONE);
  }

  @Test
  @DisplayName("another date in summer keeps the summer offset of Paris")
  void test_with_WithAdjuster_LocalDate() {
    ofLocal(LocalDateTime.of(2012, 7, 28, 11, 30, 59, 500), PARIS, PTWO, PTWO);
  }

  @Test
  @DisplayName("another time in an overlap of Paris keeps the earlier offset")
  void test_with_WithAdjuster_LocalTime() {
    ofLocal(LocalDateTime.of(2008, 10, 26, 2, 29), PARIS, PTWO, PTWO);
  }

  @Test
  @DisplayName("the last day of another month keeps the summer offset of Paris")
  void test_with_WithAdjuster_Month_adjustedDayOfMonth() {
    ofLocal(LocalDateTime.of(2012, 6, 30, 0, 0), PARIS, PTWO, PTWO);
  }

  @Test
  @DisplayName("an offset that Paris has at that time is kept")
  void test_with_WithAdjuster_Offset_same() {
    ofLocal(LocalDateTime.of(2012, 7, 31, 0, 0), PARIS, PTWO, PTWO);
  }

  @Test
  @DisplayName("an offset that Paris lacks at that time is replaced")
  void test_with_WithAdjuster_Offset_ignored() {
    ofLocal(LocalDateTime.of(2012, 7, 31, 0, 0), PARIS, PONE, PTWO);
  }

  @Test
  @DisplayName("a change of the date keeps -04:00, the earlier offset, in New York's overlap")
  void test_with_WithAdjuster_LocalDate_retainOffset1() {
    ZoneOffset four = ZoneOffset.ofHours(-4);
    ofLocal(LocalDateTime.of(2008, 11, 2, 1, 30), NEW_YORK, four, four);
  }

  @Test
  @DisplayName("a change of the date keeps -05:00, the later offset, in New York's overlap")
  void test_with_WithAdjuster_LocalDate_retainOffset2() {
    ZoneOffset five = ZoneOffset.ofHours(-5);
    ofLocal(LocalDateTime.of(2008, 11, 2, 1, 30), NEW_YORK, five, five);
  }

  /** The source parses a text with a local time, an offset and a zone; here they come parsed. */
  @Test
  @DisplayName("overlaps of New York and Berlin give the instants of the offsets preferred")
  void test_parseWithZoneAndOffsetToInstant() {
    toInstants(NEW_YORK,
        "2016-11-06T01:00-04:00", "2016-11-06T05:00:00Z",
        "2016-11-06T01:30-04:00", "2016-11-06T05:30:00Z",
        "2016-11-06T01:00-05:00", "2016-11-06T06:00:00Z",
        "2016-11-06T01:30-05:00", "2016-11-06T06:30:00Z",
        "2016-11-06T02:00-05:00", "2016-11-06T07:00:00Z");
    toInstants(BERLIN,
        "2016-10-30T02:00+02:00", "2016-10-30T00:00:00Z",
        "2016-10-30T02:30+02:00", "2016-10-30T00:30:00Z",
        "2016-10-30T02:00+01:00", "2016-10-30T01:00:00Z",
        "2016-10-30T02:30+01:00", "2016-10-30T01:30:00Z",
        "2016-10-30T03:00+01:00", "2016-10-30T02:00:00Z");
  }

  /** A local time, its offset, and the instant that the source expects of them. */
  private record Parsed(LocalDateTime local, ZoneOffset offset, Instant instant) {}

  /** Pairs of a local time with its offset and the instant, each pair in every row of a call. */
  private static void toInstants(ZoneId zone, String... pairs) {
    var cases = new ArrayList<Parsed>();
    for (int i = 0; i < pairs.length; i += 2) {
      var one = new Parsed(LocalDateTime.parse(pairs[i].substring(0, 16)),
          ZoneOffset.of(pairs[i].substring(16)), Instant.parse(pairs[i + 1]));
      assertEquals(one.instant,
          ZonedDateTime.ofLocal(one.local, zone, one.offset).toInstant(), "java.time");
      cases.add(one);
    }
    PortedRows.everyRow(cases, rows -> {
      List<LocalDateTime> locals = rows.stream().map(Parsed::local).toList();
      long[] offsets = rows.stream().mapToLong(row -> row.offset.getTotalSeconds()).toArray();
      var zoned = ZonedDateTimeVector.ofLocal(PortedRows.locals(locals), zone, offsets);
      assertArrayEquals(offsets, zoned.getOffset());
      InstantVector got = zoned.toInstant();
      assertArrayEquals(rows.stream().mapToLong(row -> row.instant.getEpochSecond()).toArray(),
          got.getEpochSecond());
      assertArrayEquals(new long[rows.size()], got.getNano());
    });
  }
}

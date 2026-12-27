/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.zone.ZoneOffsetTransition;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** {@link ZonedDateTimeVector#truncatedTo} against {@code ZonedDateTime.truncatedTo}. */
class TruncatedToZonedTest {

  static Map<String, Executable> faultCatchers() {
    var catchers = new LinkedHashMap<String, Executable>();
    catchers.put("truncatedTo.offsetForgotten", () -> PlantedFaultTest.assertCaught(
        "truncatedTo.offsetForgotten", () -> aroundChanges(ZoneId.of("America/New_York"))));
    return catchers;
  }

  /** The changes of a zone, stored ones and those of its yearly rules up to 2040. */
  private static List<ZoneOffsetTransition> changes(ZoneId zone) {
    var rules = zone.getRules();
    var changes = new ArrayList<ZoneOffsetTransition>();
    for (var at = rules.nextTransition(Instant.parse("1800-01-01T00:00:00Z"));
        at != null && at.getInstant().isBefore(Instant.parse("2040-01-01T00:00:00Z"));
        at = rules.nextTransition(at.getInstant())) {
      changes.add(at);
    }
    return changes;
  }

  /** Every unit of the instants in a zone, both words and the offset of each row. */
  private static void check(ZoneId zone, List<Instant> instants) {
    long[] second = instants.stream().mapToLong(Instant::getEpochSecond).toArray();
    long[] nano = instants.stream().mapToLong(Instant::getNano).toArray();
    var in = InstantVector.wrap(second, nano).atZone(zone);
    for (ChronoUnit unit : Truncated.UNITS) {
      ZonedDateTimeVector got = in.truncatedTo(unit);
      assertEquals(zone, got.getZone());
      for (int i = 0; i < second.length; i++) {
        ZonedDateTime want = instants.get(i).atZone(zone).truncatedTo(unit);
        int row = i;
        assertArrayEquals(
            new long[] {want.toEpochSecond(), want.getNano(), want.getOffset().getTotalSeconds()},
            new long[] {got.secondArray()[i], got.nanoArray()[i], got.offsetArray()[i]},
            () -> zone + " " + instants.get(row).atZone(zone) + " to " + unit);
      }
    }
  }

  private static List<Instant> from(Instant first, long stepSeconds, int count) {
    var instants = new ArrayList<Instant>();
    for (int i = 0; i < count; i++) {
      instants.add(first.plusSeconds(i * stepSeconds).plusNanos(i % 3 * 499_999_999L));
    }
    return instants;
  }

  /**
   * For each change, calls whose rows are on one side of it alone, so that the change that their
   * truncated times meet is in no row: the hours after it, among them the rest of a day that began
   * in a gap; and for an overlap, both passes of the repeated hour.
   */
  private static void aroundChanges(ZoneId zone) {
    for (ZoneOffsetTransition change : changes(zone)) {
      Instant at = change.getInstant();
      long width = Math.abs(change.getDuration().getSeconds());
      check(zone, from(at, 1013, 37));
      check(zone, from(at.minusSeconds(width), Math.max(1, width / 8), 17));
      check(zone, from(at.minusSeconds(1), 1, 3));
    }
  }

  /**
   * Days that begin in a gap (Sao_Paulo before 2019, Beirut, Cairo, Havana, Santiago), overlaps,
   * a change of half an hour (Lord_Howe), offsets with seconds, and a day that was skipped (Apia).
   */
  @ParameterizedTest
  @DisplayName("rows beside each change of a zone are truncated as java.time truncates them")
  @ValueSource(strings = {
      "America/Sao_Paulo", "Asia/Beirut", "Africa/Cairo", "America/Havana", "America/Santiago",
      "Australia/Lord_Howe", "America/New_York", "Europe/London", "America/St_Johns",
      "Africa/Monrovia", "Pacific/Apia", "Asia/Kolkata", "UTC", "+05:45:17"})
  void besideChanges(String id) {
    assumeTrue(id.startsWith("+") || id.equals("UTC") || ZoneId.getAvailableZoneIds().contains(id),
        () -> "this JVM has no zone " + id);
    ZoneId zone = ZoneId.of(id);
    aroundChanges(zone);
    check(zone, from(Instant.parse("1969-12-31T12:00:00Z"), 4999, 99));
  }

  /** All changes in one call: too many for steps, so a row at a time. */
  @ParameterizedTest
  @DisplayName("one call over every change of a zone is truncated as java.time truncates it")
  @ValueSource(strings = {"America/Sao_Paulo", "Australia/Lord_Howe", "Africa/Cairo"})
  void everyChangeInOneCall(String id) {
    ZoneId zone = ZoneId.of(id);
    var instants = new ArrayList<Instant>();
    for (ZoneOffsetTransition change : changes(zone)) {
      instants.addAll(from(change.getInstant().minusSeconds(3600), 1800, 9));
    }
    check(zone, instants);
  }

  /** What java.time gives or throws for a row at an end of the local times. */
  @Test
  @DisplayName("a row at an end of LocalDateTime is truncated, or refused, as java.time does")
  void ends() {
    for (ZoneId zone : new ZoneId[] {ZoneOffset.UTC, ZoneOffset.MAX, ZoneOffset.MIN,
        ZoneId.of("America/New_York"), ZoneId.of("Australia/Lord_Howe")}) {
      for (LocalDateTime end : new LocalDateTime[] {LocalDateTime.MIN, LocalDateTime.MAX,
          LocalDateTime.MIN.plusDays(1), LocalDateTime.MAX.minusDays(1)}) {
        ZonedDateTime row;
        try {
          row = end.atZone(zone);
        } catch (DateTimeException e) {
          continue; // No such row: atZone refuses it.
        }
        var in = InstantVector.wrap(new long[] {row.toEpochSecond()}, new long[] {row.getNano()})
            .atZone(zone);
        for (ChronoUnit unit : Truncated.UNITS) {
          ZonedDateTime want;
          try {
            want = row.truncatedTo(unit);
          } catch (DateTimeException e) {
            assertThrows(e.getClass(), () -> in.truncatedTo(unit));
            continue;
          }
          ZonedDateTimeVector got = in.truncatedTo(unit);
          assertArrayEquals(
              new long[] {want.toEpochSecond(), want.getNano(), want.getOffset().getTotalSeconds()},
              new long[] {got.secondArray()[0], got.nanoArray()[0], got.offsetArray()[0]},
              zone + " " + row + " to " + unit);
        }
      }
    }
  }

  @Test
  @DisplayName("truncatedTo returns the result it was given, which may be the receiver")
  void intoAResult() {
    ZoneId zone = ZoneId.of("America/New_York");
    var instants = from(Instant.parse("2026-11-01T04:00:00Z"), 317, 299);
    long[] second = instants.stream().mapToLong(Instant::getEpochSecond).toArray();
    long[] nano = instants.stream().mapToLong(Instant::getNano).toArray();
    long[] valid = new long[Rows.words(second.length)];
    Arrays.fill(valid, 0x5555_5555_5555_5555L);
    for (ChronoUnit unit : Truncated.UNITS) {
      var in = InstantVector.wrap(second, nano, valid).atZone(zone);
      ZonedDateTimeVector want = in.truncatedTo(unit);
      var given = new ZonedDateTimeVector(second.length);
      assertSame(given, in.truncatedTo(unit, given));
      assertSame(in, in.truncatedTo(unit, in));
      for (ZonedDateTimeVector got : new ZonedDateTimeVector[] {given, in}) {
        assertEquals(zone, got.getZone());
        assertArrayEquals(want.validArray(), got.validArray());
        for (int i = 0; i < second.length; i += 2) {
          assertEquals(want.secondArray()[i], got.secondArray()[i]);
          assertEquals(want.nanoArray()[i], got.nanoArray()[i]);
          assertEquals(want.offsetArray()[i], got.offsetArray()[i]);
        }
      }
    }
  }

  @Test
  @DisplayName("truncatedTo refuses another length, a unit java.time refuses, and no zone")
  void refusals() {
    ZoneId zone = ZoneId.of("Europe/London");
    var in = InstantVector.wrap(new long[9], new long[9]).atZone(zone);
    assertThrows(IllegalArgumentException.class,
        () -> in.truncatedTo(ChronoUnit.HOURS, new ZonedDateTimeVector(8)));
    for (ChronoUnit unit : ChronoUnit.values()) {
      TruncatedToVectorTest.refusedAs(
          () -> Instant.EPOCH.atZone(zone).truncatedTo(unit), () -> in.truncatedTo(unit));
      InstantVector.wrap(new long[9], new long[9], new long[1]).atZone(zone).truncatedTo(unit);
    }
    assertEquals("unit",
        assertThrows(NullPointerException.class, () -> in.truncatedTo(null)).getMessage());
    assertThrows(IllegalStateException.class,
        () -> new ZonedDateTimeVector(9).truncatedTo(ChronoUnit.HOURS));
  }
}

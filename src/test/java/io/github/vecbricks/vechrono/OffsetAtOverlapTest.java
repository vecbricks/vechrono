/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static io.github.vecbricks.vechrono.InstantVectorTest.LENGTHS;
import static io.github.vecbricks.vechrono.InstantVectorTest.bitmaps;
import static io.github.vecbricks.vechrono.InstantVectorTest.over;
import static io.github.vecbricks.vechrono.InstantVectorTest.refused;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.vecbricks.vechrono.ZoneOffsets.Form;
import java.lang.management.ManagementFactory;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Month;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneOffsetTransitionRule;
import java.time.zone.ZoneRules;
import java.time.zone.ZoneRulesProvider;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.TreeMap;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** {@code withEarlierOffsetAtOverlap} and {@code withLaterOffsetAtOverlap}, row by row. */
@DisplayName("OffsetAtOverlapTest: withEarlierOffsetAtOverlap and withLaterOffsetAtOverlap")
class OffsetAtOverlapTest {

  private static final ZoneId LOS_ANGELES = ZoneId.of("America/Los_Angeles");
  private static final List<Resolve> RULES = List.of(Resolve.EARLIER, Resolve.LATER);

  static Map<String, Executable> faultCatchers() {
    String name = "instants.closeBySteps";
    return Map.of(name, () -> PlantedFaultTest.assertCaught(
        name, () -> new OffsetAtOverlapTest().changesCloserThanAGapIsLong()));
  }

  private static ZonedDateTime scalar(ZonedDateTime of, Resolve rule) {
    return rule == Resolve.LATER
        ? of.withLaterOffsetAtOverlap() : of.withEarlierOffsetAtOverlap();
  }

  private static ZonedDateTimeVector call(
      ZonedDateTimeVector of, Resolve rule, ZonedDateTimeVector to) {
    return rule == Resolve.LATER
        ? of.withLaterOffsetAtOverlap(to) : of.withEarlierOffsetAtOverlap(to);
  }

  /** Both methods, in both forms and onto the object itself; {@code form} may be null. */
  private static void check(InstantVector in, ZoneId zone, Form form) {
    int length = in.length();
    for (Resolve rule : RULES) {
      ZonedDateTimeVector zoned = in.atZone(zone);
      var results = List.of(rule == Resolve.LATER ? zoned.withLaterOffsetAtOverlap()
          : zoned.withEarlierOffsetAtOverlap(), new ZonedDateTimeVector(length), zoned);
      for (ZonedDateTimeVector to : results) {
        if (to != results.getFirst()) {
          assertSame(to, call(zoned, rule, to));
          if (form != null) {
            assertEquals(form, Rows.workspace().instants.form(), "the form");
          }
        }
        ZonedDateTimeVectorTest.check(length, in.validArray(), zone, i -> scalar(
            Instant.ofEpochSecond(in.secondArray()[i], in.nanoArray()[i]).atZone(zone), rule), to);
        assertEquals(in.validArray() == null, to.validArray() == null);
      }
    }
  }

  private static InstantVector instants(long... second) {
    return InstantVector.wrap(second, LongStream.range(0, second.length).toArray());
  }

  /** The instants beside a change, and beside those that the other offset gives its window. */
  private static LongStream beside(ZoneOffsetTransition change) {
    long at = change.toEpochSecond();
    long length = Math.abs(change.getDuration().getSeconds());
    return LongStream.of(at - length, at, at + length)
        .flatMap(s -> LongStream.of(s - 1, s, s + 1, s + length / 2));
  }

  @Test
  @DisplayName("both methods match java.time beside the changes of six zones from 2005 on")
  void besideEveryChange() {
    for (String id : List.of("America/Los_Angeles", "Europe/Berlin", "Australia/Lord_Howe",
        "Pacific/Apia", "Africa/Casablanca", "Asia/Gaza")) {
      ZoneId zone = ZoneId.of(id);
      var all = LongStream.builder();
      Instant from = Instant.parse("2005-01-01T00:00:00Z");
      int count = 0;
      for (var change = zone.getRules().nextTransition(from); change != null && count < 24;
          change = zone.getRules().nextTransition(change.getInstant()), count++) {
        check(instants(beside(change).toArray()), zone, Form.STEPS);
        beside(change).forEach(all);
      }
      check(instants(all.build().toArray()), zone,
          count > 9 ? LocalTableTest.past(zone.getRules()) : null);
    }
  }

  @Test
  @DisplayName("both methods match java.time across lengths, bitmaps and forms")
  void everyLengthAndForm() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    // The hours about the overlap of 2 November 2008, a few years, as many as need the table, and
    // some past it.
    long overlap = Instant.parse("2008-11-02T09:00:00Z").getEpochSecond();
    long far = 4_102_444_800L;
    long[][] ranges = {{overlap - 7200, overlap + 7200}, {0, 100_000_000}, {0, 1L << 31},
        {far - (1L << 30), far + (1L << 30)}};
    for (long[] range : ranges) {
      for (int length : LENGTHS) {
        for (long[] valid : bitmaps(random, length)) {
          var in = over(random.longs(length, range[0], range[1]).toArray(),
              random.longs(length, 0, 1_000_000_000).toArray(), valid);
          // A short array may hold few changes, so only a long one is sure to need another form.
          check(in, LOS_ANGELES, valid != null || length < 60 ? null
              : range[1] > far ? Form.BLOCKS
              : range[1] == 1L << 31 ? Form.TABLE : Form.STEPS);
        }
      }
    }
  }

  @Test
  @DisplayName("up to eight changes take the steps, and more take the table")
  void stepsUpToEightChanges() {
    long[] changes =
        Zones.of(LOS_ANGELES.getRules()).changesAt(1_000_000_000L, 1_500_000_000L);
    for (int count = 1; count <= 10; count++) {
      long[] second = LongStream.range(0, count).flatMap(
          i -> LongStream.of(-604_800, -1800, 1800, 604_800).map(s -> changes[(int) i] + s))
          .toArray();
      check(instants(second), LOS_ANGELES, count <= 8 ? Form.STEPS : Form.TABLE);
    }
  }

  /** The next change comes sooner after a gap of two hours than the gap is long. */
  private static ZoneRules close() {
    var changes = new ArrayList<ZoneOffsetTransition>();
    // The moved time is in the next gap, past one, past an overlap, or in one.
    int[][] next = {{180, 60}, {150, 10}, {160, -10}, {240, -60}};
    ZoneOffset two = ZoneOffset.ofHours(2);
    for (int i = 0; i < next.length; i++) {
      LocalDateTime day = LocalDateTime.of(2000, 6 + i, 1, 0, 0);
      ZoneOffset after = ZoneOffset.ofTotalSeconds(7200 + 60 * next[i][1]);
      changes.add(ZoneOffsetTransition.of(day, ZoneOffset.UTC, two));
      changes.add(ZoneOffsetTransition.of(day.plusMinutes(next[i][0]), two, after));
      changes.add(ZoneOffsetTransition.of(day.plusDays(9), after, ZoneOffset.UTC));
    }
    return ZoneRules.of(ZoneOffset.UTC, ZoneOffset.UTC, List.of(), changes, List.of());
  }

  /** The changes of {@link #close}, and then the yearly rules of a zone that is not served. */
  private static ZoneRules closeAndNotServed() {
    ZoneRules rules = ZoneFixtures.outOfYear();
    var changes = new ArrayList<>(close().getTransitions());
    ZoneOffset std = rules.getStandardOffset(Instant.EPOCH);
    changes.add(ZoneOffsetTransition.of(
        LocalDateTime.of(2000, 11, 1, 0, 0), ZoneOffset.UTC, std));
    return ZoneRules.of(std, ZoneOffset.UTC, List.of(), changes, rules.getTransitionRules());
  }

  /**
   * An overlap at the first UTC midnight of each year. {@code java.time} cannot make the one that
   * ends the last year, so it throws for a local time of that year. The first hour of it, at +1,
   * is still an instant of the year before, which has its changes.
   */
  private static ZoneRules newYearOverlap() {
    ZoneOffset one = ZoneOffset.ofHours(1);
    var stored =
        ZoneOffsetTransition.of(LocalDateTime.of(2000, 1, 1, 1, 0), one, ZoneOffset.UTC);
    return ZoneRules.of(ZoneOffset.UTC, one, List.of(), List.of(stored), List.of(
        ZoneOffsetTransitionRule.of(Month.JUNE, 1, (DayOfWeek) null, LocalTime.NOON, false,
            ZoneOffsetTransitionRule.TimeDefinition.UTC, ZoneOffset.UTC, ZoneOffset.UTC, one),
        ZoneOffsetTransitionRule.of(Month.DECEMBER, 31, (DayOfWeek) null, LocalTime.MIDNIGHT,
            true, ZoneOffsetTransitionRule.TimeDefinition.UTC, ZoneOffset.UTC, one,
            ZoneOffset.UTC)));
  }

  /** Every half hour, and each second beside it, about the changes of a month of the four. */
  private static LocalDateTimeVector closeLocals(int month) {
    long day = LocalDateTime.of(2000, 6 + month, 1, 0, 0).toEpochSecond(ZoneOffset.UTC);
    long[] second = LongStream.range(-4, 14)
        .flatMap(i -> LongStream.of(-1, 0, 1).map(by -> day + 1800 * i + by)).toArray();
    return LocalDateTimeVector.wrap(second, new long[second.length]);
  }

  /** What the Javadoc of both methods says, and of a gap what {@code asJavaTime} shows. */
  private static long expected(ZoneRules rules, Resolve rule, long local, long nano, long held) {
    var change =
        rules.getTransition(LocalDateTime.ofEpochSecond(local, (int) nano, ZoneOffset.UTC));
    if (change == null || change.isGap() && rule == Resolve.EARLIER) {
      return held;
    }
    return (rule == Resolve.LATER ? change.getOffsetAfter() : change.getOffsetBefore())
        .getTotalSeconds();
  }

  private static void checkRules(ZonedDateTimeVector in, ZoneRules rules) {
    for (Resolve rule : RULES) {
      var got = in.atOverlap(rule, rules, new ZonedDateTimeVector(in.length()));
      for (int i = 0; i < in.length(); i++) {
        long local = in.secondArray()[i] + in.offsetArray()[i];
        long offset =
            expected(rules, rule, local, in.nanoArray()[i], in.offsetArray()[i]);
        assertEquals(offset, got.offsetArray()[i], rule + ", row " + i);
        assertEquals(local - offset, got.secondArray()[i], rule + ", row " + i);
      }
    }
  }

  @Test
  @DisplayName("a change that follows a gap sooner than the gap is long gets the right offset")
  void changesCloserThanAGapIsLong() {
    ZoneRules rules = close();
    assertTrue(Zones.of(rules).served(), Zones.of(rules).check().toString());
    for (int month = 0; month < 4; month++) {
      checkRules(new ZonedDateTimeVector(54).set(closeLocals(month), null, rules), rules);
    }
    assertEquals(Form.ROWS, Rows.workspace().instants.form());
  }

  /** A row that {@code atZone} moved into the next gap, by the search of {@code java.time}. */
  @Test
  @DisplayName("a change soon after a gap is right under rules that are not served too")
  void changesCloserThanAGapIsLongAndNotServed() {
    ZoneRules rules = closeAndNotServed();
    assertFalse(Zones.of(rules).served());
    boolean moved = false;
    for (int month = 0; month < 4; month++) {
      var in = new ZonedDateTimeVector(54).set(closeLocals(month), null, rules);
      checkRules(in, rules);
      var later = in.atOverlap(Resolve.LATER, rules, new ZonedDateTimeVector(54));
      for (int i = 0; i < 54; i++) {
        moved |= later.offsetArray()[i] > in.offsetArray()[i];
      }
    }
    assertTrue(moved, "no row was in a gap");
  }

  @Test
  @DisplayName("rules that are not served are answered a row at a time, as ZoneRules says")
  void rulesThatAreNotServed() {
    ZoneRules rules = ZoneFixtures.outOfYear();
    assertFalse(Zones.of(rules).served());
    var in = instants(LongStream.iterate(2001, y -> y < 2013, y -> y + 1)
        .flatMap(y -> LongStream.of(1, 7).flatMap(month -> beside(rules.nextTransition(
            LocalDateTime.of((int) y, (int) month, 1, 0, 0).minusDays(9)
                .toInstant(ZoneOffset.UTC))))).toArray());
    checkRules(new ZonedDateTimeVector(in.length()).set(in, null, rules), rules);
    assertEquals(Form.ROWS, Rows.workspace().instants.form());
  }

  @Test
  @DisplayName("the nanosecond decides the offset where two overlaps share local times")
  void theNanosecondCountsWhereWindowsOverlap() {
    ZoneRules rules = LocalAtZoneTest.windowsOverlap(LocalTime.of(20, 0));
    assertFalse(Zones.of(rules).served());
    long end = LocalDateTime.of(2020, 12, 11, 19, 15, 49).toEpochSecond(ZoneOffset.UTC);
    var in = new ZonedDateTimeVector(4);
    for (int i = 0; i < 4; i++) {
      in.offsetArray()[i] = i < 2 ? 21_600 : 14_400;
      in.secondArray()[i] = end - in.offsetArray()[i];
      in.nanoArray()[i] = i % 2;
    }
    checkRules(in, rules);
    var later = in.atOverlap(Resolve.LATER, rules, new ZonedDateTimeVector(4));
    assertArrayEquals(new long[] {21_600, 14_400, 14_400, 14_400}, later.offsetArray());
  }

  @Test
  @DisplayName(
      "a valid row of the last year throws where java.time cannot make that year's changes")
  void aLastYearWithNoChanges() {
    ZoneRules rules = newYearOverlap();
    long second = LocalDateTime.of(999_999_998, 12, 31, 23, 30).toEpochSecond(ZoneOffset.UTC);
    var in = InstantVector.wrap(new long[] {0, second, second}, new long[] {0, 7, 0});
    var zoned = new ZonedDateTimeVector(3).set(in, null, rules);
    assertArrayEquals(new long[] {3600, 3600, 3600}, zoned.offsetArray());
    String message = assertThrows(DateTimeException.class, () -> rules.getTransition(
        LocalDateTime.of(999_999_999, 1, 1, 0, 30, 0, 7))).getMessage();
    for (Resolve rule : RULES) {
      for (var to : List.of(new ZonedDateTimeVector(3), zoned)) {
        long[] before = to.toEpochSecond();
        refused("row 1, " + second + " s and 7 ns, offset 3600 s: " + message,
            DateTimeException.class, () -> zoned.atOverlap(rule, rules, to));
        assertArrayEquals(before, to.secondArray());
      }
      // The rows that throw are not valid.
      var one = new ZonedDateTimeVector(3).set(InstantVector.wrap(
          in.secondArray(), in.nanoArray(), new long[] {1}), null, rules);
      assertArrayEquals(new long[] {1}, one.atOverlap(rule, rules, one).validArray());
      assertEquals(3600, one.offsetArray()[0]);
    }
  }

  /** The made-up rules under names, for this JVM alone, so that {@code java.time} answers. */
  private static final class Provider extends ZoneRulesProvider {

    private static final Map<String, ZoneRules> NAMED =
        Map.of("vechrono/close", close(), "vechrono/newYear", newYearOverlap());

    @Override
    protected Set<String> provideZoneIds() {
      return NAMED.keySet();
    }

    @Override
    protected ZoneRules provideRules(String id, boolean forCaching) {
      return NAMED.get(id);
    }

    @Override
    protected NavigableMap<String, ZoneRules> provideVersions(String id) {
      return new TreeMap<>(Map.of("1", NAMED.get(id)));
    }
  }

  /**
   * Close changes and the last year against {@code ZonedDateTime} itself. A provider stays until
   * the JVM ends and other tests list its zones, so this one is not in their JVM.
   */
  @Test
  @DisplayName("close changes and the last year match ZonedDateTime itself, under made-up zone ids")
  @Tag("alone")
  void asJavaTime() {
    ZoneRulesProvider.registerProvider(new Provider());
    ZoneId close = ZoneId.of("vechrono/close");
    for (int month = 0; month < 4; month++) {
      var locals = closeLocals(month);
      for (Resolve rule : RULES) {
        ZonedDateTimeVectorTest.check(54, null, close, i -> scalar(LocalDateTime.ofEpochSecond(
            locals.secondArray()[i], 0, ZoneOffset.UTC).atZone(close), rule),
            call(locals.atZone(close), rule, new ZonedDateTimeVector(54)));
      }
    }
    ZoneId newYear = ZoneId.of("vechrono/newYear");
    Instant last = LocalDateTime.of(999_999_998, 12, 31, 23, 30).toInstant(ZoneOffset.UTC);
    check(instants(last.getEpochSecond() - 3600), newYear, null);
    ZonedDateTime one = last.atZone(newYear);
    var vector = instants(last.getEpochSecond()).atZone(newYear);
    for (Resolve rule : RULES) {
      String message =
          assertThrows(DateTimeException.class, () -> scalar(one, rule)).getMessage();
      refused("row 0, " + last.getEpochSecond() + " s and 0 ns, offset 3600 s: " + message,
          DateTimeException.class, () -> call(vector, rule, vector));
    }
  }

  @Test
  @DisplayName("both methods match java.time at the first and the last date-times")
  void theEnds() {
    for (String id : List.of("Z", "+18:00", "-18:00", "America/Los_Angeles")) {
      ZoneId zone = ZoneId.of(id);
      long first = LocalDateTime.MIN.atZone(zone).toEpochSecond();
      long last = LocalDateTime.MAX.atZone(zone).toEpochSecond();
      check(instants(first, first + 1, last - 1, last), zone, null);
      check(instants(first, first + 86_400), zone, Form.STEPS);
      check(instants(last, last - 86_400), zone, Form.STEPS);
    }
  }

  @Test
  @DisplayName(
      "a result takes the bitmap and the zone; a wrong length, a null or no zone is refused")
  void bitmapsLengthsAndZones() {
    var in = InstantVector.wrap(new long[3], new long[3], new long[] {~2L}).atZone(LOS_ANGELES);
    var all = instants(0, 0, 0).atZone(LOS_ANGELES);
    var to = instants(0, 0, 0).atZone(ZoneOffset.UTC);
    for (Resolve rule : RULES) {
      assertArrayEquals(new long[] {5}, call(in, rule, to).validArray());
      assertEquals(LOS_ANGELES, to.getZone());
      assertArrayEquals(new long[] {7}, call(all, rule, to).validArray());
      assertNull(call(all, rule, new ZonedDateTimeVector(3)).validArray());
      for (int length : new int[] {2, 4}) {
        refused("result has " + length + " rows, not 3", IllegalArgumentException.class,
            () -> call(in, rule, new ZonedDateTimeVector(length)));
      }
      assertThrows(NullPointerException.class, () -> call(in, rule, null));
      for (int length : new int[] {0, 3}) {
        var none = new ZonedDateTimeVector(length);
        refused("the date-times have no zone", IllegalStateException.class,
            () -> call(none, rule, none));
      }
    }
  }

  /** As {@code OfInstantTest.aCallAllocatesNothing}: the zones and the ranges follow each other. */
  @Test
  @DisplayName("a call allocates nothing after warm-up, for each zone and range")
  @Tag("alone")
  void aCallAllocatesNothing() {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    assumeTrue(bean.isThreadAllocatedMemorySupported());
    long id = Thread.currentThread().threadId();
    var random = new SplittableRandom(ZoneFixtures.SEED);
    var to = new ZonedDateTimeVector(67);
    for (ZoneId zone : List.of(LOS_ANGELES, ZoneOffset.ofHours(-7), LOS_ANGELES)) {
      for (long greatest : new long[] {
          1000, 40_000_000, 100_000_000, 1L << 31, 1L << 40, 1L << 42}) {
        var in = InstantVector
            .wrap(LocalAtZoneTest.upTo(random, 67, greatest), new long[67]).atZone(zone);
        // The JIT compiles beside this thread, so the calls run until it is done or time is up.
        long until = System.nanoTime() + 5_000_000_000L;
        long allocated;
        do {
          long before = bean.getThreadAllocatedBytes(id);
          for (int i = 0; i < 1000; i++) {
            in.withEarlierOffsetAtOverlap(to);
            to.withLaterOffsetAtOverlap(to);
          }
          allocated = bean.getThreadAllocatedBytes(id) - before;
        } while (allocated > 8192 && System.nanoTime() < until);
        assertTrue(allocated <= 8192, zone + " to " + greatest + ", "
            + Rows.workspace().instants.form() + ": 1000 calls allocated " + allocated);
        if (greatest == 1L << 40 && zone == LOS_ANGELES) {
          assertEquals(Form.BLOCKS, Rows.workspace().instants.form());
        }
      }
    }
  }
}

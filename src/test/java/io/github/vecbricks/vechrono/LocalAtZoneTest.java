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
import static io.github.vecbricks.vechrono.InstantVectorTest.on;
import static io.github.vecbricks.vechrono.InstantVectorTest.refused;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Month;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneOffsetTransitionRule;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** {@code LocalDateTimeVector.atZone} against {@code LocalDateTime.atZone}, row by row. */
@DisplayName("LocalAtZoneTest: LocalDateTimeVector.atZone")
class LocalAtZoneTest {

  private static final ZoneId LOS_ANGELES = ZoneId.of("America/Los_Angeles");
  static final long MIN = LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC);
  static final long MAX = LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC);

  static Map<String, Executable> faultCatchers() {
    return Map.<String, Executable>of(
        // The steps refuse a ninth change, so the call throws.
        "instants.nineChanges",
        () -> assertDoesNotThrow(() -> new LocalAtZoneTest().stepsUpToEightChanges()),
        "toInstant.gapOffsetBefore", () -> new LocalAtZoneTest().besideEveryChange())
        .entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
            e -> () -> PlantedFaultTest.assertCaught(e.getKey(), e.getValue())));
  }

  static LocalDateTime local(long second, long nano) {
    return LocalDateTime.ofEpochSecond(second, (int) nano, ZoneOffset.UTC);
  }

  static LocalDateTimeVector over(long[] second, long[] valid) {
    return LocalDateTimeVector.wrap(second, new long[second.length], valid);
  }

  /** A call that takes {@code form}, or null for one with no valid row, which takes none. */
  private static void check(LocalDateTimeVector in, ZoneId zone, ZonedDateTimeVector to,
      Form form) {
    long[] second = in.secondArray().clone();
    long[] nano = in.nanoArray().clone();
    long[] valid = in.validArray() == null ? null : in.validArray().clone();
    assertSame(to, in.atZone(zone, to));
    if (form != null) {
      assertEquals(form, Rows.workspace().instants.form(), "the form");
    }
    ZonedDateTimeVectorTest.check(
        second.length, valid, zone, i -> local(second[i], nano[i]).atZone(zone), to);
  }

  private static void check(long[] second, ZoneId zone, Form form) {
    check(over(second, null), zone, new ZonedDateTimeVector(second.length), form);
  }

  /** The local seconds at both sides of a change, and those beside them. */
  static List<Long> beside(ZoneOffsetTransition change) {
    var seconds = new ArrayList<Long>();
    for (LocalDateTime side : List.of(change.getDateTimeBefore(), change.getDateTimeAfter())) {
      for (int by = -1; by <= 1; by++) {
        seconds.add(side.toEpochSecond(ZoneOffset.UTC) + by);
      }
    }
    // Inside the gap or the overlap.
    seconds.add((seconds.get(1) + seconds.get(4)) / 2);
    return seconds;
  }

  /** Two years of changes at a time, so that the steps take them. */
  @Test
  @DisplayName("atZone matches java.time beside the changes of six zones from 2005 on")
  void besideEveryChange() {
    for (String id : List.of("America/Los_Angeles", "Europe/Berlin", "Australia/Lord_Howe",
        "Pacific/Apia", "Africa/Casablanca", "Asia/Gaza")) {
      ZoneId zone = ZoneId.of(id);
      var all = new ArrayList<Long>();
      ZoneOffsetTransition change = zone.getRules()
          .nextTransition(LocalDateTime.of(2005, 1, 1, 0, 0).toInstant(ZoneOffset.UTC));
      for (int i = 0; i < 24 && change != null; i++) {
        var seconds = beside(change);
        change = zone.getRules().nextTransition(change.getInstant());
        if (change != null) {
          seconds.addAll(beside(change));
        }
        check(seconds.stream().mapToLong(s -> s).toArray(), zone, Form.STEPS);
        all.addAll(seconds);
      }
      if (all.size() > 7 * 9) {
        check(all.stream().mapToLong(s -> s).toArray(), zone,
            LocalTableTest.past(zone.getRules()));
      }
    }
  }

  @Test
  @DisplayName("atZone matches java.time across lengths, bitmaps and forms")
  void everyLengthAndForm() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (Form form : Form.values()) {
      // The rows are for the years past the table's, and the blocks for those and some before.
      long least = switch (form) {
        case STEPS, TABLE -> 0;
        case BLOCKS -> 3_100_000_000L;
        case ROWS -> 4_102_444_800L;
      };
      long greatest = form == Form.STEPS ? 100_000_000L : least + (1L << 31);
      for (int length : LENGTHS) {
        for (long[] valid : bitmaps(random, length)) {
          long[] second = random.longs(length, least, greatest).toArray();
          long[] nano = random.longs(length, 0, 1_000_000_000).toArray();
          boolean any = false;
          for (int i = 0; i < length; i++) {
            any |= on(valid, i);
            if (!on(valid, i)) {
              // What a row that is not valid holds is not read.
              second[i] = random.nextBoolean() ? Long.MIN_VALUE : Long.MAX_VALUE;
            }
          }
          var in = LocalDateTimeVector.wrap(second, nano, valid);
          // A short array may hold few changes, so only a long one is sure to need another form.
          Form taken = !any || form != Form.STEPS && (length < 60 || valid != null) ? null : form;
          check(in, LOS_ANGELES, new ZonedDateTimeVector(length), taken);
          assertEquals(valid == null, in.atZone(LOS_ANGELES).validArray() == null);
        }
      }
    }
  }

  @Test
  @DisplayName("up to eight changes take the steps, and more take the table")
  void stepsUpToEightChanges() {
    for (String id : List.of("America/Los_Angeles", "Europe/Berlin", "Australia/Lord_Howe")) {
      ZoneId zone = ZoneId.of(id);
      long[] changes = Zones.of(zone.getRules()).changesAt(1_000_000_000L, 1_500_000_000L);
      long least = changes[0] - 86_400 * 7;
      for (int count = 1; count <= 10; count++) {
        // A week past the last change, which is past its window.
        long greatest = changes[count - 1] + 86_400 * 7;
        long[] second =
            new SplittableRandom(count).longs(67, least, greatest + 1).toArray();
        second[0] = least;
        second[66] = greatest;
        check(second, zone, count <= 8 ? Form.STEPS : Form.TABLE);
      }
    }
  }

  /** The thread's steps and its zone are filled again by each call. */
  @Test
  @DisplayName("calls for one zone after another each use their own zone")
  void zonesInTurn() {
    long[] second = new SplittableRandom(ZoneFixtures.SEED)
        .longs(67, 1_300_000_000L, 1_400_000_000L).toArray();
    long[] few = Arrays.stream(second).map(s -> 1_300_000_000L + s % 1000).toArray();
    for (String id : List.of("America/Los_Angeles", "Asia/Kolkata", "+05:45", "Z",
        "Pacific/Apia", "America/Los_Angeles", "US/Pacific")) {
      check(second, ZoneId.of(id), Form.STEPS);
      InstantVector.wrap(second, new long[67]).atZone(ZoneId.of("Europe/Berlin"));
      check(few, ZoneId.of(id), Form.STEPS);
    }
  }

  /** Rules that no entry serves, which no {@code ZoneId} has. */
  @Test
  @DisplayName("rules that are not served are answered a row at a time, as ZoneRules says")
  void rulesThatAreNotServed() {
    ZoneRules rules = ZoneFixtures.outOfYear();
    assertFalse(Zones.of(rules).served());
    var seconds = new ArrayList<Long>();
    var change = rules.nextTransition(Instant.EPOCH);
    for (int i = 0; i < 12 && change != null; i++) {
      seconds.addAll(beside(change));
      change = rules.nextTransition(change.getInstant());
    }
    new SplittableRandom(ZoneFixtures.SEED).longs(67, 0, 1L << 32).forEach(seconds::add);
    long[] second = seconds.stream().mapToLong(s -> s).toArray();
    var in = over(second, null);
    var got = new ZonedDateTimeVector(second.length).set(in, null, rules);
    assertEquals(Form.ROWS, Rows.workspace().instants.form());
    for (int i = 0; i < second.length; i++) {
      expect(rules, in, got, i);
    }
  }

  /** Two overlaps with local times in common; the first ends at 19:15:49 on 11 December 2020. */
  static ZoneRules windowsOverlap(LocalTime next) {
    ZoneOffset six = ZoneOffset.ofHours(6);
    var first = ZoneOffsetTransition.of(LocalDateTime.of(2020, 12, 11, 19, 15, 49),
        ZoneOffset.ofHoursMinutesSeconds(17, 0, 49), six);
    var second = ZoneOffsetTransition.of(
        LocalDate.of(2020, 12, 11).atTime(next), six, ZoneOffset.ofHours(4));
    return ZoneRules.of(first.getOffsetBefore(), first.getOffsetBefore(), List.of(),
        List.of(first, second), List.of());
  }

  /** A nanosecond past the window of the first change asks for the second. */
  @Test
  @DisplayName("the nanosecond decides the offset where two overlaps share local times")
  void theNanosecondCountsWhereWindowsOverlap() {
    ZoneRules rules = windowsOverlap(LocalTime.of(9, 45));
    assertFalse(Zones.of(rules).served());
    long end = LocalDateTime.of(2020, 12, 11, 19, 15, 49).toEpochSecond(ZoneOffset.UTC);
    var in = LocalDateTimeVector.wrap(
        new long[] {end, end, end, end - 1, end + 1}, new long[] {0, 1, 999_999_999, 1, 1});
    var got = new ZonedDateTimeVector(in.length()).set(in, null, rules);
    for (int i = 0; i < in.length(); i++) {
      expect(rules, in, got, i);
    }
    assertNotEquals(got.offsetArray()[0], got.offsetArray()[1]);
  }

  /** What {@code atZone} does by its Javadoc, for rules that no {@code ZoneId} has. */
  private static void expect(
      ZoneRules rules, LocalDateTimeVector in, ZonedDateTimeVector got, int i) {
    LocalDateTime local = local(in.secondArray()[i], in.nanoArray()[i]);
    ZoneOffsetTransition change = rules.getTransition(local);
    ZoneOffset offset = rules.getOffset(local);
    if (change != null && change.isGap()) {
      local = local.plusSeconds(change.getDuration().getSeconds());
      offset = change.getOffsetAfter();
    }
    assertEquals(offset.getTotalSeconds(), got.offsetArray()[i], "row " + i);
    assertEquals(local.toEpochSecond(offset), got.secondArray()[i], "row " + i);
  }

  /** Six times a gap, another three hours later, and an overlap the same day. */
  static List<ZoneOffsetTransition> changesSoonAfterGaps() {
    var changes = new ArrayList<ZoneOffsetTransition>();
    for (int i = 0; i < 6; i++) {
      ZoneOffset base = ZoneOffset.ofHours(-i);
      ZoneOffset two = ZoneOffset.ofHours(2 - i);
      ZoneOffset three = ZoneOffset.ofHours(3 - i);
      LocalDateTime day = LocalDateTime.of(2000, 6, 1 + 2 * i, 0, 0);
      changes.add(ZoneOffsetTransition.of(day, base, two));
      changes.add(ZoneOffsetTransition.of(day.plusHours(3), two, three));
      changes.add(ZoneOffsetTransition.of(day.plusHours(20), three, ZoneOffset.ofHours(-1 - i)));
    }
    return changes;
  }

  /** A local time that a gap moves past the next change keeps the offset of the gap's end. */
  @Test
  @DisplayName("a local time that a gap moves past the next change keeps the gap's later offset")
  void aChangeSoonAfterAGap() {
    List<ZoneOffsetTransition> changes = changesSoonAfterGaps();
    var rules = ZoneRules.of(ZoneOffset.UTC, ZoneOffset.UTC, List.of(), changes, List.of());
    for (int count : new int[] {2, 8, 18}) {
      long[] second = changes.subList(0, count).stream().flatMap(c -> beside(c).stream())
          .mapToLong(s -> s).toArray();
      var in = over(second, null);
      var got = new ZonedDateTimeVector(second.length).set(in, null, rules);
      if (Zones.of(rules).served()) {
        assertEquals(count <= 8 ? Form.STEPS : Form.ROWS, Rows.workspace().instants.form());
      }
      for (int i = 0; i < second.length; i++) {
        expect(rules, in, got, i);
      }
    }
    assertTrue(Zones.of(rules).served(), Zones.of(rules).check().toString());
  }

  @Test
  @DisplayName("atZone matches java.time at the first and the last local times")
  void theEnds() {
    for (String id : List.of("Z", "+18:00", "-18:00", "America/Los_Angeles")) {
      ZoneId zone = ZoneId.of(id);
      check(over(new long[] {MIN, MIN + 1, MAX - 1, MAX}, null), zone,
          new ZonedDateTimeVector(4), null);
      check(new long[] {MIN, MIN + 64_800}, zone, Form.STEPS);
      check(new long[] {MAX, MAX - 64_800}, zone, Form.STEPS);
    }
  }

  /** The rules of a gap on a day of each December, at the day's end if {@code time} is null. */
  static ZoneRules yearEndGap(
      int day, LocalTime time, ZoneOffset before, ZoneOffset after) {
    boolean endOfDay = time == null;
    // java.time reads the yearly rules only after a change that is stored.
    var first = ZoneOffsetTransition.of(
        LocalDateTime.of(1999, 12, day, 23, 0), before, after);
    return ZoneRules.of(before, before, List.of(), List.of(first), List.of(
        ZoneOffsetTransitionRule.of(Month.JUNE, 1, (DayOfWeek) null, LocalTime.NOON, false,
            ZoneOffsetTransitionRule.TimeDefinition.WALL, before, after, before),
        ZoneOffsetTransitionRule.of(Month.DECEMBER, day, (DayOfWeek) null,
            endOfDay ? LocalTime.MIDNIGHT : time, endOfDay,
            ZoneOffsetTransitionRule.TimeDefinition.WALL, before, before, after)));
  }

  /** One local time of the last year, which answers or throws as {@code java.time} does. */
  private static boolean throwsAsJavaTime(ZoneRules rules, LocalDateTime local) {
    long second = local.toEpochSecond(ZoneOffset.UTC);
    var in = LocalDateTimeVector.wrap(new long[] {0, second, second}, new long[] {0, 7, 0});
    var to = new ZonedDateTimeVector(3);
    to.secondArray()[0] = 9;
    String message;
    try {
      ZoneOffsetTransition change = rules.getTransition(local);
      if (change == null || !change.isGap()) {
        to.set(in, null, rules);
        assertEquals(second - rules.getOffset(local).getTotalSeconds(), to.secondArray()[1]);
        return false;
      }
      LocalDateTime moved = local.plusSeconds(change.getDuration().getSeconds());
      to.set(in, null, rules);
      assertEquals(moved.toEpochSecond(change.getOffsetAfter()), to.secondArray()[1]);
      assertEquals(change.getOffsetAfter().getTotalSeconds(), to.offsetArray()[1]);
      return false;
    } catch (DateTimeException e) {
      message = e.getMessage();
    }
    refused("row 1, " + second + " s and 7 ns: " + message, DateTimeException.class,
        () -> to.set(in, null, rules));
    assertArrayEquals(new long[] {9, 0, 0}, to.secondArray());
    // The rows that throw are not valid.
    to.set(LocalDateTimeVector.wrap(in.secondArray(), in.nanoArray(), new long[] {1}), null, rules);
    assertEquals(-rules.getOffset(local(0, 0)).getTotalSeconds(), to.secondArray()[0]);
    assertArrayEquals(new long[] {1}, to.validArray());
    return true;
  }

  @Test
  @DisplayName("at the end of the last year a row answers or throws as java.time does")
  void aGapAtTheEndOfTheLastYear() {
    ZoneOffset one = ZoneOffset.ofHours(1);
    ZoneRules inside = yearEndGap(31, LocalTime.of(22, 30), ZoneOffset.UTC, one);
    LocalDateTime gap = LocalDateTime.of(999_999_999, 12, 31, 22, 30);
    assertFalse(throwsAsJavaTime(inside, gap.minusSeconds(1)));
    assertFalse(throwsAsJavaTime(inside, gap));
    assertFalse(throwsAsJavaTime(inside, gap.plusSeconds(1799)));
    assertTrue(throwsAsJavaTime(inside, gap.plusSeconds(1800)));
    assertTrue(throwsAsJavaTime(inside, gap.plusSeconds(3599)));
    assertFalse(throwsAsJavaTime(inside, gap.plusSeconds(3600)));
    // A gap that ends past the last year.
    ZoneRules past = yearEndGap(31, LocalTime.of(23, 30), ZoneOffset.UTC, one);
    assertFalse(throwsAsJavaTime(past, gap.plusSeconds(3599)));
    assertTrue(throwsAsJavaTime(past, gap.plusSeconds(3600)));
    // The longest gap there can be, 36 hours, from 35 before the end.
    ZoneRules longest = yearEndGap(30, LocalTime.of(13, 0), ZoneOffset.MIN, ZoneOffset.MAX);
    LocalDateTime start = LocalDateTime.of(999_999_999, 12, 30, 13, 0);
    assertFalse(throwsAsJavaTime(longest, start.minusSeconds(1)));
    assertTrue(throwsAsJavaTime(longest, start));
    // A change at the end of the last day, which java.time cannot make: the whole year throws.
    ZoneRules midnight = yearEndGap(31, null, ZoneOffset.UTC, one);
    for (int month = 1; month <= 12; month++) {
      assertTrue(throwsAsJavaTime(midnight, LocalDateTime.of(999_999_999, month, 1, 0, 0)));
      assertFalse(throwsAsJavaTime(midnight, LocalDateTime.of(999_999_998, month, 1, 0, 0)));
      // The same for an instant.
      long second = LocalDateTime.of(999_999_999, month, 2, 0, 0).toEpochSecond(ZoneOffset.UTC);
      String message = assertThrows(DateTimeException.class,
          () -> midnight.getOffset(Instant.ofEpochSecond(second))).getMessage();
      refused("row 0, " + second + " s and 0 ns: " + message, DateTimeException.class,
          () -> LocalDateTimeVector.ofInstant(InstantVector.wrap(new long[] {second}, new long[1]),
              midnight, LocalDateTimeVector.wrap(new long[1], new long[1])));
    }
  }

  @Test
  @DisplayName("the benchmark's rows match java.time, each by the form it is meant to time")
  void theBenchmarksRowsAnswerAsJavaTime() {
    for (int size : new int[] {64, 4096}) {
      for (var taken : Map.of("year", Form.STEPS, "fouryears", Form.STEPS, "decade", Form.TABLE,
          "twocenturies", Form.BLOCKS, "oneforever", Form.BLOCKS).entrySet()) {
        var benchmark = new JavaTimeBenchmark();
        var s = new JavaTimeBenchmark.Zoned();
        s.inputs = taken.getKey();
        s.size = size;
        s.setUp();
        Instant[] atZone = benchmark.javaTimeAtZone(s);
        InstantVector[] got = benchmark.vechronoAtZone(s);
        assertEquals(taken.getValue(), Rows.workspace().instants.form(), taken.getKey());
        for (int i = 0; i < atZone.length; i++) {
          assertEquals(atZone[i].getEpochSecond(), got[i / size].secondArray()[i % size]);
        }
        Instant[] ofLocal = benchmark.javaTimeOfLocal(s);
        ZonedDateTimeVector[] kept = benchmark.vechronoOfLocal(s);
        assertEquals(taken.getValue(), Rows.workspace().instants.form(), taken.getKey());
        long[] longs = benchmark.scalarLongsOfLocal(s).clone();
        long[] search = benchmark.scalarSearchOfLocal(s);
        for (int i = 0; i < ofLocal.length; i++) {
          assertEquals(s.instants[i], ofLocal[i], "the offset of the instant is kept");
          long second = ofLocal[i].getEpochSecond();
          assertEquals(second, kept[i / size].secondArray()[i % size]);
          assertEquals(second, longs[i]);
          assertEquals(second, search[i]);
        }
      }
    }
  }

  /** The local times may be in the array that takes the instants. */
  @Test
  @DisplayName("the input may share the arrays and the bitmap of the result")
  void theInputMayShareTheResultsArrays() {
    for (long greatest : new long[] {100_000_000L, 1L << 31}) {
      long[] second = new SplittableRandom(ZoneFixtures.SEED).longs(67, 0, greatest).toArray();
      var zoned = InstantVector.wrap(new long[67], new long[67], new long[] {-1, -1})
          .atZone(ZoneOffset.UTC);
      System.arraycopy(second, 0, zoned.secondArray(), 0, 67);
      zoned.validArray()[0] = -3;
      zoned.validArray()[1] = 6;
      var in = LocalDateTimeVector.wrap(
          zoned.secondArray(), zoned.nanoArray(), zoned.validArray());
      check(in, LOS_ANGELES, zoned, null);
    }
  }

  @Test
  @DisplayName("a result has a bitmap of its own; a wrong length or a null zone is refused")
  void bitmapsLengthsAndNulls() {
    var in = over(new long[3], new long[] {~2L});
    ZonedDateTimeVector got = in.atZone(LOS_ANGELES);
    assertArrayEquals(new long[] {5}, got.validArray());
    assertArrayEquals(new long[] {~2L}, in.validArray());
    var all = over(new long[3], null);
    assertNull(all.atZone(LOS_ANGELES).validArray());
    assertArrayEquals(new long[] {7}, all.atZone(LOS_ANGELES, got).validArray());
    for (int length : new int[] {2, 4}) {
      refused("result has " + length + " rows, not 3", IllegalArgumentException.class,
          () -> in.atZone(LOS_ANGELES, new ZonedDateTimeVector(length)));
    }
    var none = over(new long[0], null);
    assertThrows(NullPointerException.class, () -> none.atZone(null));
    assertNotEquals(LOS_ANGELES, none.atZone(ZoneOffset.UTC).getZone());
  }

  /**
   * Seconds up to {@code greatest}. For 2^40 they are those up to 2^31 and, in every eighth row,
   * one after the table's years, so that a zone with changes takes blocks.
   */
  static long[] upTo(SplittableRandom random, int length, long greatest) {
    boolean blocks = greatest == 1L << 40;
    long[] second = random.longs(length, 0, blocks ? 1L << 31 : greatest).toArray();
    for (int i = 3; blocks && i < length; i += 8) {
      second[i] = random.nextLong(5_000_000_000L, greatest);
    }
    return second;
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
        var in = over(upTo(random, 67, greatest), null);
        // The JIT compiles beside this thread, so the calls run until it is done or time is up.
        long until = System.nanoTime() + 5_000_000_000L;
        long allocated;
        do {
          long before = bean.getThreadAllocatedBytes(id);
          for (int i = 0; i < 1000; i++) {
            in.atZone(zone, to);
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

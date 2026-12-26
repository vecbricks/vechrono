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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.vecbricks.vechrono.Inputs.RuleSet;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Year;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** {@link ZoneData} on the instant line against {@code ZoneRules}, over every zone of the JVM. */
@DisplayName("ZoneDataTest: ZoneData by instants")
class ZoneDataTest {

  /** The seconds java.time gives a local time for in every zone. */
  private static final long LEAST =
      LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC) + Inputs.MAX_OFFSET;
  private static final long GREATEST =
      LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC) - Inputs.MAX_OFFSET;

  private static final long YEAR_1800 = -5_364_662_400L;
  private static final long YEAR_2500 = 16_725_225_600L;
  private static final long TEN_YEARS = 315_360_000L;

  static Map<String, Executable> faultCatchers() {
    var bodies = new LinkedHashMap<String, Executable>();
    bodies.put("zone.rankLtForLe", ZoneDataTest::aroundEachChangeBody);
    bodies.put("zone.changesCountsLeast", ZoneDataTest::changesCountsTheRangeBody);
    bodies.put("zone.noPadding", ZoneDataTest::argsGiveTheLocalTimeBody);
    bodies.put("zone.deltaIsAfter", ZoneDataTest::argsGiveTheLocalTimeBody);
    bodies.put("zone.skipC4", ZoneDataTest::refusesWhatItCannotHoldBody);
    bodies.put("zone.cycleDayShort", ZoneDataTest::cycleIsWholeWeeksBody);
    var catchers = new LinkedHashMap<String, Executable>();
    bodies.forEach((name, body) ->
        catchers.put(name, () -> PlantedFaultTest.assertCaught(name, body)));
    return catchers;
  }

  private static SplittableRandom random(RuleSet set) {
    return new SplittableRandom(ZoneFixtures.SEED + set.index());
  }

  /** From before the zone's first change to the year 2500. */
  private static long domainStart(ZoneData data) {
    return data.size() == 0 ? YEAR_1800 : Math.min(YEAR_1800, data.atOf(0) - TEN_YEARS);
  }

  private static void compare(RuleSet set, ZoneData data, long second, List<String> wrong) {
    int expected = ZoneFixtures.javaOffset(set.rules(), second);
    int got = data.offsetSecondsAt(second);
    if (got != expected) {
      wrong.add("at " + second + " expected " + expected + " got " + got);
    }
  }

  @Test
  @DisplayName("every zone of the JVM is served, and the counts of its changes add up")
  void everyZoneIsServed() {
    var changes = new AtomicLong();
    var compared = new AtomicLong();
    var equal = new AtomicLong();
    ZoneFixtures.eachSet(Inputs.sets(), (set, wrong) -> {
      ZoneData data = ZoneData.build(set.rules());
      if (!data.served()) {
        wrong.add(data.check().failure());
      }
      changes.addAndGet(data.size());
      compared.addAndGet(data.check().compared());
      equal.addAndGet(set.rules().getTransitions().stream()
          .filter(change -> change.getOffsetBefore().equals(change.getOffsetAfter())).count());
      ZoneData.Check check = data.check();
      if (check.stored() + check.ruleChanges() != data.size()
          || check.gaps() + check.overlaps() > data.size()) {
        wrong.add(check.toString());
      }
    });
    int ids = Inputs.sets().stream().mapToInt(set -> set.ids().size()).sum();
    System.out.println("checked: " + Inputs.sets().size() + " sets of rules for " + ids
        + " zone ids, tzdb " + Inputs.tzdb() + ", " + changes + " changes held, " + equal
        + " stored changes with equal offsets, " + compared + " lookups");
  }

  /** The lookups answer on a refused entry too, so the other tests would not see a refusal. */
  @Test
  @DisplayName("every set of the made-up rules that these tests add is served")
  void everyMadeUpSetIsServed() {
    ZoneFixtures.eachSet(ZoneFixtures.sets(), (set, wrong) -> {
      ZoneData data = ZoneData.build(set.rules());
      if (!data.served()) {
        wrong.add(data.check().failure());
      }
    });
    // The stored change, July of 2000, and 400 years of two.
    assertEquals(802, ZoneData.build(ZoneFixtures.storedToNewYear()).size());
  }

  /** What the build reports of itself, on changes made up here. */
  @Test
  @DisplayName("the build counts gaps, overlaps and the lookups that it compared")
  void theCheckCounts() {
    ZoneOffset one = ZoneOffset.ofHours(1);
    var gap = ZoneOffsetTransition.of(LocalDateTime.of(2000, 3, 26, 2, 0), ZoneOffset.UTC, one);
    var back = ZoneOffsetTransition.of(LocalDateTime.of(2000, 10, 29, 3, 0), one, ZoneOffset.UTC);
    var again = ZoneOffsetTransition.of(LocalDateTime.of(2001, 3, 25, 2, 0), ZoneOffset.UTC, one);
    ZoneData data = ZoneData.build(
        ZoneRules.of(ZoneOffset.UTC, ZoneOffset.UTC, List.of(), List.of(gap, back, again),
            List.of()));
    ZoneData.Check check = data.check();
    assertEquals(2, check.gaps());
    assertEquals(1, check.overlaps());
    // Just before each point and at it: the changes, and both ends of their windows.
    assertEquals(2 * (3 + 2 * 3), check.compared());

    ZoneData.Check yearly = ZoneData.build(ZoneFixtures.threeRules()).check();
    int changes = yearly.stored() + yearly.ruleChanges() + 1;
    // The years' starts too, 401 and 402, and where the three rules' changes of one year begin
    // and end.
    assertEquals(2 * (changes + 401 + 2 * changes + 402 + 2 * 3), yearly.compared());

    // A change to the offset already in force is neither, and only a refused entry has one.
    ZoneData.Check repeated = ZoneData.build(ZoneFixtures.repeatedChange()).check();
    assertTrue(repeated.failure().startsWith("a change's offset before"), repeated.failure());
    assertEquals(400, repeated.gaps());
    assertEquals(401, repeated.overlaps());
  }

  private static void aroundEachChangeBody() {
    ZoneFixtures.eachSet(ZoneFixtures.sets(), (set, wrong) -> {
      ZoneData data = ZoneData.build(set.rules());
      for (int r = 0; r < data.size(); r++) {
        for (long second = data.atOf(r) - 1; second <= data.atOf(r) + 1; second++) {
          compare(set, data, second, wrong);
        }
      }
    });
  }

  @Test
  @DisplayName("the offset is java.time's a second before, at and a second after each change")
  void offsetAroundEachChange() {
    aroundEachChangeBody();
  }

  @Test
  @DisplayName("the offset is java.time's at both ends of its range, and any long is answered")
  void offsetAtTheEnds() {
    ZoneFixtures.eachSet(ZoneFixtures.sets(), (set, wrong) -> {
      ZoneData data = ZoneData.build(set.rules());
      for (long second : Inputs.ends(Shape.SECONDS)) {
        compare(set, data, Math.clamp(second, LEAST, GREATEST), wrong);
      }
      // Past java.time's ends the answer is the nearest cycle's, and nothing overflows.
      if (data.offsetSecondsAt(Long.MIN_VALUE) != data.secondsOf(0)) {
        wrong.add("the least long");
      }
      data.offsetSecondsAt(Long.MAX_VALUE);
    });
  }

  @Test
  @DisplayName("the offset is java.time's at the yearly changes of later 400-year cycles")
  void offsetInLaterCycles() {
    var withRules = new AtomicInteger();
    ZoneFixtures.eachSet(ZoneFixtures.sets(), (set, wrong) -> {
      ZoneData data = ZoneData.build(set.rules());
      if (data.block() > 0) {
        withRules.incrementAndGet();
      }
      for (int r = data.size() - data.block(); r < data.size(); r++) {
        long last = (GREATEST - data.atOf(r)) / ZoneData.CYCLE_SECONDS;
        for (long cycles : new long[] {1, 2, 10, 100, 700, last}) {
          long at = data.atOf(r) + cycles * ZoneData.CYCLE_SECONDS;
          compare(set, data, at - 1, wrong);
          compare(set, data, at, wrong);
          if (data.atOf(r + cycles * data.block()) != at) {
            wrong.add("change " + r + ", " + cycles + " cycles on");
          }
        }
      }
    });
    assertTrue(withRules.get() > 1, "only the made-up zone has rules");
  }

  @Test
  @DisplayName("the offset is java.time's at random instants")
  void offsetAtRandomInstants() {
    ZoneFixtures.eachSet(ZoneFixtures.sets(), (set, wrong) -> {
      ZoneData data = ZoneData.build(set.rules());
      SplittableRandom random = random(set);
      long start = domainStart(data);
      for (int i = 0; i < 25_000; i++) {
        compare(set, data, i < 20_000 ? random.nextLong(start, YEAR_2500)
            : random.nextLong(LEAST, GREATEST), wrong);
      }
    });
  }

  @Test
  @DisplayName("the offset is java.time's each second within 2 hours of a change, 2026 to 2040")
  void everySecondAroundTheNextYears() {
    long from = Instant.parse("2026-01-01T00:00:00Z").getEpochSecond();
    long until = Instant.parse("2041-01-01T00:00:00Z").getEpochSecond();
    var byRule = new AtomicInteger();
    ZoneFixtures.eachSet(Inputs.sets(), (set, wrong) -> {
      ZoneData data = ZoneData.build(set.rules());
      for (long r = data.rank(from - 1); r < data.rank(until - 1); r++) {
        byRule.addAndGet(data.block() > 0 ? 1 : 0);
        for (long s = -7200; s <= 7200; s++) {
          compare(set, data, data.atOf(r) + s, wrong);
        }
      }
    });
    assertTrue(byRule.get() > 0, "no zone changes by a rule");
  }

  /** The changes after {@code least} and to {@code greatest} by java.time's own walk. */
  private static int walk(ZoneRules rules, long least, long greatest) {
    int count = 0;
    ZoneOffsetTransition next = rules.nextTransition(Instant.ofEpochSecond(least));
    while (next != null && next.toEpochSecond() <= greatest && count < ZoneData.MANY) {
      count++;
      next = rules.nextTransition(next.getInstant());
    }
    return count;
  }

  private static void changesCountsTheRangeBody() {
    ZoneFixtures.eachSet(ZoneFixtures.sets(), (set, wrong) -> {
      ZoneData data = ZoneData.build(set.rules());
      SplittableRandom random = random(set);
      long start = domainStart(data);
      var ranges = new long[200 + 4 * 20 + 1][];
      for (int i = 0; i < 200; i++) {
        ranges[i] = new long[] {
            random.nextLong(start, YEAR_2500), random.nextLong(start, YEAR_2500)};
      }
      for (int i = 0; i < 20; i++) {
        long t = data.size() == 0 ? 0 : data.atOf(random.nextInt(data.size()));
        ranges[200 + 4 * i] = new long[] {t, t};
        ranges[201 + 4 * i] = new long[] {t - 1, t};
        ranges[202 + 4 * i] = new long[] {t, t + 1};
        ranges[203 + 4 * i] = new long[] {t + 1, t};
      }
      ranges[280] = new long[] {LEAST, GREATEST};
      for (long[] range : ranges) {
        int expected =
            range[1] <= range[0] ? 0 : walk(set.rules(), range[0], range[1]);
        int got = data.changes(range[0], range[1]);
        if (got != expected) {
          wrong.add(Arrays.toString(range) + " expected " + expected + " got " + got);
        }
      }
    });
  }

  @Test
  @DisplayName("changes counts what java.time's own walk finds in the range")
  void changesCountsTheRange() {
    changesCountsTheRangeBody();
  }

  private static long local(long[] args, int first, int steps, long x) {
    long local = x + args[first];
    for (int i = 0; i < steps; i++) {
      local += x >= args[first + 1 + 2 * i] ? args[first + 2 + 2 * i] : 0;
    }
    return local;
  }

  private static void argsGiveTheLocalTimeBody() {
    ZoneFixtures.eachSet(ZoneFixtures.sets(), (set, wrong) -> {
      ZoneData data = ZoneData.build(set.rules());
      SplittableRandom random = random(set);
      for (int draw = 0; draw < 20 && data.size() > 0; draw++) {
        int r = random.nextInt(data.size());
        for (int k : new int[] {0, 1, 2, 8}) {
          if (data.block() == 0 && r + k > data.size()) {
            continue;
          }
          // A range of exactly k changes, the first of them r.
          long least = k == 0 ? data.atOf(r) : data.atOf(r) - 1;
          long greatest = k == 0 ? least + 1 : data.atOf(r + k - 1);
          if (data.changes(least, greatest) != k) {
            continue;
          }
          argsOfRange(set, data, least, greatest, k, wrong);
        }
        // An inverted range is an empty one.
        argsOfRange(set, data, data.atOf(r) + 5, data.atOf(r) - 5, 0, wrong);
      }
    });
  }

  private static void argsOfRange(
      RuleSet set, ZoneData data, long least, long greatest, int k, List<String> wrong) {
    int first = 3;
    int steps = 8;
    long[] args = new long[first + 1 + 2 * steps + 3];
    Arrays.fill(args, -1);
    data.toLocalArgs(least, greatest, steps, args, first);
    var points = new ArrayList<Long>(List.of(least));
    for (int i = 0; i < k; i++) {
      long at = args[first + 1 + 2 * i];
      points.addAll(List.of(at, Math.min(at + 1, greatest)));
    }
    for (long x : points) {
      long expected = x + ZoneFixtures.javaOffset(set.rules(), x);
      if (local(args, first, steps, x) != expected) {
        wrong.add("local time at " + x + " of " + k + " changes from " + least);
      }
    }
    for (int i = 0; i < args.length; i++) {
      boolean outside = i < first || i > first + 2 * steps;
      boolean padding = i > first + 2 * k && !outside;
      long expected = outside ? -1 : (i - first) % 2 == 1 ? Long.MAX_VALUE : 0;
      if ((outside || padding) && args[i] != expected) {
        wrong.add("argument " + i + " of " + k + " changes is " + args[i]);
      }
    }
    if (k > 0) {
      assertThrows(IllegalArgumentException.class,
          () -> data.toLocalArgs(least, greatest, k - 1, args, first));
    }
  }

  /** The cap of {@code changes} must not hide changes that do not fit. */
  @Test
  @DisplayName("a range with more changes than the count goes to is refused")
  void argsRefuseMoreChangesThanMany() {
    ZoneData data = ZoneData.build(ZoneId.of("America/New_York").getRules());
    assertEquals(ZoneData.MANY, data.changes(0, YEAR_2500 * 6));
    assertThrows(IllegalArgumentException.class, () -> data.toLocalArgs(
        0, YEAR_2500 * 6, ZoneData.MANY, new long[1 + 2 * ZoneData.MANY], 0));
  }

  @Test
  @DisplayName(
      "the arguments of toLocal give java.time's local time, and the unused ones are padding")
  void argsGiveTheLocalTime() {
    argsGiveTheLocalTimeBody();
  }

  private static void refusesWhatItCannotHoldBody() {
    // The premise: java.time reads this instant in the year before, so not the rule's change.
    assertEquals(-3600, ZoneFixtures.javaOffset(
        ZoneFixtures.outOfYear(), Instant.parse("2001-01-01T00:00:00Z").getEpochSecond()));
    assertRefused(ZoneFixtures.outOfYear(), "java.time differs at instant");
    assertRefused(ZoneFixtures.outOfOrder(), "changes out of order");
    ZoneOffset one = ZoneOffset.ofHours(1);
    var first = LocalDateTime.of(2000, 1, 1, 0, 0);
    assertRefused(ZoneRules.of(ZoneOffset.UTC, ZoneOffset.UTC, List.of(), List.of(
        ZoneOffsetTransition.of(first, ZoneOffset.UTC, one),
        ZoneOffsetTransition.of(first.plusHours(1), one, ZoneOffset.ofHours(2))), List.of()),
        "changes out of order");
    assertRefused(
        ZoneFixtures.brokenChain(), "a change's offset before is not the offset in force");
    assertRefused(ZoneFixtures.cyclePastTheLastYear(), "java.time threw DateTimeException");
    assertRefused(ZoneFixtures.gapOverNewYear(), "java.time differs at local time");
    assertRefused(ZoneFixtures.gapAtTheEndOfTheYear(), "a rule change outside its cycle at");
  }

  private static void assertRefused(ZoneRules rules, String reason) {
    ZoneData data = ZoneData.build(rules);
    assertFalse(data.served(), reason);
    assertTrue(data.check().failure().startsWith(reason), data.check().failure());
  }

  @Test
  @DisplayName("rules that an entry cannot hold are refused with a reason, and null rules throw")
  void refusesWhatItCannotHold() {
    refusesWhatItCannotHoldBody();
    assertEquals("rules",
        assertThrows(NullPointerException.class, () -> ZoneData.build(null)).getMessage());
  }

  /** The reason names the first difference, not one a little later. */
  @Test
  @DisplayName("the reason names the first difference from java.time")
  void theReasonNamesTheFirstDifference() {
    assertRefused(ZoneFixtures.outOfYear(), "java.time differs at instant 2001-01-01T00:00:00Z");
    assertRefused(ZoneFixtures.overlapBeforeNewYear(),
        "java.time differs at local time 2000-12-31T23:00");
  }

  /** The years that the build reads the rules for, at both ends of java.time's years. */
  @Test
  @DisplayName("rules at the first and the last year are served, or refused for the right reason")
  void theFirstAndTheLastYear() {
    // The year before this one is the least, and the build reads no year before that.
    ZoneData early = ZoneData.build(ZoneFixtures.storedToNewYear(Year.MIN_VALUE + 1));
    assertTrue(early.served(), early.check().failure());

    // In the least year the second before its start is no LocalDateTime. The build comes to it
    // before the end of that year, where the entry differs as it does in any other year.
    assertRefused(ZoneFixtures.overlapAtTheEndOfTheYear(2000),
        "java.time differs at local time 2000-12-31T23:59:59");
    assertRefused(ZoneFixtures.overlapAtTheEndOfTheYear(Year.MIN_VALUE),
        "java.time threw DateTimeException");

    // The year after the cycle is past the greatest one, and that is found before the entry is
    // compared, which would differ as in the test above.
    assertRefused(ZoneFixtures.outOfYear(Year.MAX_VALUE - 400),
        "java.time threw DateTimeException");
  }

  @Test
  @DisplayName("a zone with no change is served, with the one offset that java.time gives")
  void zonesWithNoChange() {
    long[] instants = {LEAST, 0, 1_751_328_000L, 1_893_456_000L, GREATEST};
    // The premise: java.time does not read rules that follow no stored change.
    assertEquals(20_700, ZoneFixtures.javaOffset(
        ZoneFixtures.rulesOnly(), Instant.parse("2030-07-01T00:00:00Z").getEpochSecond()));
    for (ZoneRules rules : List.of(ZoneFixtures.standardOnly(), ZoneFixtures.rulesOnly())) {
      ZoneData data = ZoneData.build(rules);
      assertTrue(data.served() && !data.fixed());
      assertEquals(0, data.size() + data.block());
      for (long instant : instants) {
        assertEquals(ZoneFixtures.javaOffset(rules, instant), data.offsetSecondsAt(instant));
      }
    }
    ZoneData fixed = ZoneData.build(ZoneOffset.ofHoursMinutes(5, 30).getRules());
    assertTrue(fixed.fixed() && fixed.served());
    assertNotNull(fixed.check());
    assertNull(fixed.check().failure());
    assertEquals(0, fixed.changes(Long.MIN_VALUE, Long.MAX_VALUE));
    long[] args = new long[5];
    fixed.toLocalArgs(0, 1, 2, args, 0);
    assertArrayEquals(new long[] {19_800, Long.MAX_VALUE, 0, Long.MAX_VALUE, 0}, args);
  }

  private static void cycleIsWholeWeeksBody() {
    assertEquals(146_097L * 86_400, ZoneData.CYCLE_SECONDS);
    assertEquals(0, 146_097 % 7);
    assertEquals(146_097,
        LocalDate.of(2400, 1, 1).toEpochDay() - LocalDate.of(2000, 1, 1).toEpochDay());
    // One stored change, none left of its year, and 400 years of three.
    ZoneData data = ZoneData.build(ZoneFixtures.threeRules());
    assertEquals(1201, data.size());
    assertEquals(12 * 1201 + 4, data.bytes());
  }

  @Test
  @DisplayName(
      "a cycle is 400 years in whole weeks, and an entry holds one cycle of yearly changes")
  void cycleIsWholeWeeks() {
    cycleIsWholeWeeksBody();
  }

  @Test
  @DisplayName("the offset at each stored change is the one that Instant.atZone gives")
  void answersAsTheRowPathDoes() {
    for (ZoneId zone : Inputs.hardZones()) {
      ZoneData data = ZoneData.build(zone.getRules());
      for (ZoneOffsetTransition change : zone.getRules().getTransitions()) {
        assertEquals(change.getInstant().atZone(zone).getOffset().getTotalSeconds(),
            data.offsetSecondsAt(change.toEpochSecond()), zone + " " + change);
      }
    }
  }
}

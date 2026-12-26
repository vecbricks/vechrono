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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.vecbricks.vechrono.Inputs.RuleSet;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** {@link ZoneData} on the local line against {@code java.time}, over every zone of the JVM. */
@DisplayName("ZoneDataLocalTest: ZoneData by local times")
class ZoneDataLocalTest {

  private static final long DAY = 86_400;
  private static final int STEPS = 8;
  private static final long YEAR_1900 = -2_208_988_800L;
  private static final long YEAR_2100 = 4_102_444_800L;

  static Map<String, Executable> faultCatchers() {
    var bodies = new LinkedHashMap<String, Executable>();
    bodies.put("zone.hiMinForMax", () -> atEveryWindow(Resolve.EARLIER));
    bodies.put("zone.keptLoForGap", () -> atEveryWindow(Resolve.KEPT));
    bodies.put("zone.laterAsEarlier", () -> atEveryWindow(Resolve.LATER));
    bodies.put("zone.gapEndLoForOverlap", () -> atEveryWindow(Resolve.GAP_END));
    bodies.put("zone.noClamp", ZoneDataLocalTest::endsOfALongBody);
    bodies.put("zone.offsetsStartAfter", ZoneDataLocalTest::changesOfTheTableBody);
    bodies.put("zone.skipC6", ZoneDataLocalTest::refusesWindowsThatMeetBody);
    var catchers = new LinkedHashMap<String, Executable>();
    bodies.forEach((name, body) ->
        catchers.put(name, () -> PlantedFaultTest.assertCaught(name, body)));
    return catchers;
  }

  // ---------------------------------------------------------------------------------------------
  // The arguments as toInstantArgs documents them, evaluated for one local time

  private static long instant(Resolve rule, long[] args, int first, long local, long kept) {
    int width = switch (rule) {
      case EARLIER, LATER -> 2;
      case GAP_END -> 3;
      case KEPT -> 4;
    };
    long x = local;
    if (rule == Resolve.GAP_END) {
      for (int i = first + 1; i < first + 1 + STEPS * width; i += width) {
        x = local >= args[i + 1] && local < args[i] ? args[i] : x;
      }
    }
    long offset = args[first];
    for (int i = first + 1; i < first + 1 + STEPS * width; i += width) {
      boolean fires = x >= args[i]
          || rule == Resolve.KEPT && x >= args[i + 1] && kept == args[i + 2];
      offset += fires ? args[i + width - 1] : 0;
    }
    return x - offset;
  }

  private static long expected(ZoneId zone, Resolve rule, long local, long kept) {
    var value = new Pair(local, 0);
    return (rule == Resolve.KEPT
        ? Oracle.toInstantKept(zone, value, ZoneOffset.ofTotalSeconds((int) kept))
        : Oracle.toInstant(zone, value, rule)).seconds();
  }

  /** Compares one local time, with the arguments of the day before it to the day after. */
  private static void compare(RuleSet set, ZoneData data, Resolve rule, long local, long kept,
      long[] args, List<String> wrong) {
    data.toInstantArgs(rule, local - DAY, local + DAY, STEPS, args, 0);
    long got = instant(rule, args, 0, local, kept);
    long expected = expected(ZoneId.of(set.id()), rule, local, kept);
    if (got != expected) {
      wrong.add(rule + " at " + local + (rule == Resolve.KEPT ? " kept " + kept : "")
          + " expected " + expected + " got " + got);
    }
  }

  /** The offsets worth keeping at change {@code r}: its two, and one that is neither. */
  private static long[] keptAt(ZoneData data, long r, Resolve rule) {
    int before = data.secondsOf(r);
    int other = before + 3600 > Inputs.MAX_OFFSET ? before - 3600 : before + 3600;
    return rule == Resolve.KEPT
        ? new long[] {before, data.secondsOf(r + 1), other} : new long[] {before};
  }

  /** Every edge of the window of change {@code r}, and its middle. */
  private static void aroundWindow(RuleSet set, ZoneData data, Resolve rule, long r, long[] args,
      List<String> wrong) {
    long lo = data.loOf(r);
    long hi = data.hiOf(r);
    for (long kept : keptAt(data, r, rule)) {
      for (long local : new long[] {
          lo - 1, lo, lo + 1, lo + (hi - lo) / 2, hi - 1, hi, hi + 1}) {
        compare(set, data, rule, local, kept, args, wrong);
      }
    }
  }

  private static void atEveryWindow(Resolve rule) {
    ZoneFixtures.eachSet(Inputs.sets(), (set, wrong) -> {
      ZoneData data = ZoneData.build(set.rules());
      long[] args = new long[1 + 4 * STEPS];
      for (int r = 0; r < data.size(); r++) {
        aroundWindow(set, data, rule, r, args, wrong);
      }
    });
  }

  // ---------------------------------------------------------------------------------------------

  @Test
  @DisplayName("each window is the gap or the overlap that java.time has there")
  void windowsAreGapsAndOverlaps() {
    ZoneFixtures.eachSet(ZoneFixtures.sets(), (set, wrong) -> {
      ZoneRules rules = set.rules();
      ZoneData data = ZoneData.build(rules);
      for (int r = 0; r < data.size(); r++) {
        int delta = data.secondsOf(r + 1) - data.secondsOf(r);
        long lo = data.loOf(r);
        long hi = data.hiOf(r);
        if (delta == 0 || hi - lo != Math.abs(delta)) {
          wrong.add("change " + r + " has the window " + lo + " to " + hi);
          continue;
        }
        for (long inside : new long[] {lo, hi - 1}) {
          var local = new Pair(inside, 0).local();
          if (rules.getValidOffsets(local).size() != (delta > 0 ? 0 : 2)
              || rules.getTransition(local).toEpochSecond() != data.atOf(r)) {
            wrong.add("inside the window of change " + r + " at " + local);
          }
        }
        for (long outside : new long[] {lo - 1, hi}) {
          if (rules.getValidOffsets(new Pair(outside, 0).local()).size() != 1) {
            wrong.add("outside the window of change " + r + " at " + outside);
          }
        }
      }
    });
  }

  @Test
  @DisplayName("EARLIER answers as atZone around every gap and overlap")
  void earlierIsAtZone() {
    atEveryWindow(Resolve.EARLIER);
  }

  @Test
  @DisplayName("LATER takes the later offset at every overlap, and is as java.time beside them")
  void laterIsTheLaterOffsetAtAnOverlap() {
    atEveryWindow(Resolve.LATER);
  }

  @Test
  @DisplayName("KEPT answers as ofLocal around every gap and overlap")
  void keptIsOfLocal() {
    atEveryWindow(Resolve.KEPT);
  }

  @Test
  @DisplayName(
      "GAP_END gives the instant of the change in every gap, and is as java.time beside them")
  void gapEndIsTheChange() {
    atEveryWindow(Resolve.GAP_END);
  }

  /** The rule by which java.time starts a day, over the two midnights nearest to each window. */
  @Test
  @DisplayName("GAP_END at midnight gives the instant of atStartOfDay, inside a gap too")
  void gapEndStartsTheDay() {
    var insideAGap = new AtomicInteger();
    ZoneFixtures.eachSet(Inputs.sets(), (set, wrong) -> {
      ZoneData data = ZoneData.build(set.rules());
      ZoneId zone = ZoneId.of(set.id());
      long[] args = new long[1 + 3 * STEPS];
      for (int r = 0; r < data.size(); r++) {
        for (long near : new long[] {data.loOf(r), data.hiOf(r)}) {
          long midnight = Math.floorDiv(near, DAY) * DAY;
          data.toInstantArgs(Resolve.GAP_END, midnight, midnight, STEPS, args, 0);
          long expected =
              new Pair(midnight, 0).local().toLocalDate().atStartOfDay(zone).toEpochSecond();
          if (instant(Resolve.GAP_END, args, 0, midnight, 0) != expected) {
            wrong.add("the day that starts at " + midnight);
          }
          boolean gap = data.secondsOf(r + 1) > data.secondsOf(r);
          insideAGap.addAndGet(
              gap && data.loOf(r) < midnight && midnight < data.hiOf(r) ? 1 : 0);
        }
      }
    });
    assertTrue(insideAGap.get() > 0, "no midnight is strictly inside a gap");
  }

  @Test
  @DisplayName("every rule matches java.time in later 400-year cycles and at far local times")
  void laterCyclesAndFarTimes() {
    long[] far = {-62_135_596_800L, -12_219_292_800L, 253_402_300_799L};
    ZoneFixtures.eachSet(Inputs.sets(), (set, wrong) -> {
      ZoneData data = ZoneData.build(set.rules());
      long[] args = new long[1 + 4 * STEPS];
      for (Resolve rule : Resolve.values()) {
        for (long r = data.size() - data.block(); r < data.size(); r++) {
          for (long cycles : new long[] {1, 10, 700}) {
            aroundWindow(set, data, rule, r + cycles * data.block(), args, wrong);
          }
        }
        for (long local : far) {
          compare(set, data, rule, local, 0, args, wrong);
        }
      }
    });
  }

  @Test
  @DisplayName("every rule matches java.time at random local times")
  void randomLocalTimes() {
    ZoneFixtures.eachSet(Inputs.sets(), (set, wrong) -> {
      ZoneData data = ZoneData.build(set.rules());
      var random = new SplittableRandom(ZoneFixtures.SEED + set.index());
      long[] args = new long[1 + 4 * STEPS];
      for (int i = 0; i < 20_000; i++) {
        long local = random.nextLong(2 * YEAR_1900, 2 * YEAR_2100);
        long kept = data.offsetSecondsAt(local);
        if (i % 2 == 0 && data.size() > 0) {
          int r = random.nextInt(data.size());
          local = random.nextLong(data.loOf(r) - 10_800, data.hiOf(r) + 10_800);
          kept = data.secondsOf(r + random.nextInt(2));
        }
        Resolve rule = Resolve.values()[i / 2 % Resolve.values().length];
        compare(set, data, rule, local, kept, args, wrong);
      }
    });
  }

  private static void endsOfALongBody() {
    long end = Long.MAX_VALUE - 2 * Inputs.MAX_OFFSET;
    long start = Long.MIN_VALUE + 2 * Inputs.MAX_OFFSET;
    long[] args = new long[1 + 2 * STEPS];
    for (RuleSet set : Inputs.sets()) {
      ZoneData data = ZoneData.build(set.rules());
      for (long[] range : new long[][] {{end, end + 1}, {start - 1, start}}) {
        assertEquals(ZoneData.MANY, data.localChanges(range[0], range[1]), set.id());
        assertEquals("a local range within 36 hours of an end of a long",
            assertThrows(IllegalArgumentException.class, () -> data.toInstantArgs(
                Resolve.EARLIER, range[0], range[1], STEPS, args, 0)).getMessage());
      }
      for (long local : new long[] {start, end}) {
        data.toInstantArgs(Resolve.EARLIER, local, local, STEPS, args, 0);
        long offset = local - instant(Resolve.EARLIER, args, 0, local, 0);
        assertTrue(Math.abs(offset) <= Inputs.MAX_OFFSET, set.id() + " at " + local);
      }
    }
  }

  @Test
  @DisplayName(
      "a local range within 36 hours of an end of a long is refused, and the next one is not")
  void endsOfALong() {
    endsOfALongBody();
  }

  /** The changes whose windows meet the range, by java.time's own walk. */
  private static int walk(ZoneRules rules, long least, long greatest) {
    int count = 0;
    long until = greatest + 2 * Inputs.MAX_OFFSET;
    var next = rules.nextTransition(Instant.ofEpochSecond(least - 2 * Inputs.MAX_OFFSET));
    while (next != null && next.toEpochSecond() <= until && count < ZoneData.MANY) {
      long before = next.toEpochSecond() + next.getOffsetBefore().getTotalSeconds();
      long after = next.toEpochSecond() + next.getOffsetAfter().getTotalSeconds();
      count += Math.max(before, after) > least && Math.min(before, after) <= greatest ? 1 : 0;
      next = rules.nextTransition(next.getInstant());
    }
    return greatest < least ? 0 : count;
  }

  @Test
  @DisplayName("localChanges counts the windows that java.time's own walk finds in the range")
  void localChangesCountsTheWindows() {
    ZoneFixtures.eachSet(ZoneFixtures.sets(), (set, wrong) -> {
      ZoneData data = ZoneData.build(set.rules());
      var random = new SplittableRandom(ZoneFixtures.SEED + set.index());
      var ranges = new ArrayList<long[]>();
      for (int i = 0; i < 200; i++) {
        ranges.add(new long[] {random.nextLong(2 * YEAR_1900, 2 * YEAR_2100),
            random.nextLong(2 * YEAR_1900, 2 * YEAR_2100)});
      }
      for (int i = 0; i < 20 && data.size() > 0; i++) {
        int r = random.nextInt(data.size());
        long lo = data.loOf(r);
        long hi = data.hiOf(r);
        ranges.addAll(List.of(new long[] {lo, lo}, new long[] {lo - 1, lo - 1},
            new long[] {hi, hi}, new long[] {hi - 1, hi - 1}, new long[] {hi, lo}));
      }
      for (long[] range : ranges) {
        int expected = walk(set.rules(), range[0], range[1]);
        if (data.localChanges(range[0], range[1]) != expected) {
          wrong.add(Arrays.toString(range) + " expected " + expected);
        }
      }
    });
  }

  /** The order of the numbers, which a caller reads by position. */
  @Test
  @DisplayName("the arguments of toInstant are in the documented order for each rule")
  void argumentsInTheirOrder() {
    ZoneData data = ZoneData.build(ZoneId.of("America/Los_Angeles").getRules());
    long least = 1_735_689_600L;
    long greatest = 1_767_139_200L;
    long none = Long.MAX_VALUE;
    long march2 = 1_741_485_600L;
    long march3 = 1_741_489_200L;
    long november1 = 1_762_045_200L;
    long november2 = 1_762_048_800L;
    assertEquals(2, data.localChanges(least, greatest));
    var expected = Map.of(
        Resolve.EARLIER, new long[] {-28_800, march3, 3600, november2, -3600, none, 0},
        Resolve.LATER, new long[] {-28_800, march3, 3600, november1, -3600, none, 0},
        Resolve.GAP_END, new long[] {-28_800, march3, march2, 3600,
            november2, november2, -3600, none, none, 0},
        Resolve.KEPT, new long[] {-28_800, march3, march3, -25_200, 3600,
            november2, november1, -28_800, -3600, none, none, 0, 0});
    expected.forEach((rule, numbers) -> {
      long[] framed = new long[numbers.length + 3];
      Arrays.fill(framed, -1);
      System.arraycopy(numbers, 0, framed, 2, numbers.length);
      long[] args = new long[framed.length];
      Arrays.fill(args, -1);
      data.toInstantArgs(rule, least, greatest, 3, args, 2);
      assertArrayEquals(framed, args, rule.name());
      assertThrows(IllegalArgumentException.class,
          () -> data.toInstantArgs(rule, least, greatest, 1, args, 2));
    });
    // The cap of localChanges must not hide changes that do not fit.
    assertThrows(IllegalArgumentException.class, () -> data.toInstantArgs(Resolve.EARLIER,
        0, 100 * YEAR_2100, ZoneData.MANY, new long[1 + 2 * ZoneData.MANY], 0));
  }

  private static void changesOfTheTableBody() {
    ZoneFixtures.eachSet(ZoneFixtures.sets(), (set, wrong) -> {
      ZoneData data = ZoneData.build(set.rules());
      var changes = new ArrayList<Long>();
      var offsets =
          new ArrayList<>(List.of(ZoneFixtures.javaOffset(set.rules(), YEAR_1900 - 1)));
      ZoneOffsetTransition next =
          set.rules().nextTransition(Instant.ofEpochSecond(YEAR_1900 - 1));
      while (next != null && next.toEpochSecond() < YEAR_2100) {
        changes.add(next.toEpochSecond());
        offsets.add(next.getOffsetAfter().getTotalSeconds());
        next = set.rules().nextTransition(next.getInstant());
      }
      if (!Arrays.equals(data.changesAt(YEAR_1900, YEAR_2100),
          changes.stream().mapToLong(Long::longValue).toArray())) {
        wrong.add("the changes of 1900 to 2100");
      }
      if (!Arrays.equals(data.changeOffsets(YEAR_1900, YEAR_2100),
          offsets.stream().mapToInt(Integer::intValue).toArray())) {
        wrong.add("the offsets of 1900 to 2100");
      }
      long least = Long.MIN_VALUE;
      if (data.changesAt(least, least + 1).length != 0
          || !Arrays.equals(data.changeOffsets(least, least + 1), new int[] {data.secondsOf(0)})
          || data.changesAt(YEAR_2100, YEAR_1900).length != 0) {
        wrong.add("a range with no change");
      }
      for (int r = 0; r < data.size(); r++) {
        long at = data.atOf(r);
        if (!Arrays.equals(data.changesAt(at, at + 1), new long[] {at})
            || data.changesAt(at - 1, at).length != 0) {
          wrong.add("a range that starts or ends at the change of " + at);
        }
      }
    });
  }

  @Test
  @DisplayName("the changes and the offsets from 1900 to 2100 are java.time's")
  void changesOfTheTable() {
    changesOfTheTableBody();
  }

  private static void refusesWindowsThatMeetBody() {
    ZoneData data = ZoneData.build(ZoneFixtures.meetingWindows());
    assertFalse(data.served());
    assertTrue(data.check().failure().startsWith("two windows share"), data.check().failure());
  }

  @Test
  @DisplayName("rules whose windows share local times are refused, and no zone of the JVM has such")
  void refusesWindowsThatMeet() {
    refusesWindowsThatMeetBody();
    long closest = Inputs.sets().stream().map(set -> ZoneData.build(set.rules()).check())
        .mapToLong(ZoneData.Check::closestWindowsSeconds).min().orElseThrow();
    System.out.println("closest windows: " + closest + " seconds of local time apart");
    assertTrue(closest > 0);
  }

  @Test
  @DisplayName("rules whose windows touch are served")
  void servesWindowsThatTouch() {
    ZoneData data = ZoneData.build(ZoneFixtures.touchingWindows());
    assertTrue(data.served(), data.check().failure());
    assertEquals(0, data.check().closestWindowsSeconds());
  }

  @Test
  @DisplayName("a rule that java.time reads for local times alone is refused")
  void refusesARuleReadForLocalTimesAlone() {
    ZoneData data = ZoneData.build(ZoneFixtures.ruleBeforeTheStoredChange());
    assertFalse(data.served());
    assertTrue(data.check().failure().startsWith("java.time differs at local time 2000-03-01"),
        data.check().failure());
  }

  @Test
  @DisplayName("a difference from java.time inside a second is found, and the rules are refused")
  void refusesARuleReadInsideASecond() {
    // The stored overlap ends at 08:00 and the rule's a second later. At both whole seconds
    // java.time has one offset, and between them two.
    ZoneRules rules = ZoneFixtures.ruleBeforeTheStoredChange(LocalTime.of(8, 0, 1));
    LocalDateTime end = LocalDateTime.of(2000, 3, 1, 8, 0);
    assertEquals(1, rules.getValidOffsets(end).size());
    assertEquals(2, rules.getValidOffsets(end.plusNanos(1)).size());
    assertEquals(1, rules.getValidOffsets(end.plusSeconds(1)).size());
    ZoneData data = ZoneData.build(rules);
    assertEquals("java.time differs at local time 2000-03-01T08:00:00.999999999",
        data.check().failure());
  }

  @Test
  @DisplayName("localChanges stops counting at its cap")
  void localChangesIsCapped() {
    ZoneData data = ZoneData.build(ZoneId.of("Europe/Paris").getRules());
    assertEquals(ZoneData.MANY, data.localChanges(0, 1_000_000_000_000L));
  }
}

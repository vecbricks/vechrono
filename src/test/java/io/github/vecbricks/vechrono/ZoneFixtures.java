/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static org.junit.jupiter.api.Assertions.fail;

import io.github.vecbricks.vechrono.Inputs.RuleSet;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Month;
import java.time.Year;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneOffsetTransitionRule.TimeDefinition;
import java.time.zone.ZoneOffsetTransitionRule;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.stream.LongStream;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;

/** The zone tests' rules: the running JVM's, and made-up ones for what no JDK's data holds. */
final class ZoneFixtures {

  /** The seed of every random draw; a failure prints it. */
  static final long SEED = Long.getLong("vechrono.zone.seed", 678L);

  private static final ZoneOffset STD = ZoneOffset.ofHoursMinutes(5, 45);
  private static final ZoneOffset DST = ZoneOffset.ofHoursMinutes(6, 45);
  private static final ZoneOffset DOUBLE = ZoneOffset.ofHoursMinutes(7, 45);

  private static final ZoneOffsetTransitionRule MARCH =
      rule(Month.MARCH, -1, DayOfWeek.SUNDAY, 2, STD, DST);
  private static final ZoneOffsetTransitionRule JUNE =
      rule(Month.JUNE, 1, DayOfWeek.SUNDAY, 2, DST, DOUBLE);
  private static final ZoneOffsetTransitionRule OCTOBER =
      rule(Month.OCTOBER, -1, DayOfWeek.SUNDAY, 3, DOUBLE, STD);

  private ZoneFixtures() {}

  private static ZoneOffsetTransitionRule rule(Month month, int day, DayOfWeek dayOfWeek,
      int hour, ZoneOffset before, ZoneOffset after) {
    return ZoneOffsetTransitionRule.of(month, day, dayOfWeek, LocalTime.of(hour, 0), false,
        TimeDefinition.WALL, STD, before, after);
  }

  private static ZoneRules yearly(ZoneOffsetTransitionRule... rules) {
    var stored = ZoneOffsetTransition.of(LocalDateTime.of(1990, 10, 28, 3, 0), DST, STD);
    return ZoneRules.of(STD, DST, List.of(), List.of(stored), List.of(rules));
  }

  // Rules the layout holds.

  /** Three changes a year, by day of week. */
  static ZoneRules threeRules() {
    return yearly(MARCH, JUNE, OCTOBER);
  }

  /** A change at the first second of each year, which is where a cycle of the rules starts. */
  static ZoneRules newYearRules() {
    return yearly(rule(Month.JANUARY, 1, null, 0, STD, DST),
        rule(Month.OCTOBER, -1, DayOfWeek.SUNDAY, 3, DST, STD));
  }

  /**
   * The last stored change ends at the first second of 2000 on the local line, so the rules are
   * read from 2000 on, where the first of them is that change again.
   */
  static ZoneRules storedToNewYear() {
    return storedToNewYear(2000);
  }

  /** The same with the stored change in {@code year}. */
  static ZoneRules storedToNewYear(int year) {
    var stored = ZoneOffsetTransition.of(LocalDateTime.of(year, 1, 1, 1, 0), DST, STD);
    return ZoneRules.of(STD, DST, List.of(), List.of(stored), List.of(
        rule(Month.JANUARY, 1, null, 1, DST, STD), rule(Month.JULY, 1, null, 2, STD, DST)));
  }

  /** The standard offset changes and the wall offset does not: not fixed, and no change. */
  static ZoneRules standardOnly() {
    ZoneOffset two = ZoneOffset.ofHours(2);
    var standard =
        ZoneOffsetTransition.of(LocalDateTime.of(2000, 1, 1, 0, 0), two, ZoneOffset.ofHours(3));
    return ZoneRules.of(two, two, List.of(standard), List.of(), List.of());
  }

  /** Yearly rules and no stored change, which java.time answers with the base offset alone. */
  static ZoneRules rulesOnly() {
    return ZoneRules.of(STD, STD, List.of(), List.of(), List.of(MARCH, JUNE, OCTOBER));
  }

  /** One change in the year 900,000, past a long of microseconds. */
  static ZoneRules farChange() {
    var far = ZoneOffsetTransition.of(LocalDateTime.of(900_000, 1, 1, 0, 0), STD, DST);
    return ZoneRules.of(STD, STD, List.of(), List.of(far), List.of());
  }

  /** A gap from 02:00 to 03:00, and an overlap from 03:00 to 04:00 of the same day. */
  static ZoneRules touchingWindows() {
    ZoneOffset one = ZoneOffset.ofHours(1);
    var gap =
        ZoneOffsetTransition.of(LocalDateTime.of(2000, 3, 26, 2, 0), ZoneOffset.UTC, one);
    var back =
        ZoneOffsetTransition.of(LocalDateTime.of(2000, 3, 26, 4, 0), one, ZoneOffset.UTC);
    return ZoneRules.of(ZoneOffset.UTC, ZoneOffset.UTC, List.of(), List.of(gap, back), List.of());
  }

  /** Eight changes, each by an odd number of seconds, a year apart. */
  static ZoneRules eightOddChanges() {
    ZoneOffset odd = ZoneOffset.ofTotalSeconds(3601);
    var changes = new ArrayList<ZoneOffsetTransition>();
    for (int i = 0; i < 8; i++) {
      ZoneOffset before = i % 2 == 0 ? ZoneOffset.UTC : odd;
      changes.add(ZoneOffsetTransition.of(LocalDateTime.of(2000 + i, 3, 1, 12, 0), before,
          i % 2 == 0 ? odd : ZoneOffset.UTC));
    }
    return ZoneRules.of(ZoneOffset.UTC, ZoneOffset.UTC, List.of(), changes, List.of());
  }

  /**
   * Local times in nanoseconds: both ends of a range, and around, in and past each gap and overlap
   * inside it.
   */
  static long[] nanosOf(ZoneData data, long least, long greatest) {
    long unit = Shape.NANOS.perSecond;
    LongStream.Builder nanos = LongStream.builder();
    LongStream.of(least, least + 1, greatest - 1, greatest).forEach(nanos);
    for (int r = 0; r < data.size(); r++) {
      long lo = data.loOf(r);
      long hi = data.hiOf(r);
      if (lo > Math.ceilDiv(least, unit) && hi < Math.floorDiv(greatest, unit)) {
        LongStream.of(lo * unit - 1, lo * unit, (lo + hi) / 2 * unit, hi * unit - 1, hi * unit)
            .forEach(nanos);
      }
    }
    return nanos.build().toArray();
  }

  // Rules the layout must refuse.

  /** A change at UTC midnight of a year that java.time reads in the year before. */
  static ZoneRules outOfYear() {
    return outOfYear(2000);
  }

  /** The same with the stored change in {@code year}. */
  static ZoneRules outOfYear(int year) {
    ZoneOffset std = ZoneOffset.ofHours(-1);
    ZoneOffset dst = ZoneOffset.UTC;
    var stored = ZoneOffsetTransition.of(LocalDateTime.of(year, 7, 1, 0, 0), dst, std);
    return ZoneRules.of(std, dst, List.of(), List.of(stored), List.of(
        ZoneOffsetTransitionRule.of(Month.JANUARY, 1, null, LocalTime.MIDNIGHT, false,
            TimeDefinition.UTC, std, std, dst),
        ZoneOffsetTransitionRule.of(Month.JULY, 1, null, LocalTime.MIDNIGHT, false,
            TimeDefinition.UTC, std, dst, std)));
  }

  static ZoneRules outOfOrder() {
    return yearly(OCTOBER, JUNE, MARCH);
  }

  /** A rule that starts from another offset than the one before it left. */
  static ZoneRules brokenChain() {
    return yearly(rule(Month.MARCH, -1, DayOfWeek.SUNDAY, 2, DOUBLE, DST), JUNE, OCTOBER);
  }

  /** Two rules in a row that end at the same offset, and only the first of them starts right. */
  static ZoneRules repeatedChange() {
    return yearly(rule(Month.MARCH, -1, DayOfWeek.SUNDAY, 2, STD, DST),
        rule(Month.JUNE, 1, DayOfWeek.SUNDAY, 2, STD, DST),
        rule(Month.OCTOBER, -1, DayOfWeek.SUNDAY, 3, DST, STD));
  }

  /** A gap in the last night of each year, before or over its midnight. */
  private static ZoneRules yearEndGap(LocalTime time, boolean endOfDay) {
    var stored = ZoneOffsetTransition.of(LocalDateTime.of(2000, 6, 1, 3, 0), DST, STD);
    return ZoneRules.of(STD, DST, List.of(), List.of(stored), List.of(
        rule(Month.JUNE, 1, null, 3, DST, STD),
        ZoneOffsetTransitionRule.of(Month.DECEMBER, 31, null, time, endOfDay,
            TimeDefinition.WALL, STD, STD, DST)));
  }

  /**
   * A gap from 23:30 to 00:30. For a local time after midnight java.time reads the rules of the
   * new year, so it sees no gap there.
   */
  static ZoneRules gapOverNewYear() {
    return yearEndGap(LocalTime.of(23, 30), false);
  }

  /** A rule of 31 December at 24:00, whose change is the first second of the next cycle's year. */
  static ZoneRules gapAtTheEndOfTheYear() {
    return yearEndGap(LocalTime.MIDNIGHT, true);
  }

  /**
   * An overlap in the last hour of each year, by a rule of 1 January. For a local time before
   * midnight java.time reads the rules of the old year, so it sees no overlap there.
   */
  static ZoneRules overlapBeforeNewYear() {
    var stored = ZoneOffsetTransition.of(LocalDateTime.of(2000, 7, 1, 2, 0), STD, DST);
    return ZoneRules.of(STD, STD, List.of(), List.of(stored), List.of(
        rule(Month.JANUARY, 1, null, 0, DST, STD), rule(Month.JULY, 1, null, 2, STD, DST)));
  }

  /**
   * An overlap in the last hour of each year, by a rule of 31 December. In {@code year} a stored
   * change is at the same instant, so the entry holds that one and leaves the rule's out, and
   * java.time still reads the rule's overlap for the local times after the stored gap.
   */
  static ZoneRules overlapAtTheEndOfTheYear(int year) {
    ZoneOffset before = ZoneOffset.ofHoursMinutes(4, 45);
    var stored = ZoneOffsetTransition.of(LocalDateTime.of(year, 12, 31, 22, 0), before, STD);
    return ZoneRules.of(STD, before, List.of(), List.of(stored), List.of(
        rule(Month.JUNE, 1, null, 3, STD, DST),
        ZoneOffsetTransitionRule.of(Month.DECEMBER, 31, null, LocalTime.MIDNIGHT, true,
            TimeDefinition.WALL, STD, DST, STD)));
  }

  /** A gap to 03:00, and an overlap from 02:30 to 03:30 of the same day. */
  static ZoneRules meetingWindows() {
    ZoneOffset one = ZoneOffset.ofHours(1);
    ZoneOffset two = ZoneOffset.ofHours(2);
    var gap = ZoneOffsetTransition.of(LocalDateTime.of(2000, 3, 26, 2, 0), one, two);
    var back = ZoneOffsetTransition.of(LocalDateTime.of(2000, 3, 26, 3, 30), two, one);
    return ZoneRules.of(one, one, List.of(), List.of(gap, back), List.of());
  }

  /** A rule's change four hours after the stored one on the local line, and before it in time. */
  static ZoneRules ruleBeforeTheStoredChange() {
    return ruleBeforeTheStoredChange(LocalTime.NOON);
  }

  /**
   * The stored change is an overlap that ends at 08:00 on 1 March of 2000. That day's rule makes
   * an overlap of five hours that ends at {@code time}, at an instant before the stored one.
   */
  static ZoneRules ruleBeforeTheStoredChange(LocalTime time) {
    ZoneOffset one = ZoneOffset.ofHours(1);
    ZoneOffset five = ZoneOffset.ofHours(5);
    var stored =
        ZoneOffsetTransition.of(LocalDateTime.of(2000, 3, 1, 8, 0), one, ZoneOffset.UTC);
    return ZoneRules.of(ZoneOffset.UTC, one, List.of(), List.of(stored), List.of(
        ZoneOffsetTransitionRule.of(Month.MARCH, 1, null, time, false,
            TimeDefinition.WALL, ZoneOffset.UTC, five, ZoneOffset.UTC),
        ZoneOffsetTransitionRule.of(Month.OCTOBER, 1, null, LocalTime.NOON, false,
            TimeDefinition.WALL, ZoneOffset.UTC, ZoneOffset.UTC, five)));
  }

  /** Yearly rules whose cycle of 400 years ends past the last year of java.time. */
  static ZoneRules cyclePastTheLastYear() {
    var stored =
        ZoneOffsetTransition.of(LocalDateTime.of(Year.MAX_VALUE - 399, 10, 28, 3, 0), DST, STD);
    return ZoneRules.of(STD, DST, List.of(), List.of(stored), List.of(MARCH, JUNE, OCTOBER));
  }

  // ---------------------------------------------------------------------------------------------

  /** The JVM's sets of rules, and the made-up ones that are served. */
  static List<RuleSet> sets() {
    var sets = new ArrayList<>(Inputs.sets());
    sets.add(new RuleSet(sets.size(), "made-up/three-rules", threeRules(), List.of()));
    sets.add(new RuleSet(sets.size(), "made-up/new-year-rules", newYearRules(), List.of()));
    sets.add(new RuleSet(sets.size(), "made-up/stored-to-new-year", storedToNewYear(), List.of()));
    sets.add(new RuleSet(sets.size(), "made-up/standard-only", standardOnly(), List.of()));
    sets.add(new RuleSet(sets.size(), "made-up/far-change", farChange(), List.of()));
    return sets;
  }

  static int javaOffset(ZoneRules rules, long epochSecond) {
    return rules.getOffset(Instant.ofEpochSecond(epochSecond)).getTotalSeconds();
  }

  /** Runs {@code body} over the sets in parallel; it adds a line for each wrong answer. */
  static void eachSet(List<RuleSet> sets, BiConsumer<RuleSet, List<String>> body) {
    List<String> wrong = Collections.synchronizedList(new ArrayList<>());
    sets.parallelStream().forEach(set -> {
      var lines = new ArrayList<String>();
      body.accept(set, lines);
      lines.stream().limit(3).forEach(line -> wrong.add(set.id() + ": " + line));
    });
    if (!wrong.isEmpty()) {
      fail(wrong.size() + " wrong answers with tzdb " + Inputs.tzdb()
          + " and -Dvechrono.zone.seed=" + SEED + ", the first of them:\n"
          + String.join("\n", wrong.subList(0, Math.min(10, wrong.size()))));
    }
  }

  /** The shapes that hold every second from {@code least} to {@code greatest}, with room. */
  static List<Shape> shapes(long least, long greatest) {
    long room = 4 * 86_400;
    return Arrays.stream(Shape.values())
        .filter(shape -> least - room > Long.MIN_VALUE / shape.perSecond
            && greatest + room < Long.MAX_VALUE / shape.perSecond)
        .toList();
  }

  /** The steps of a range of seconds, both ends included; a count of -1 is the least. */
  static ZoneSteps zoneSteps(ZoneData zone, Shape shape, long least, long greatest, int count) {
    long from = Math.multiplyExact(least, shape.perSecond);
    long to = Math.multiplyExact(greatest, shape.perSecond) + shape.perSecond - 1;
    return switch (shape) {
      case SECONDS -> count < 0 ? ZoneSteps.of(zone, from, to)
          : ZoneSteps.of(zone, from, to, count);
      case MICROS -> count < 0 ? ZoneSteps.ofMicros(zone, from, to)
          : ZoneSteps.ofMicros(zone, from, to, count);
      case NANOS -> count < 0 ? ZoneSteps.ofNanos(zone, from, to)
          : ZoneSteps.ofNanos(zone, from, to, count);
    };
  }

  /** The steps of a range of local seconds, both ends included; a count of -1 is the least. */
  static LocalSteps localSteps(
      ZoneData zone, Shape shape, Resolve rule, long least, long greatest, int count) {
    long from = Math.multiplyExact(least, shape.perSecond);
    long to = Math.multiplyExact(greatest, shape.perSecond) + shape.perSecond - 1;
    return switch (shape) {
      case SECONDS -> count < 0 ? LocalSteps.of(zone, rule, from, to)
          : LocalSteps.of(zone, rule, from, to, count);
      case MICROS -> count < 0 ? LocalSteps.ofMicros(zone, rule, from, to)
          : LocalSteps.ofMicros(zone, rule, from, to, count);
      case NANOS -> count < 0 ? LocalSteps.ofNanos(zone, rule, from, to)
          : LocalSteps.ofNanos(zone, rule, from, to, count);
    };
  }

  /** {@code toInstant} of the rule and the unit of {@code steps}; all lanes for a null mask. */
  static LongVector toInstant(LongVector x, LocalSteps steps, VectorMask<Long> live) {
    boolean gapEnd = steps.rule() == Resolve.GAP_END;
    return switch (steps.unit()) {
      case SECONDS -> gapEnd
          ? live == null ? VChrono.toInstantGapEnd(x, steps)
              : VChrono.toInstantGapEnd(x, steps, live)
          : live == null ? VChrono.toInstant(x, steps) : VChrono.toInstant(x, steps, live);
      case MICROS -> gapEnd
          ? live == null ? VChrono.toInstantGapEndMicros(x, steps)
              : VChrono.toInstantGapEndMicros(x, steps, live)
          : live == null ? VChrono.toInstantMicros(x, steps)
              : VChrono.toInstantMicros(x, steps, live);
      case NANOS -> gapEnd
          ? live == null ? VChrono.toInstantGapEndNanos(x, steps)
              : VChrono.toInstantGapEndNanos(x, steps, live)
          : live == null ? VChrono.toInstantNanos(x, steps)
              : VChrono.toInstantNanos(x, steps, live);
    };
  }
}

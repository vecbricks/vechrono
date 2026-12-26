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
import static io.github.vecbricks.vechrono.InstantVectorTest.over;
import static io.github.vecbricks.vechrono.InstantVectorTest.refused;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.vecbricks.vechrono.ZoneOffsets.Form;
import java.lang.management.ManagementFactory;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * {@code LocalDateTimeVector.ofInstant} against {@code LocalDateTime.ofInstant}, row by row. Each
 * form gives the same answers, so the tests also hold the form that a call took.
 */
@DisplayName("OfInstantTest: LocalDateTimeVector.ofInstant")
class OfInstantTest {

  private static final ZoneId LOS_ANGELES = ZoneId.of("America/Los_Angeles");
  private static final long Y1900 = -2_208_988_800L;
  private static final long Y2100 = 4_102_444_800L;
  private static final long MIN = LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC);
  private static final long MAX = LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC);

  static Map<String, Executable> faultCatchers() {
    var catchers = new LinkedHashMap<String, Executable>();
    Map.<String, Executable>of(
        // The steps refuse a ninth change, so the call throws.
        "offsets.nineChanges",
        () -> assertDoesNotThrow(() -> new OfInstantTest().stepsUpToEightChanges()),
        "offsets.tableUncovered", () -> new OfInstantTest().tableFrom1900To2100(),
        "offsets.zoneKept", () -> new OfInstantTest().zonesInTurn())
        .forEach((fault, check) ->
            catchers.put(fault, () -> PlantedFaultTest.assertCaught(fault, check)));
    return catchers;
  }

  private static LocalDateTimeVector made(int length) {
    return LocalDateTimeVector.wrap(new long[length], new long[length]);
  }

  /** A call that took {@code form}, or null for one with no valid row, which takes none. */
  private static void check(ZoneRules rules, InstantVector in, LocalDateTimeVector to, Form form) {
    long[] second = in.secondArray().clone();
    long[] nano = in.nanoArray().clone();
    long[] valid = in.validArray() == null ? null : in.validArray().clone();
    assertSame(to, LocalDateTimeVector.ofInstant(in, rules, to));
    if (form != null) {
      assertEquals(form, Rows.workspace().offsets.form(), "the form");
    }
    boolean any = false;
    for (int i = 0; i < second.length; i++) {
      assertEquals(on(valid, i), on(to.validArray(), i), "row " + i);
      if (on(valid, i)) {
        any = true;
        Instant instant = Instant.ofEpochSecond(second[i], nano[i]);
        assertEquals(
            LocalDateTime.ofEpochSecond(second[i], (int) nano[i], rules.getOffset(instant)),
            LocalDateTime.ofEpochSecond(
                to.secondArray()[i], (int) to.nanoArray()[i], ZoneOffset.UTC),
            "row " + i + ", " + instant);
      }
    }
    assertEquals(form == null, !any);
  }

  /** Rows drawn from the range, its two ends and the seconds beside each change among them. */
  private static long[] draw(
      SplittableRandom random, ZoneRules rules, long least, long greatest, int length) {
    long[] second = random.longs(length, least, greatest + 1).toArray();
    long[] changes = Zones.of(rules).changesAt(Math.max(least, Y1900), Math.min(greatest, Y2100));
    for (int i = 2; i < length && changes.length > 0; i += 3) {
      long beside = changes[random.nextInt(changes.length)] - random.nextInt(2);
      second[i] = Math.clamp(beside, least, greatest);
    }
    if (length > 1) {
      second[0] = least;
      second[length - 1] = greatest;
    }
    return second;
  }

  private static void ends(ZoneRules rules, long least, long greatest, Form form) {
    long[] second = draw(new SplittableRandom(ZoneFixtures.SEED), rules, least, greatest, 67);
    check(rules, InstantVector.wrap(second, new long[67]), made(67), form);
  }

  /** Two rows or more take the form of the range; one row always takes steps. */
  @Test
  @DisplayName("ofInstant matches java.time across lengths, bitmaps and forms")
  void everyLengthAndForm() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    ZoneRules rules = LOS_ANGELES.getRules();
    for (Form form : Form.values()) {
      long least = form == Form.ROWS ? Y1900 - 400_000_000L : 0;
      long greatest = form == Form.STEPS ? 100_000_000L : 1L << 31;
      for (int length : LENGTHS) {
        for (long[] valid : bitmaps(random, length)) {
          long[] second = draw(random, rules, least, greatest, length);
          if (length > 1 && valid != null && valid[0] != 0) {
            valid[0] |= 1;
            valid[(length - 1) / 64] |= 1L << (length - 1) % 64;
          }
          long[] nano = random.longs(length, 0, 1_000_000_000).toArray();
          var in = over(second, nano, valid);
          boolean any = IntStream.range(0, length).anyMatch(i -> on(valid, i));
          Form taken = !any ? null : length == 1 ? Form.STEPS : form;
          check(rules, in, made(length), taken);
          var own = LocalDateTimeVector.ofInstant(in, LOS_ANGELES);
          assertNotSame(in.secondArray(), own.secondArray());
          assertEquals(valid == null, own.validArray() == null);
          // The result shares the words of its input.
          check(rules, in, LocalDateTimeVector.wrap(second, nano, new long[] {0, 0, 0}), taken);
        }
      }
    }
  }

  @Test
  @DisplayName("up to eight changes take the steps, and more take the table")
  void stepsUpToEightChanges() {
    for (String id : List.of("America/Los_Angeles", "Europe/Berlin", "Australia/Lord_Howe")) {
      ZoneRules rules = ZoneId.of(id).getRules();
      long[] changes = Zones.of(rules).changesAt(1_000_000_000L, 1_500_000_000L);
      for (int count = 0; count <= 10; count++) {
        long greatest = changes[count] - 1;
        ends(rules, changes[0] - 1, greatest, count <= 8 ? Form.STEPS : Form.TABLE);
      }
    }
  }

  @Test
  @DisplayName("the table serves 1900 to 2099, and other ranges go by steps or by rows")
  void tableFrom1900To2100() {
    ZoneRules rules = LOS_ANGELES.getRules();
    ends(rules, Y1900, Y2100 - 1, Form.TABLE);
    ends(rules, Y1900 - 1, Y2100 - 1, Form.ROWS);
    ends(rules, Y1900, Y2100, Form.ROWS);
    ends(rules, 0, Y2100 + 1_000_000_000L, Form.ROWS);
    ends(rules, -4_000_000_000L, 0, Form.ROWS);
    // A few changes take steps, wherever they are.
    ends(rules, Y2100 + 1_000_000_000L, Y2100 + 1_050_000_000L, Form.STEPS);
    ends(ZoneOffset.ofHours(-7).getRules(), MIN / 2, MAX / 2, Form.STEPS);
  }

  /** Rules that no table and no steps can hold, and ones that ZoneData does not serve. */
  @Test
  @DisplayName("rules that neither a table nor steps can hold are answered a row at a time")
  void rowsForTheRulesThatNothingElseServes() {
    var changes = new ArrayList<ZoneOffsetTransition>();
    ZoneOffset one = ZoneOffset.ofHours(1);
    for (int i = 0; i < 12; i++) {
      ZoneOffset before = i % 2 == 0 ? ZoneOffset.UTC : one;
      changes.add(ZoneOffsetTransition.of(
          LocalDateTime.ofEpochSecond(946_684_800L + 20_000 * i, 0, before), before,
          i % 2 == 0 ? one : ZoneOffset.UTC));
    }
    var close = ZoneRules.of(ZoneOffset.UTC, ZoneOffset.UTC, List.of(), changes, List.of());
    assertTrue(ZoneData.build(close).served());
    assertFalse(ZoneTable.has(Zones.of(close)));
    ends(close, 946_684_000L, 947_000_000L, Form.ROWS);
    ends(close, 946_684_000L, 946_750_000L, Form.STEPS);
    ZoneRules broken = ZoneFixtures.outOfYear();
    assertFalse(Zones.of(broken).served());
    long[] second = new SplittableRandom(ZoneFixtures.SEED).longs(67, 0, 1L << 32).toArray();
    // Its entry is wrong only at the change that java.time reads in the year before.
    second[33] = Instant.parse("2001-01-01T00:00:00Z").getEpochSecond();
    assertNotEquals(broken.getOffset(Instant.ofEpochSecond(second[33])).getTotalSeconds(),
        Zones.of(broken).offsetSecondsAt(second[33]));
    check(broken, InstantVector.wrap(second, new long[67]), made(67), Form.ROWS);
  }

  /** A thread keeps the last zone, and the steps of its last call. */
  @Test
  @DisplayName("calls for one zone after another each use their own zone")
  void zonesInTurn() {
    for (int i = 0; i < 2; i++) {
      for (String id : List.of("America/Los_Angeles", "Asia/Kolkata", "+05:45", "Z",
          "Pacific/Apia", "America/Los_Angeles", "US/Pacific")) {
        ZoneRules rules = ZoneId.of(id).getRules();
        ends(rules, 1_300_000_000L, 1_400_000_000L, Form.STEPS);
        ends(rules, 1_300_000_000L, 1_310_000_000L, Form.STEPS);
      }
    }
  }

  /** An {@code Instant} reaches a year further than a {@code LocalDateTime} either way. */
  @Test
  @DisplayName("the first valid row that LocalDateTime cannot hold throws, and nothing is written")
  void firstRowThatThrows() {
    for (String id : List.of("Z", "+18:00", "-18:00", "America/Los_Angeles")) {
      ZoneId zone = ZoneId.of(id);
      for (long end : new long[] {MIN, MAX}) {
        for (int beside : new int[] {-64_801, -64_800, -28_801, -28_800, -28_378, -28_377, -25_200,
            -1, 0, 1, 25_200, 28_377, 28_378, 28_799, 28_800, 64_800, 64_801}) {
          long[] second = {0, end + beside, 5, end + beside};
          long[] nano = {0, 999_999_999, 0, 0};
          var in = InstantVector.wrap(second, nano);
          // What a row would write differs from all of these.
          long[] before = {9, 9, 9, 9};
          var to = LocalDateTimeVector.wrap(before.clone(), before.clone(), new long[] {2});
          try {
            LocalDateTime.ofInstant(Instant.ofEpochSecond(second[1], nano[1]), zone);
            check(zone.getRules(), in, to, id.contains("/") ? Form.ROWS : Form.STEPS);
          } catch (DateTimeException e) {
            var thrown = assertThrows(
                DateTimeException.class, () -> LocalDateTimeVector.ofInstant(in, zone, to));
            assertEquals("row 1, " + second[1] + " s and 999999999 ns: " + e.getMessage(),
                thrown.getMessage());
            assertArrayEquals(before, to.secondArray());
            assertArrayEquals(before, to.nanoArray());
            assertArrayEquals(new long[] {2}, to.validArray());
            // The rows that throw are not valid.
            check(zone.getRules(), InstantVector.wrap(second, nano, new long[] {5}), to,
                Form.STEPS);
          }
        }
      }
    }
  }

  @Test
  @DisplayName("the benchmark's rows match java.time, each by the form it is meant to time")
  void theBenchmarksRowsAnswerAsJavaTime() {
    for (var taken : Map.of("fixed", Form.STEPS, "year", Form.STEPS, "fouryears", Form.STEPS,
        "century", Form.TABLE, "millennium", Form.ROWS).entrySet()) {
      var benchmark = new OfInstantBenchmark();
      benchmark.inputs = taken.getKey();
      benchmark.setUp();
      LocalDateTime[] want = benchmark.ofInstantOfInstants();
      for (var got : List.of(benchmark.ofInstantNewResult(), benchmark.ofInstantPreferred())) {
        assertEquals(taken.getValue(), Rows.workspace().offsets.form(), taken.getKey());
        for (int i = 0; i < want.length; i++) {
          assertEquals(want[i], LocalDateTime.ofEpochSecond(
              got.secondArray()[i], (int) got.nanoArray()[i], ZoneOffset.UTC));
        }
      }
    }
  }

  @Test
  @DisplayName("a result has a bitmap of its own; a wrong length or a null zone is refused")
  void bitmapsLengthsAndNulls() {
    var in = InstantVector.wrap(new long[3], new long[3], new long[] {~2L});
    var got = LocalDateTimeVector.ofInstant(in, LOS_ANGELES);
    assertArrayEquals(new long[] {5}, got.validArray());
    assertArrayEquals(new long[] {~2L}, in.validArray());
    var all = InstantVector.wrap(new long[3], new long[3]);
    assertNull(LocalDateTimeVector.ofInstant(all, LOS_ANGELES).validArray());
    LocalDateTimeVector.ofInstant(all, LOS_ANGELES, got);
    assertArrayEquals(new long[] {7}, got.validArray());
    refused("result has 2 rows, not 3", IllegalArgumentException.class,
        () -> LocalDateTimeVector.ofInstant(in, LOS_ANGELES, made(2)));
    var none = InstantVector.wrap(new long[0], new long[0]);
    assertThrows(
        NullPointerException.class, () -> LocalDateTimeVector.ofInstant(none, (ZoneId) null));
  }

  /**
   * The zones and the ranges follow each other in one thread, as a caller's do. A method that C2
   * calls in place of inlining it at a step that seldom ran shows only then.
   */
  @Test
  @DisplayName("a call allocates nothing after warm-up, for each zone and range")
  @Tag("alone")
  void aCallAllocatesNothing() {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    assumeTrue(bean.isThreadAllocatedMemorySupported());
    long id = Thread.currentThread().threadId();
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (ZoneId zone : List.of(LOS_ANGELES, ZoneOffset.ofHours(-7))) {
      for (long greatest : new long[] {1000, 40_000_000, 100_000_000, 1L << 31, Y2100 + 1}) {
        long[] second = draw(random, zone.getRules(), 0, greatest, 67);
        var in = InstantVector.wrap(second, new long[67]);
        LocalDateTimeVector to = made(67);
        // The JIT compiles beside this thread, so the calls run until it is done or time is up.
        long until = System.nanoTime() + 5_000_000_000L;
        long allocated;
        do {
          long before = bean.getThreadAllocatedBytes(id);
          for (int i = 0; i < 1000; i++) {
            LocalDateTimeVector.ofInstant(in, zone, to);
          }
          allocated = bean.getThreadAllocatedBytes(id) - before;
        } while (allocated > 8192 && System.nanoTime() < until);
        // The reading itself may allocate a little; a call that allocates adds 16 bytes or more.
        assertTrue(allocated <= 8192, zone + " to " + greatest + ", "
            + Rows.workspace().offsets.form() + ": 1000 calls allocated " + allocated);
      }
    }
  }
}

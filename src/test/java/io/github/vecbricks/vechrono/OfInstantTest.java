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
import java.util.Arrays;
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
        "offsets.farUnsearched", () -> new OfInstantTest().farRowsAmongNearOnes(),
        "offsets.firstBitmap", () -> new OfInstantTest().farRowsUnderAnotherBitmapInEachBlock(),
        "offsets.wholeBlockUnwritten",
        () -> new OfInstantTest().blocksOnBothSidesOfTheShortLimit(),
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
        LocalDateTime want =
            LocalDateTime.ofEpochSecond(second[i], (int) nano[i], rules.getOffset(instant));
        // The words themselves, since a wrong one need not be a LocalDateTime's.
        assertEquals(
            want.toEpochSecond(ZoneOffset.UTC), to.secondArray()[i], "row " + i + ", " + instant);
        assertEquals(want.getNano(), to.nanoArray()[i], "row " + i + ", " + instant);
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
      long least = switch (form) {
        case STEPS, TABLE -> 0;
        case BLOCKS -> Y1900 - 400_000_000L;
        case ROWS -> Y2100;
      };
      long greatest = switch (form) {
        case STEPS -> 100_000_000L;
        case TABLE, BLOCKS -> 1L << 31;
        case ROWS -> Y2100 + (1L << 31);
      };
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
  @DisplayName("the table serves 1900 to 2099, and other ranges go by blocks, steps or rows")
  void tableFrom1900To2100() {
    ZoneRules rules = LOS_ANGELES.getRules();
    ends(rules, Y1900, Y2100 - 1, Form.TABLE);
    ends(rules, Y1900 - 1, Y2100 - 1, Form.BLOCKS);
    ends(rules, Y1900, Y2100, Form.BLOCKS);
    ends(rules, 0, Y2100 + 1_000_000_000L, Form.BLOCKS);
    ends(rules, -4_000_000_000L, 0, Form.BLOCKS);
    // A range with none of the table's years.
    ends(rules, Y2100, Y2100 + 1_000_000_000L, Form.ROWS);
    // A few changes take steps, wherever they are.
    ends(rules, Y2100 + 1_000_000_000L, Y2100 + 1_050_000_000L, Form.STEPS);
    ends(ZoneOffset.ofHours(-7).getRules(), MIN / 2, MAX / 2, Form.STEPS);
  }

  /** A local time of year {@code year}, in July, where Los Angeles is 7 hours behind UTC. */
  private static long july(int year) {
    return LocalDateTime.of(year, 7, 1, 12, 0).toEpochSecond(ZoneOffset.UTC);
  }

  /**
   * Instants outside the table's years: each but the last differs in its offset from the end of the
   * table, which the loop over vectors reads for it, so a row that is not searched for is wrong.
   */
  private static final long[] FAR = {july(9999), july(2150), july(1800), july(-5000),
      july(2100), Y2100, Y1900 - 1, MIN / 2, MAX / 2};

  private static final int BLOCK = ZoneOffsets.BLOCK;

  /** Where the far rows of an array of {@code length} rows are. */
  private enum Far {
    ONE, ENDS, ONE_A_VECTOR, HALF, MOST, ALL_BUT_ONE, A_BLOCK;

    boolean at(int i, int length) {
      return switch (this) {
        case ONE -> i == length / 2;
        case ENDS -> i == 0 || i >= length - 2 || i % BLOCK == 0 || i % BLOCK == BLOCK - 1;
        case ONE_A_VECTOR -> i % 8 == 3;
        case HALF -> i % 2 == 0;
        case MOST -> i % 8 != 0;
        case ALL_BUT_ONE -> i != length / 3;
        case A_BLOCK -> i < BLOCK;
      };
    }
  }

  /** The rows inside the table's years lie in {@code least} to {@code greatest}. */
  private static long[] among(SplittableRandom random, ZoneRules rules, long least,
      long greatest, int length, Far far) {
    long[] second = draw(random, rules, least, greatest, length);
    for (int i = 0; i < length; i++) {
      if (far.at(i, length)) {
        second[i] = FAR[random.nextInt(FAR.length)];
      }
    }
    return second;
  }

  /** No zone of the JDK has 9 changes before 1900, so no call shows the lower end. */
  @Test
  @DisplayName("a range meets the table's years from their first second to their last")
  void aRangeMeetsTheTablesYears() {
    assertTrue(ZoneTable.meetsSeconds(Y1900 - 9, Y1900));
    assertFalse(ZoneTable.meetsSeconds(Y1900 - 9, Y1900 - 1));
    assertTrue(ZoneTable.meetsSeconds(Y2100 - 1, Y2100 + 9));
    assertFalse(ZoneTable.meetsSeconds(Y2100, Y2100 + 9));
  }

  @Test
  @DisplayName("the end of the table gives a far July the wrong offset")
  void theTablesEndIsNotAFarRowsOffset() {
    ZoneData zone = Zones.of(LOS_ANGELES.getRules());
    for (long far : new long[] {FAR[0], FAR[1], FAR[2]}) {
      assertNotEquals(zone.offsetSecondsAt(far), ZoneTable.of(zone).offsetAt(far), "" + far);
    }
  }

  /**
   * The rows inside take the steps over a few years and the table over a century. The results are
   * also written over the input's own arrays, which a far row's search must not read after that.
   */
  @Test
  @DisplayName("far rows among rows of the table's years match java.time, wherever they are")
  void farRowsAmongNearOnes() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (String id : List.of("America/Los_Angeles", "Europe/Berlin", "Australia/Lord_Howe")) {
      ZoneRules rules = ZoneId.of(id).getRules();
      for (long[] near : new long[][] {
          {1_600_000_000L, 1_700_000_000L}, {0, 1L << 31}, {Y1900, Y2100 - 1}}) {
        for (int length : new int[] {2, 7, 67, BLOCK - 1, BLOCK, BLOCK + 1, 2 * BLOCK + 67}) {
          for (Far far : Far.values()) {
            long[] second = length == 2 ? new long[] {1_650_000_000L, FAR[random.nextInt(FAR.length)]}
                : among(random, rules, near[0], near[1], length, far);
            // One block of far rows alone needs a second one for the range to meet the table.
            if (far == Far.A_BLOCK && length <= BLOCK) {
              continue;
            }
            long[] nano = random.longs(length, 0, 1_000_000_000).toArray();
            boolean meets = IntStream.range(0, length)
                .anyMatch(i -> ZoneTable.coversSeconds(second[i], second[i]));
            // Such an array takes blocks, or rows alone where it has no row of the table's years.
            var form = meets ? Form.BLOCKS : Form.ROWS;
            if (IntStream.range(0, length)
                .allMatch(i -> ZoneTable.coversSeconds(second[i], second[i]))) {
              continue;
            }
            var in = InstantVector.wrap(second.clone(), nano.clone());
            check(rules, in, made(length), form);
            var own = InstantVector.wrap(second.clone(), nano.clone());
            check(rules, own,
                LocalDateTimeVector.wrap(own.secondArray(), own.nanoArray()), form);
          }
        }
      }
    }
  }

  /**
   * Arrays and last blocks on both sides of {@link ZoneOffsets#SHORTEST_LOOP}, and blocks with no
   * row, one row or half their rows inside the table's years: the short ones and those with none
   * are searched for whole. The far rows lie on both sides of the years, so the range of a block
   * with none inside meets them all the same.
   */
  @Test
  @DisplayName("short arrays and blocks of far rows match java.time, on both sides of the limit")
  void blocksOnBothSidesOfTheShortLimit() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    ZoneRules rules = LOS_ANGELES.getRules();
    int shortest = ZoneOffsets.SHORTEST_LOOP;
    for (int length : new int[] {shortest - 1, shortest, shortest + 1, BLOCK, BLOCK + 1,
        BLOCK + shortest - 1, BLOCK + shortest, 2 * BLOCK}) {
      for (int share : new int[] {0, 1, 2}) {
        for (boolean atEnd : new boolean[] {false, true}) {
          long[] second = new long[length];
          for (int from = 0; from < length; from += BLOCK) {
            int rows = Math.min(BLOCK, length - from);
            int near = share == 2 ? rows / 2 : share;
            for (int i = 0; i < rows; i++) {
              boolean inside = atEnd ? i >= rows - near : i < near;
              // The far rows take turns, so a block has them on both sides of the years.
              second[from + i] = inside ? random.nextLong(1_600_000_000L, 1_700_000_000L)
                  : FAR[i % FAR.length];
            }
          }
          long[] nano = random.longs(length, 0, 1_000_000_000).toArray();
          check(rules, InstantVector.wrap(second.clone(), nano), made(length), Form.BLOCKS);
          var own = InstantVector.wrap(second.clone(), nano.clone());
          check(rules, own, LocalDateTimeVector.wrap(own.secondArray(), own.nanoArray()),
              Form.BLOCKS);
        }
      }
    }
  }

  @Test
  @DisplayName("rows that are not valid choose no loop, though they hold times of the table's years")
  void rowsThatAreNotValidChooseNoLoop() {
    ZoneRules rules = LOS_ANGELES.getRules();
    for (int length : new int[] {BLOCK, 2 * BLOCK + 67}) {
      long[] second = new long[length];
      long[] valid = new long[Rows.words(length)];
      for (int i = 0; i < length; i++) {
        // Summer in the valid rows and winter in the others, whose offset is not theirs.
        if (i % 2 == 0) {
          valid[i / 64] |= 1L << i;
          second[i] = i % 4 == 0 ? july(9999) : july(2021);
        } else {
          second[i] = 1_578_000_000L + i;
        }
      }
      check(rules, InstantVector.wrap(second, new long[length], valid), made(length),
          Form.BLOCKS);
    }
  }

  @Test
  @DisplayName("rows that are not valid hold anything and change no valid row of any block")
  void farRowsUnderAnotherBitmapInEachBlock() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    ZoneRules rules = LOS_ANGELES.getRules();
    for (int length : new int[] {67, 2 * BLOCK + 67, 3 * BLOCK}) {
      for (int round = 0; round < 8; round++) {
        long[] second = among(random, rules, 1_600_000_000L, 1_700_000_000L, length,
            Far.ONE_A_VECTOR);
        long[] valid = random.longs(Rows.words(length), Long.MIN_VALUE, Long.MAX_VALUE).toArray();
        // The first block has no far row that is valid, and the later ones have.
        for (int i = 3; i < Math.min(length, BLOCK); i += 8) {
          valid[i / 64] &= ~(1L << i);
        }
        for (int i = BLOCK + 3; i < length; i += 8) {
          valid[i / 64] |= 1L << i;
        }
        // A whole block without a valid row, in turn.
        if (round % 4 == 1 && length > BLOCK) {
          Arrays.fill(valid, BLOCK / 64, Math.min(valid.length, 2 * BLOCK / 64), 0);
        }
        for (int i = 0; i < length; i++) {
          if (!on(valid, i)) {
            second[i] = random.nextBoolean() ? random.nextLong()
                : random.nextBoolean() ? Long.MIN_VALUE : Long.MAX_VALUE;
          }
        }
        second[1] = 1_650_000_000L;
        second[2] = FAR[0];
        valid[0] |= 6;
        long[] nano = random.longs(length, 0, 1_000_000_000).toArray();
        check(rules, over(second, nano, valid), made(length), Form.BLOCKS);
        check(rules, over(second, nano, valid),
            LocalDateTimeVector.wrap(second, nano, new long[Rows.words(length)]), Form.BLOCKS);
      }
    }
  }

  /** A far value in a row that is not valid is in no range, so it chooses no form. */
  @Test
  @DisplayName("a far value in a row that is not valid leaves the steps and the table their rows")
  void aFarValueThatIsNotValidChoosesNoForm() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    ZoneRules rules = LOS_ANGELES.getRules();
    for (var form : Map.of(Form.STEPS, 1_700_000_000L, Form.TABLE, 2_147_000_000L).entrySet()) {
      long[] second = draw(random, rules, 1_600_000_000L, form.getValue(), 67);
      long[] valid = {~(1L << 40), ~0L};
      second[40] = Long.MAX_VALUE;
      check(rules, over(second, new long[67], valid), made(67), form.getKey());
    }
  }

  @Test
  @DisplayName("InstantVector.atZone gives far rows among near ones the offsets of java.time")
  void atZoneOfFarRows() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    ZoneRules rules = LOS_ANGELES.getRules();
    int length = BLOCK + 67;
    long[] second = among(random, rules, 0, 1L << 31, length, Far.ONE_A_VECTOR);
    var got = InstantVector.wrap(second, new long[length]).atZone(LOS_ANGELES);
    assertEquals(Form.BLOCKS, Rows.workspace().offsets.form());
    long[] offset = got.getOffset();
    for (int i = 0; i < length; i++) {
      assertEquals(rules.getOffset(Instant.ofEpochSecond(second[i])).getTotalSeconds(),
          offset[i], "row " + i);
    }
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
            check(zone.getRules(), in, to, id.contains("/") ? Form.BLOCKS : Form.STEPS);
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
        "century", Form.TABLE, "millennium", Form.BLOCKS).entrySet()) {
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
  @DisplayName("the far date of the benchmark's arrays takes blocks and matches java.time")
  void theBenchmarksFarDateTakesBlocks() {
    for (int size : new int[] {64, 1024, 4096}) {
      for (var taken : Map.of("fouryears", Form.STEPS, "oneforever", Form.BLOCKS).entrySet()) {
        var benchmark = new JavaTimeBenchmark();
        var s = new JavaTimeBenchmark.Zoned();
        s.inputs = taken.getKey();
        s.size = size;
        s.setUp();
        LocalDateTime[] want = benchmark.javaTimeOfInstant(s);
        LocalDateTimeVector[] got = benchmark.vechronoOfInstant(s);
        assertEquals(taken.getValue(), Rows.workspace().offsets.form(), taken.getKey());
        for (int i = 0; i < want.length; i++) {
          assertEquals(want[i], LocalDateTime.ofEpochSecond(got[i / size].secondArray()[i % size],
              (int) got[i / size].nanoArray()[i % size], ZoneOffset.UTC), "row " + i);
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
    var calls = new ArrayList<InstantVector>();
    for (long greatest : new long[] {1000, 40_000_000, 100_000_000, 1L << 31, Y2100 + 1}) {
      long[] second = draw(random, LOS_ANGELES.getRules(), 0, greatest, 67);
      calls.add(InstantVector.wrap(second, new long[67]));
    }
    // Blocks, whose near rows take the steps and the table, then rows alone.
    int length = 2 * BLOCK + 67;
    for (long greatest : new long[] {100_000_000, 1L << 31}) {
      for (Far far : new Far[] {Far.ONE, Far.ONE_A_VECTOR, Far.ALL_BUT_ONE}) {
        long[] second = among(random, LOS_ANGELES.getRules(), 0, greatest, length, far);
        calls.add(InstantVector.wrap(second, new long[length]));
      }
    }
    long[] valid = random.longs(Rows.words(length)).toArray();
    calls.add(over(
        among(random, LOS_ANGELES.getRules(), 0, 1L << 31, length, Far.ONE_A_VECTOR),
        new long[length], valid));
    long[] later = draw(random, LOS_ANGELES.getRules(), Y2100, Y2100 + (1L << 31), 67);
    calls.add(InstantVector.wrap(later, new long[67]));
    for (ZoneId zone : List.of(LOS_ANGELES, ZoneOffset.ofHours(-7))) {
      for (InstantVector in : calls) {
        LocalDateTimeVector to = made(in.length());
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
        assertTrue(allocated <= 8192, zone + " call " + calls.indexOf(in) + ", "
            + Rows.workspace().offsets.form() + ": 1000 calls allocated " + allocated);
      }
    }
  }
}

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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.vecbricks.vechrono.ZoneOffsets.Form;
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
import java.util.stream.LongStream;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * {@link LocalTable} against {@code java.time}: by the array types, and by its loads and by gathers
 * at each width, whichever of them the array types take in this JVM.
 */
@DisplayName("LocalTableTest: local times by table")
class LocalTableTest {

  private static final long Y1900 = -2_208_988_800L;
  private static final long Y2100 = 4_102_444_800L;
  private static final long BUCKET = 1L << 19;
  private static final ZoneRules LOS_ANGELES = ZoneId.of("America/Los_Angeles").getRules();
  private static final ZoneOffset UTC = ZoneOffset.UTC;
  private static final ZoneOffset ONE = ZoneOffset.ofHours(1);

  static Map<String, Executable> faultCatchers() {
    var catchers = new LinkedHashMap<String, Executable>();
    Map.<String, Executable>of(
        "localTable.firstBucketAlone", () -> new LocalTableTest().windowsOverAnEdge(),
        "localTable.endForStart", () -> new LocalTableTest().windowsOverAnEdge(),
        "instants.tableUncovered", () -> new LocalTableTest().onlyTheYears(),
        "instants.farUnsearched", () -> new LocalTableTest().farRowsAmongNearOnes())
        .forEach((fault, check) ->
            catchers.put(fault, () -> PlantedFaultTest.assertCaught(fault, check)));
    return catchers;
  }

  /** The form for more than 8 changes from 1900 to 2100: a zone may have no table. */
  static Form past(ZoneRules rules) {
    return Zones.of(rules).localTable().complete ? Form.TABLE : Form.ROWS;
  }

  /** The epoch second and the offset of a local time, as the Javadoc of each method says. */
  private static long[] expected(ZoneRules rules, Resolve rule, long second, long preferred) {
    LocalDateTime local = LocalDateTime.ofEpochSecond(second, 0, UTC);
    ZoneOffsetTransition change = rules.getTransition(local);
    if (change == null) {
      long offset = rules.getOffset(local).getTotalSeconds();
      return new long[] {second - offset, offset};
    }
    long before = change.getOffsetBefore().getTotalSeconds();
    long after = change.getOffsetAfter().getTotalSeconds();
    if (change.isGap()) {
      return new long[] {second - before, after};
    }
    boolean later = rule == Resolve.LATER || rule == Resolve.KEPT && preferred == after;
    return later ? new long[] {second - after, after} : new long[] {second - before, before};
  }

  private static void hold(ZoneRules rules, Resolve rule, long[] second, long[] preferred,
      long[] toSecond, long[] toOffset, String arm, List<String> wrong) {
    for (int i = 0; i < second.length; i++) {
      long[] want = expected(rules, rule, second[i], preferred[i]);
      if (want[0] != toSecond[i] || want[1] != toOffset[i]) {
        wrong.add(arm + " " + rule + ": " + second[i] + " with " + preferred[i] + " gave "
            + toSecond[i] + " at " + toOffset[i] + ", not " + want[0] + " at " + want[1]);
      }
    }
  }

  /** By turns the offset before a change, the one after it, and a second from it either way. */
  private static long[] preferred(ZoneRules rules, long[] second, int turn) {
    long[] offset = new long[second.length];
    for (int i = 0; i < offset.length; i++) {
      LocalDateTime local = LocalDateTime.ofEpochSecond(second[i], 0, UTC);
      ZoneOffsetTransition change = rules.getTransition(local);
      ZoneOffset one = change == null ? rules.getOffset(local)
          : (i + turn) % 4 == 0 ? change.getOffsetBefore() : change.getOffsetAfter();
      offset[i] = one.getTotalSeconds() + new int[] {0, 0, 1, -1}[(i + turn) % 4];
    }
    return offset;
  }

  /** Every rule by the loads and by the array types, which take {@code form} if it is not null. */
  private static void check(ZoneRules rules, long[] second, Form form, List<String> wrong) {
    int n = second.length;
    LocalTable table = Zones.of(rules).localTable();
    var in = LocalDateTimeVector.wrap(second, new long[n]);
    var zoned = new ZonedDateTimeVector(n).set(in, null, rules);
    if (form != null) {
      assertEquals(form, Rows.workspace().instants.form());
    }
    long[] none = new long[n];
    hold(rules, Resolve.EARLIER, second, none, zoned.secondArray(), zoned.offsetArray(), "arrays",
        wrong);
    var later = zoned.atOverlap(Resolve.LATER, rules, new ZonedDateTimeVector(n));
    var earlier = later.atOverlap(Resolve.EARLIER, rules, new ZonedDateTimeVector(n));
    // A time that a gap has moved is another local time now, and outside of the gap.
    long[] moved = zoned.secondArray().clone();
    Arrays.setAll(moved, i -> moved[i] + zoned.offsetArray()[i]);
    hold(rules, Resolve.LATER, moved, none, later.secondArray(), later.offsetArray(), "arrays",
        wrong);
    hold(rules, Resolve.EARLIER, moved, none, earlier.secondArray(), earlier.offsetArray(),
        "arrays, back", wrong);
    for (int turn = 0; turn < 4; turn++) {
      long[] preferred = preferred(rules, second, turn);
      zoned.set(in, null, rules, preferred);
      if (form != null) {
        assertEquals(form, Rows.workspace().instants.form());
      }
      hold(rules, Resolve.KEPT, second, preferred, zoned.secondArray(), zoned.offsetArray(),
          "arrays", wrong);
      if (turn == 0 && form == Form.TABLE) {
        for (Resolve rule : List.of(Resolve.EARLIER, Resolve.LATER, Resolve.KEPT)) {
          long[] toSecond = new long[n];
          long[] toOffset = new long[n];
          table.rows(rule, second, preferred, toSecond, toOffset, n);
          hold(rules, rule, second, preferred, toSecond, toOffset, "loads", wrong);
          ZoneInstants.byGathers(rule, table, new int[2 * Rows.LANES], second, preferred, toSecond,
              toOffset, n, Rows.workspace());
          hold(rules, rule, second, preferred, toSecond, toOffset, "gathers", wrong);
        }
      }
    }
  }

  private static void check(ZoneRules rules, long[] second, Form form) {
    var wrong = new ArrayList<String>();
    check(rules, second, form, wrong);
    assertEquals(List.of(), wrong.subList(0, Math.min(3, wrong.size())));
  }

  /** The first and the last second of each window of a zone that has a local time of the years. */
  private static List<long[]> windows(ZoneRules rules) {
    var windows = new ArrayList<long[]>();
    var change = rules.nextTransition(LocalDateTime.ofEpochSecond(Y1900, 0, UTC)
        .minusDays(9).toInstant(UTC));
    while (change != null && change.toEpochSecond() < Y2100 + 9 * 86_400) {
      long a = change.getDateTimeBefore().toEpochSecond(UTC);
      long b = change.getDateTimeAfter().toEpochSecond(UTC);
      if (Math.max(a, b) > Y1900 && Math.min(a, b) < Y2100) {
        windows.add(new long[] {Math.min(a, b), Math.max(a, b) - 1});
      }
      change = rules.nextTransition(change.getInstant());
    }
    return windows;
  }

  private static long bucket(long second) {
    return Math.floorDiv(Math.max(second, Y1900) - Y1900, BUCKET);
  }

  @Test
  @DisplayName("each rule matches java.time in every zone, and a zone has a table where it can")
  void everyZone() {
    ZoneFixtures.eachSet(ZoneFixtures.sets(), (set, wrong) -> {
      List<long[]> windows = windows(set.rules());
      boolean can = true;
      for (int i = 1; i < windows.size(); i++) {
        can &= bucket(windows.get(i - 1)[1]) < bucket(windows.get(i)[0]);
      }
      if (can != Zones.of(set.rules()).localTable().complete) {
        wrong.add("it can have a table is " + can);
      }
      var random = new SplittableRandom(ZoneFixtures.SEED + set.id().hashCode());
      long[] second = LongStream.concat(
          windows.stream().flatMapToLong(w -> LongStream.of(
              w[0] - 1, w[0], (w[0] + w[1]) / 2, w[1], w[1] + 1)),
          LongStream.concat(LongStream.of(Y1900, Y2100 - 1), random.longs(500, Y1900, Y2100)))
          .filter(x -> x >= Y1900 && x < Y2100).toArray();
      check(set.rules(), second,
          windows.size() <= 8 ? Form.STEPS : can ? Form.TABLE : Form.ROWS, wrong);
    });
  }

  /** The edges of the buckets, which are not the ends of anything in the zone. */
  @Test
  @DisplayName("each rule matches java.time on both sides of the start of each bucket")
  void edgesOfBuckets() {
    long[] second = LongStream.iterate(Y1900 + BUCKET, x -> x < Y2100, x -> x + BUCKET)
        .flatMap(x -> LongStream.of(x - 1, x)).toArray();
    for (ZoneId zone : Inputs.hardZones()) {
      check(zone.getRules(), second, null);
    }
  }

  /** Rules of twelve windows of an hour, by turns a gap and an overlap, that start as given. */
  private static ZoneRules hours(long... start) {
    var changes = new ArrayList<ZoneOffsetTransition>();
    for (int i = 0; i < start.length; i++) {
      boolean gap = i % 2 == 0;
      changes.add(ZoneOffsetTransition.of(
          LocalDateTime.ofEpochSecond(start[i] + (gap ? 0 : 3600), 0, UTC),
          gap ? UTC : ONE, gap ? ONE : UTC));
    }
    return ZoneRules.of(UTC, UTC, List.of(), changes, List.of());
  }

  /** The starts of twelve windows, each {@code by} seconds from an edge between two buckets. */
  private static long[] fromAnEdge(long by) {
    return LongStream.range(0, 12).map(i -> Y1900 + (1000 + 10 * i) * BUCKET + by).toArray();
  }

  private static long[] around(long[] start) {
    return Arrays.stream(start).flatMap(s -> LongStream.of(s - BUCKET, s - 1, s, s + 1, s + 1799,
        s + 1800, s + 3598, s + 3599, s + 3600, s + BUCKET)).toArray();
  }

  /** The array types have one width in a JVM. */
  @ParameterizedTest
  @DisplayName("the gathers match the loads at each width, for lanes outside the years too")
  @EnumSource(VectorWidth.class)
  void gathersAtEachWidth(VectorWidth width) {
    VectorSpecies<Long> species = width.species();
    LocalTable table = Zones.of(LOS_ANGELES).localTable();
    long[] near = windows(LOS_ANGELES).stream()
        .flatMapToLong(w -> LongStream.of(w[0] - 1, w[0], w[1], w[1] + 1)).toArray();
    long[] far = {Long.MIN_VALUE, Long.MAX_VALUE, Y1900 - 1, Y2100 + 900 * BUCKET, -1};
    int n = near.length / species.length() * species.length();
    long[] second = new long[n];
    // Every fifth, so that they come to each lane.
    Arrays.setAll(second, i -> i % 5 == 4 ? far[i / 5 % far.length] : near[i]);
    long[] preferred = new long[n];
    Arrays.setAll(preferred, i -> new long[] {-25_200, -28_800, -28_801}[i % 3]);
    int[] scratch = new int[2 * species.length()];
    for (Resolve rule : List.of(Resolve.EARLIER, Resolve.LATER, Resolve.KEPT)) {
      long[][] want = {new long[n], new long[n]};
      long[][] got = {new long[n], new long[n]};
      table.rows(rule, second, preferred, want[0], want[1], n);
      for (int i = 0; i < n; i += species.length()) {
        var x = LongVector.fromArray(species, second, i);
        switch (rule) {
          case EARLIER -> TableLookup.earlier(x, table, scratch, got[0], got[1], i);
          case LATER -> TableLookup.later(x, table, scratch, got[0], got[1], i);
          default -> TableLookup.kept(x, LongVector.fromArray(species, preferred, i), table,
              scratch, got[0], got[1], i);
        }
      }
      assertArrayEquals(want[0], got[0], rule + " at " + species.length() + " lanes");
      assertArrayEquals(want[1], got[1], rule + " at " + species.length() + " lanes");
    }
  }

  /** The windows of the JVM's zones are over an edge now and then; these all are. */
  @Test
  @DisplayName("a gap or an overlap over the edge of a bucket is right on both sides of it")
  void windowsOverAnEdge() {
    // The window ends at the edge, has one second past it, is half and half, and so on.
    for (long by : new long[] {-3600, -3599, -1800, -1, 0}) {
      long[] start = fromAnEdge(by);
      ZoneRules rules = hours(start);
      check(rules, around(start), Form.TABLE);
      long[] words = Zones.of(rules).localTable().words;
      assertEquals(start[0] + 3600, words[2 * (int) bucket(start[0])]);
      assertEquals(by > -3600 ? start[0] + 3600 : Long.MAX_VALUE, words[2 * 1000]);
      assertEquals(Long.MAX_VALUE, words[2 * (int) bucket(start[0]) - 2]);
    }
  }

  @Test
  @DisplayName("a window over either end of the years counts, though its change is outside")
  void windowsOverTheEndsOfTheYears() {
    // Five hours ahead of UTC, a change is five hours before its window, and behind it as after.
    for (int hours : new int[] {5, -5}) {
      long[] start = fromAnEdge(100);
      start[0] = Y1900 - 1800;
      start[11] = Y2100 - 1800;
      var changes = hours(start).getTransitions().stream().map(c -> ZoneOffsetTransition.of(
          c.getDateTimeBefore(), ZoneOffset.ofTotalSeconds(
              c.getOffsetBefore().getTotalSeconds() + 3600 * hours),
          ZoneOffset.ofTotalSeconds(c.getOffsetAfter().getTotalSeconds() + 3600 * hours)))
          .toList();
      ZoneOffset first = ZoneOffset.ofHours(hours);
      ZoneRules rules = ZoneRules.of(first, first, List.of(), changes, List.of());
      check(rules, Arrays.stream(around(start)).filter(x -> x >= Y1900 && x < Y2100).toArray(),
          Form.TABLE);
    }
  }

  @Test
  @DisplayName("the table alone takes 1900 to 2099, and a time before or after makes it blocks")
  void onlyTheYears() {
    long[] second = new SplittableRandom(ZoneFixtures.SEED).longs(67, Y1900, Y2100).toArray();
    second[0] = Y1900;
    second[66] = Y2100 - 1;
    check(LOS_ANGELES, second, past(LOS_ANGELES));
    // The last bucket has an offset of winter, and summer time is on in July 2100.
    for (long outside : new long[] {Y2100 + 200 * 86_400, Y2100, Y1900 - 1, 1L << 40}) {
      second[33] = outside;
      check(LOS_ANGELES, second, past(LOS_ANGELES) == Form.TABLE ? Form.BLOCKS : Form.ROWS);
    }
    Arrays.setAll(second, i -> Y2100 + i * 86_400L * 300);
    check(LOS_ANGELES, second, Form.ROWS);
  }

  /** Beside the windows inside the years and outside them, over more than one block of rows. */
  @Test
  @DisplayName("times outside the years among others are right, in each block and under a bitmap")
  void farRowsAmongNearOnes() {
    // Seventy windows from 2085 on, half of them after 2100, and one after the year 9000.
    var start = new long[70];
    Arrays.setAll(start, i -> 3_629_000_000L + i * 13_600_000L);
    start[69] = 222_000_000_000L;
    ZoneRules rules = hours(start);
    long[] second = around(start);
    assertTrue(second.length > 2 * ZoneInstants.BLOCK, "three blocks");
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int i = second.length - 1; i > 0; i--) {
      int k = random.nextInt(i + 1);
      long other = second[k];
      second[k] = second[i];
      second[i] = other;
    }
    check(rules, second, Form.BLOCKS);
    for (int length : new int[] {2, 9, ZoneInstants.BLOCK, ZoneInstants.BLOCK + 1}) {
      check(rules, Arrays.copyOf(second, length), null);
    }
    // The results may be the inputs, and a row that is not valid holds any long.
    long[] valid = random.longs(Rows.words(second.length)).toArray();
    long[] preferred = preferred(rules, second, 0);
    var to = new ZonedDateTimeVector(second.length);
    for (int i = 0; i < second.length; i++) {
      boolean on = Rows.isValid(valid, i);
      to.secondArray()[i] = on ? second[i] : i % 2 == 0 ? Long.MIN_VALUE : Long.MAX_VALUE;
      to.offsetArray()[i] = on ? preferred[i] : Long.MIN_VALUE;
    }
    to.set(LocalDateTimeVector.wrap(to.secondArray(), to.nanoArray(), valid), null, rules,
        to.offsetArray());
    assertEquals(Form.BLOCKS, Rows.workspace().instants.form());
    for (int i = 0; i < second.length; i++) {
      if (Rows.isValid(valid, i)) {
        assertArrayEquals(expected(rules, Resolve.KEPT, second[i], preferred[i]),
            new long[] {to.secondArray()[i], to.offsetArray()[i]}, "row " + i);
      }
    }
  }

  @Test
  @DisplayName("a zone with two windows in one bucket has no table, and is right all the same")
  void twoWindowsInABucket() {
    long[] start = fromAnEdge(-3600);
    // The first ends as a bucket starts, and the second is the last hour of that bucket.
    start[1] = start[0] + BUCKET;
    ZoneRules rules = hours(start);
    check(rules, around(start), Form.TABLE);
    // The first is inside a bucket, and the second starts as the next one does.
    long[] apart = fromAnEdge(0);
    apart[0] += 100;
    apart[1] = apart[0] - 100 + BUCKET;
    check(hours(apart), around(apart), Form.TABLE);
    start[0]++;
    rules = hours(start);
    assertFalse(Zones.of(rules).localTable().complete);
    check(rules, around(start), Form.ROWS);
    assertFalse(Zones.of(ZoneFixtures.touchingWindows()).localTable().complete);
  }

  /** The words that Varka's kernels are to read, with what gives a third rule. */
  @Test
  @DisplayName("a bucket holds the end of its window and both offsets, which give the gap's end")
  void layout() {
    ZoneData data = Zones.of(LOS_ANGELES);
    LocalTable table = data.localTable();
    assertSame(table, data.localTable());
    assertTrue(table.complete);
    assertEquals(2 * 12_040, table.words.length);
    long change = 1_741_514_400L; // 2025-03-09T10:00Z, from -08:00 to -07:00
    long end = change - 25_200; // 03:00
    int i = 2 * (int) bucket(end);
    assertEquals(end, table.words[i]);
    assertEquals(-28_800L << 32 | 0xFFFF_FFFFL & -25_200, table.words[i + 1]);
    // LocalDate.atStartOfDay(zone) gives a midnight in a gap this instant.
    assertEquals(change, table.words[i] - (int) table.words[i + 1]);
    assertEquals(Long.MAX_VALUE, table.words[i + 2]);
    assertEquals(-25_200L << 32 | 0xFFFF_FFFFL & -25_200, table.words[i + 3]);
  }
}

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
import static io.github.vecbricks.vechrono.LocalAtZoneTest.MAX;
import static io.github.vecbricks.vechrono.LocalAtZoneTest.MIN;
import static io.github.vecbricks.vechrono.LocalAtZoneTest.beside;
import static io.github.vecbricks.vechrono.LocalAtZoneTest.local;
import static io.github.vecbricks.vechrono.LocalAtZoneTest.over;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.vecbricks.vechrono.ZoneOffsets.Form;
import java.lang.management.ManagementFactory;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** {@code ZonedDateTimeVector.ofLocal} against {@code ZonedDateTime.ofLocal}, row by row. */
@DisplayName("OfLocalTest: ZonedDateTimeVector.ofLocal")
class OfLocalTest {

  private static final ZoneId LOS_ANGELES = ZoneId.of("America/Los_Angeles");

  static Map<String, Executable> faultCatchers() {
    String name = "instants.preferredInGap";
    return Map.of(name,
        () -> PlantedFaultTest.assertCaught(name, () -> new OfLocalTest().besideEveryChange()));
  }

  /** Local seconds, each with every offset of a list. */
  private static final class Pairs {

    private final List<Long> seconds = new ArrayList<>();
    private final List<Long> offsets = new ArrayList<>();

    /** The seconds beside a change, with both of its offsets and with some of neither side. */
    void add(ZoneOffsetTransition change) {
      long before = change.getOffsetBefore().getTotalSeconds();
      long after = change.getOffsetAfter().getTotalSeconds();
      long neither = after > 0 ? after - 1 : after + 1;
      for (long second : beside(change)) {
        for (long offset : new long[] {before, after, neither, 0, 64_800, -64_800}) {
          seconds.add(second);
          offsets.add(offset);
        }
      }
    }

    /** Those of the first 12 changes after 1970. */
    static Pairs of(ZoneRules rules) {
      var pairs = new Pairs();
      var change = rules.nextTransition(Instant.EPOCH);
      for (int i = 0; i < 12 && change != null; i++) {
        pairs.add(change);
        change = rules.nextTransition(change.getInstant());
      }
      return pairs;
    }

    long[] seconds() {
      return seconds.stream().mapToLong(s -> s).toArray();
    }

    long[] offsets() {
      return offsets.stream().mapToLong(s -> s).toArray();
    }
  }

  /** A call that takes {@code form}, or null when the test does not say which. */
  private static void check(LocalDateTimeVector in, ZoneId zone, long[] preferred,
      ZonedDateTimeVector to, Form form) {
    long[] second = in.secondArray().clone();
    long[] nano = in.nanoArray().clone();
    long[] valid = in.validArray() == null ? null : in.validArray().clone();
    long[] offset = preferred.clone();
    assertSame(to, ZonedDateTimeVector.ofLocal(in, zone, preferred, to));
    if (form != null) {
      assertEquals(form, Rows.workspace().instants.form(), "the form");
    }
    if (preferred != to.offsetArray()) {
      assertArrayEquals(offset, preferred, "an input is not written to");
    }
    ZonedDateTimeVectorTest.check(second.length, valid, zone,
        i -> ZonedDateTime.ofLocal(
            local(second[i], nano[i]), zone, ZoneOffset.ofTotalSeconds((int) offset[i])), to);
  }

  private static void check(long[] second, ZoneId zone, long[] preferred, Form form) {
    check(over(second, null), zone, preferred, new ZonedDateTimeVector(second.length), form);
  }

  /** Two changes at a time, so that the steps take them, and then all of them. */
  @Test
  @DisplayName(
      "ofLocal matches java.time beside the changes of six zones, for valid and other offsets")
  void besideEveryChange() {
    for (String id : List.of("America/Los_Angeles", "Europe/Berlin", "Australia/Lord_Howe",
        "Pacific/Apia", "Africa/Casablanca", "Asia/Gaza")) {
      ZoneId zone = ZoneId.of(id);
      var all = new Pairs();
      int changes = 0;
      ZoneOffsetTransition change = zone.getRules()
          .nextTransition(LocalDateTime.of(2005, 1, 1, 0, 0).toInstant(ZoneOffset.UTC));
      for (; changes < 24 && change != null; changes++) {
        var pairs = new Pairs();
        pairs.add(change);
        all.add(change);
        change = zone.getRules().nextTransition(change.getInstant());
        if (change != null) {
          pairs.add(change);
        }
        check(pairs.seconds(), zone, pairs.offsets(), Form.STEPS);
      }
      check(all.seconds(), zone, all.offsets(),
          changes <= 8 ? Form.STEPS : LocalTableTest.past(zone.getRules()));
    }
  }

  @Test
  @DisplayName("ofLocal matches java.time across lengths, bitmaps and forms")
  void everyLengthAndForm() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    // The hours around the overlap of 1970-10-25, and a range for each form.
    long far = 4_102_444_800L;
    for (long[] range : new long[][] {
        {25_660_000, 25_675_000}, {0, 100_000_000}, {0, 1L << 31},
        {far - (1L << 30), far + (1L << 30)}, {far, far + (1L << 31)}}) {
      for (int length : LENGTHS) {
        for (long[] valid : bitmaps(random, length)) {
          long[] second = random.longs(length, range[0], range[1]).toArray();
          long[] nano = random.longs(length, 0, 1_000_000_000).toArray();
          long[] preferred = random.longs(length, 6, 10).map(h -> -h * 3600).toArray();
          boolean any = false;
          for (int i = 0; i < length; i++) {
            any |= on(valid, i);
            if (!on(valid, i)) {
              // What a row that is not valid holds is not read.
              second[i] = random.nextBoolean() ? Long.MIN_VALUE : Long.MAX_VALUE;
              preferred[i] = random.nextBoolean() ? Long.MIN_VALUE : Long.MAX_VALUE;
            }
          }
          var in = LocalDateTimeVector.wrap(second, nano, valid);
          Form form = range[1] < 1L << 31 ? Form.STEPS
              : range[1] < far ? Form.TABLE : range[0] < far ? Form.BLOCKS : Form.ROWS;
          // A short array may hold few changes, so only a long one is sure to need another form.
          Form taken =
              !any || form != Form.STEPS && (length < 60 || valid != null) ? null : form;
          check(in, LOS_ANGELES, preferred, new ZonedDateTimeVector(length), taken);
          ZonedDateTimeVector made = ZonedDateTimeVector.ofLocal(in, LOS_ANGELES, preferred);
          assertEquals(valid == null, made.validArray() == null);
        }
      }
    }
  }

  @Test
  @DisplayName("ofLocal with no preferred offsets answers as atZone")
  void noPreferenceIsAtZone() {
    long[] second = new SplittableRandom(ZoneFixtures.SEED).longs(67, 0, 1L << 31).toArray();
    var in = over(second, new long[] {-1, 5});
    ZonedDateTimeVectorTest.check(67, in.validArray(), LOS_ANGELES,
        i -> local(second[i], 0).atZone(LOS_ANGELES),
        ZonedDateTimeVector.ofLocal(in, LOS_ANGELES, null));
  }

  /** What {@code ofLocal} does by its Javadoc, for rules that no {@code ZoneId} has. */
  private static void checkRules(ZoneRules rules, Pairs pairs, Form form) {
    checkRules(rules, over(pairs.seconds(), null), pairs.offsets(), form);
  }

  private static void checkRules(
      ZoneRules rules, LocalDateTimeVector in, long[] preferred, Form form) {
    long[] second = in.secondArray();
    var got = new ZonedDateTimeVector(second.length).set(in, null, rules, preferred);
    assertEquals(form, Rows.workspace().instants.form());
    for (int i = 0; i < second.length; i++) {
      LocalDateTime local = local(second[i], in.nanoArray()[i]);
      ZoneOffset kept = ZoneOffset.ofTotalSeconds((int) preferred[i]);
      ZoneOffsetTransition change = rules.getTransition(local);
      ZoneOffset offset = rules.getOffset(local);
      if (change != null && change.isGap()) {
        local = local.plusSeconds(change.getDuration().getSeconds());
        offset = change.getOffsetAfter();
      } else if (rules.isValidOffset(local, kept)) {
        offset = kept;
      }
      String row = "row " + i + ", " + second[i] + " with " + kept;
      assertEquals(offset.getTotalSeconds(), got.offsetArray()[i], row);
      assertEquals(local.toEpochSecond(offset), got.secondArray()[i], row);
    }
  }

  @Test
  @DisplayName("rules that are not served are answered a row at a time, as ZoneRules says")
  void rulesThatAreNotServed() {
    ZoneRules rules = ZoneFixtures.outOfYear();
    assertFalse(Zones.of(rules).served());
    checkRules(rules, Pairs.of(rules), Form.ROWS);
  }

  /** A nanosecond past the window of the first change asks for the second. */
  @Test
  @DisplayName("the nanosecond decides the offset where two overlaps share local times")
  void theNanosecondCountsWhereWindowsOverlap() {
    long end = LocalDateTime.of(2020, 12, 11, 19, 15, 49).toEpochSecond(ZoneOffset.UTC);
    // The offset before both changes, the one between them and the one after them.
    long[] preferred = {61_249, 61_249, 21_600, 21_600, 14_400, 14_400};
    var in = LocalDateTimeVector.wrap(
        new long[] {end, end, end, end, end, end}, new long[] {0, 1, 0, 1, 0, 1});
    for (LocalTime next : List.of(LocalTime.of(20, 0), LocalTime.of(9, 45))) {
      ZoneRules rules = LocalAtZoneTest.windowsOverlap(next);
      assertFalse(Zones.of(rules).served());
      checkRules(rules, in, preferred, Form.ROWS);
    }
  }

  @Test
  @DisplayName("a local time that a gap moves past the next change keeps the gap's later offset")
  void aChangeSoonAfterAGap() {
    List<ZoneOffsetTransition> changes = LocalAtZoneTest.changesSoonAfterGaps();
    var rules = ZoneRules.of(ZoneOffset.UTC, ZoneOffset.UTC, List.of(), changes, List.of());
    assertTrue(Zones.of(rules).served(), Zones.of(rules).check().toString());
    for (int count : new int[] {1, 2, 3, 8, 18}) {
      var pairs = new Pairs();
      changes.subList(0, count).forEach(pairs::add);
      checkRules(rules, pairs, count <= 8 ? Form.STEPS : Form.ROWS);
    }
  }

  /** Rules made at random, whose windows touch or are a few hours apart, gaps up to 36 hours. */
  @Test
  @DisplayName("random rules whose changes are close together are answered as ZoneRules says")
  void changesCloseToEachOther() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    int served = 0;
    for (int round = 0; round < 500; round++) {
      var changes = new ArrayList<ZoneOffsetTransition>();
      var pairs = new Pairs();
      ZoneOffset first = ZoneOffset.ofHours(random.nextInt(-18, 19));
      ZoneOffset before = first;
      LocalDateTime end = LocalDateTime.of(2000, 6, 1, 0, 0);
      for (int i = 0; i < 8; i++) {
        ZoneOffset after = ZoneOffset.ofHours(random.nextInt(-18, 19));
        int length = (after.getTotalSeconds() - before.getTotalSeconds()) / 3600;
        if (length == 0) {
          continue;
        }
        // The window starts as the last one ends, or up to two hours later.
        LocalDateTime start = end.plusHours(random.nextInt(3));
        end = start.plusHours(Math.abs(length));
        var change = ZoneOffsetTransition.of(length > 0 ? start : end, before, after);
        if (!changes.isEmpty() && !change.getInstant().isAfter(changes.getLast().getInstant())) {
          break;
        }
        changes.add(change);
        pairs.add(change);
        before = after;
      }
      if (changes.isEmpty()) {
        continue;
      }
      var rules = ZoneRules.of(first, first, List.of(), changes, List.of());
      if (Zones.of(rules).served()) {
        served++;
        checkRules(rules, pairs, Form.STEPS);
      }
    }
    assertTrue(served > 400, served + " rules served");
  }

  @Test
  @DisplayName("ofLocal matches java.time at the first and the last local times")
  void theEnds() {
    for (String id : List.of("Z", "+18:00", "-18:00", "America/Los_Angeles")) {
      ZoneId zone = ZoneId.of(id);
      for (long offset : new long[] {-64_800, 0, 64_800}) {
        long[] two = {offset, offset};
        check(new long[] {MIN, MAX}, zone, two, null);
        check(new long[] {MIN, MIN + 64_800}, zone, two, Form.STEPS);
        check(new long[] {MAX, MAX - 64_800}, zone, two, Form.STEPS);
      }
    }
  }

  /** The number is refused as {@code ZoneOffset.ofTotalSeconds} refuses it, in a valid row only. */
  @Test
  @DisplayName("a preferred offset of more than 18 hours is refused, in a valid row only")
  void anOffsetThatNoZoneOffsetHolds() {
    for (long bad : new long[] {
        64_801, -64_801, 1L << 32, -(1L << 32), Long.MAX_VALUE, Long.MIN_VALUE}) {
      int asInt = bad > 0 ? 64_801 : -64_801;
      String message = assertThrows(
          DateTimeException.class, () -> ZoneOffset.ofTotalSeconds(asInt)).getMessage();
      var in = over(new long[] {5, 6, 7}, null);
      long[] preferred = {64_800, bad, bad};
      var to = new ZonedDateTimeVector(3);
      refused("row 1, 6 s and 0 ns, preferred offset " + bad + " s: " + message,
          DateTimeException.class,
          () -> ZonedDateTimeVector.ofLocal(in, LOS_ANGELES, preferred, to));
      assertArrayEquals(new long[3], to.secondArray());
      assertArrayEquals(new long[3], to.offsetArray());
      check(over(new long[] {5, 6, 7}, new long[] {1}), LOS_ANGELES, preferred, to, Form.STEPS);
    }
  }

  /** A row of the last year that a gap moves past the end throws, whatever offset it prefers. */
  @Test
  @DisplayName("a row that a gap moves past the last year throws, and a bad offset throws first")
  void aGapAtTheEndOfTheLastYear() {
    ZoneRules rules = LocalAtZoneTest.yearEndGap(
        31, LocalTime.of(22, 30), ZoneOffset.UTC, ZoneOffset.ofHours(1));
    LocalDateTime gap = LocalDateTime.of(999_999_999, 12, 31, 22, 30);
    long second = gap.toEpochSecond(ZoneOffset.UTC);
    var to = new ZonedDateTimeVector(1);
    to.set(over(new long[] {second + 1799}, null), null, rules, new long[] {0});
    assertEquals(second + 1799, to.secondArray()[0]);
    assertEquals(3600, to.offsetArray()[0]);
    var past = over(new long[] {second + 1800}, null);
    String message = assertThrows(DateTimeException.class,
        () -> gap.plusSeconds(1800).plusSeconds(3600)).getMessage();
    refused("row 0, " + (second + 1800) + " s and 0 ns, preferred offset 0 s: " + message,
        DateTimeException.class, () -> to.set(past, null, rules, new long[] {0}));
    // The offset is made before the call that takes it, so its exception comes first.
    message = assertThrows(
        DateTimeException.class, () -> ZoneOffset.ofTotalSeconds(64_801)).getMessage();
    refused("row 0, " + (second + 1800) + " s and 0 ns, preferred offset 64801 s: " + message,
        DateTimeException.class, () -> to.set(past, null, rules, new long[] {64_801}));
  }

  /** Every array of the input may be the result's, one of them or all at once. */
  @Test
  @DisplayName("any of the input arrays may be the result's own")
  void theInputsMayShareTheResultsArrays() {
    Pairs pairs = Pairs.of(LOS_ANGELES.getRules());
    long[] seconds = pairs.seconds();
    long[] offsets = pairs.offsets();
    int each = seconds.length / 12;
    assertTrue(8 * each > ZoneInstants.BLOCK, "more than one block");
    for (int length : new int[] {2 * each - 3, 8 * each - 3, 12 * each}) {
      for (int shared = 0; shared < 8; shared++) {
        var to = new ZonedDateTimeVector(length);
        long[] second = (shared & 1) != 0 ? to.secondArray() : new long[length];
        long[] nano = (shared & 2) != 0 ? to.nanoArray() : new long[length];
        long[] preferred = (shared & 4) != 0 ? to.offsetArray() : new long[length];
        System.arraycopy(seconds, 0, second, 0, length);
        System.arraycopy(offsets, 0, preferred, 0, length);
        for (int i = 0; i < length; i++) {
          nano[i] = i;
        }
        check(LocalDateTimeVector.wrap(second, nano), LOS_ANGELES, preferred, to,
            length < 12 * each ? Form.STEPS : Form.TABLE);
      }
    }
  }

  @Test
  @DisplayName("a result or preferred offsets of another length are refused")
  void lengths() {
    var in = over(new long[3], null);
    for (int length : new int[] {2, 4}) {
      refused("result has " + length + " rows, not 3", IllegalArgumentException.class,
          () -> ZonedDateTimeVector.ofLocal(
              in, LOS_ANGELES, new long[3], new ZonedDateTimeVector(length)));
      refused("preferredOffset has " + length + " rows, not 3", IllegalArgumentException.class,
          () -> ZonedDateTimeVector.ofLocal(in, LOS_ANGELES, new long[length]));
    }
  }

  /** As {@code LocalAtZoneTest.aCallAllocatesNothing}, and names each case that allocates. */
  @Test
  @DisplayName("a call allocates nothing after warm-up, for each zone, range and length")
  @Tag("alone")
  void aCallAllocatesNothing() {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    assumeTrue(bean.isThreadAllocatedMemorySupported());
    long id = Thread.currentThread().threadId();
    var random = new SplittableRandom(ZoneFixtures.SEED);
    // Less than a block of rows, and more.
    var lengths = List.of(67, 299);
    var results = lengths.stream().map(ZonedDateTimeVector::new).toList();
    var preferred = lengths.stream()
        .map(n -> random.longs(n, 7, 9).map(hours -> -hours * 3600).toArray()).toList();
    var allocating = new ArrayList<String>();
    for (ZoneId zone : List.of(LOS_ANGELES, ZoneOffset.ofHours(-7), LOS_ANGELES)) {
      for (long greatest : new long[] {
          1000, 40_000_000, 100_000_000, 1L << 31, 1L << 40, 1L << 42}) {
        var in = lengths.stream()
            .map(n -> over(LocalAtZoneTest.upTo(random, n, greatest), null)).toList();
        // The JIT compiles beside this thread, so the calls run until it is done or time is up.
        long until = System.nanoTime() + 5_000_000_000L;
        long allocated;
        do {
          long before = bean.getThreadAllocatedBytes(id);
          for (int i = 0; i < 1000; i++) {
            int k = i & 1;
            ZonedDateTimeVector.ofLocal(in.get(k), zone, preferred.get(k), results.get(k));
          }
          allocated = bean.getThreadAllocatedBytes(id) - before;
        } while (allocated > 8192 && System.nanoTime() < until);
        if (allocated > 8192) {
          allocating.add(zone + " to " + greatest + ": " + allocated);
        }
        if (greatest == 1L << 40 && zone == LOS_ANGELES) {
          assertEquals(Form.BLOCKS, Rows.workspace().instants.form());
        }
      }
    }
    assertEquals(List.of(), allocating, "bytes in 1000 calls");
  }
}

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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.management.ManagementFactory;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * {@code InstantVector.atZone} and what its result gives out, against {@code ZonedDateTime}, row by
 * row. How the offsets are found is {@code OfInstantTest}'s matter.
 */
class ZonedDateTimeVectorTest {

  private static final ZoneId LOS_ANGELES = ZoneId.of("America/Los_Angeles");

  /** The greatest second of a range from 1970 that takes the steps, the table, a row at a time. */
  private static final long[] GREATEST = {100_000_000L, 1L << 31, 1L << 40};

  static Map<String, Executable> faultCatchers() {
    return Map.<String, Executable>of(
        "zoned.offsetLost", () -> new ZonedDateTimeVectorTest().everyLengthAndForm(),
        "zoned.zoneKept", () -> new ZonedDateTimeVectorTest().theResultTakesTheZoneOfTheCall())
        .entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
            e -> () -> PlantedFaultTest.assertCaught(e.getKey(), e.getValue())));
  }

  /** Each getter and both conversions, in both of their forms, over every valid row. */
  private static void check(InstantVector in, ZoneId zone, ZonedDateTimeVector got) {
    check(in.length(), in.validArray(), zone,
        i -> Instant.ofEpochSecond(in.secondArray()[i], in.nanoArray()[i]).atZone(zone), got);
  }

  static void check(int length, long[] rows, ZoneId zone, IntFunction<ZonedDateTime> expected,
      ZonedDateTimeVector got) {
    assertEquals(length, got.length());
    assertEquals(zone, got.getZone());
    long[] offset = got.getOffset();
    long[] nano = got.getNano();
    long[] second = got.toEpochSecond();
    assertArrayEquals(offset, got.getOffset(new long[length]));
    assertArrayEquals(nano, got.getNano(new long[length]));
    assertArrayEquals(second, got.toEpochSecond(new long[length]));
    assertArrayEquals(offset, got.offsetArray());
    assertArrayEquals(nano, got.nanoArray());
    assertArrayEquals(second, got.secondArray());
    // A bitmap that the conversions below are to write over.
    long[] full = new long[(length + 63) / 64];
    var instants = List.of(got.toInstant(), got.toInstant(
        InstantVector.wrap(new long[length], new long[length], full.clone())));
    var locals = List.of(got.toLocalDateTime(), got.toLocalDateTime(
        LocalDateTimeVector.wrap(new long[length], new long[length], full.clone())));
    for (int i = 0; i < length; i++) {
      boolean valid = on(rows, i);
      assertEquals(valid, on(got.validArray(), i), "row " + i);
      for (int k = 0; k < 2; k++) {
        assertEquals(valid, on(instants.get(k).validArray(), i), "row " + i);
        assertEquals(valid, on(locals.get(k).validArray(), i), "row " + i);
      }
      if (valid) {
        ZonedDateTime want = expected.apply(i);
        String row = "row " + i + ", " + want;
        assertEquals(want.toEpochSecond(), second[i], row);
        assertEquals(want.getNano(), nano[i], row);
        assertEquals(want.getOffset().getTotalSeconds(), offset[i], row);
        for (int k = 0; k < 2; k++) {
          assertEquals(want.toInstant(), Instant.ofEpochSecond(
              instants.get(k).secondArray()[i], instants.get(k).nanoArray()[i]), row);
          assertEquals(want.toLocalDateTime(), LocalDateTime.ofEpochSecond(
              locals.get(k).secondArray()[i], (int) locals.get(k).nanoArray()[i],
              ZoneOffset.UTC), row);
        }
      }
    }
  }

  @Test
  @DisplayName(
      "atZone and all that its result gives match ZonedDateTime across lengths and bitmaps")
  void everyLengthAndForm() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (long greatest : GREATEST) {
      for (int length : LENGTHS) {
        for (long[] valid : bitmaps(random, length)) {
          var in = over(random.longs(length, 0, greatest).toArray(),
              random.longs(length, 0, 1_000_000_000).toArray(), valid);
          var made = in.atZone(LOS_ANGELES);
          check(in, LOS_ANGELES, made);
          assertEquals(valid == null, made.validArray() == null);
          assertNotSame(in.secondArray(), made.secondArray());
          var into = new ZonedDateTimeVector(length);
          assertSame(into, in.atZone(LOS_ANGELES, into));
          check(in, LOS_ANGELES, into);
        }
      }
    }
  }

  /** {@code java.time}'s own objects tell an offset from a region of the same offset. */
  @Test
  @DisplayName("a result takes the zone of the call, and tells an offset from a region")
  void theResultTakesTheZoneOfTheCall() {
    var in = InstantVector.wrap(new long[] {0, 1_800_000_000L}, new long[] {5, 7});
    var to = new ZonedDateTimeVector(2);
    for (String id : List.of("Z", "UTC", "Asia/Kolkata", "+05:30", "America/Los_Angeles")) {
      ZoneId zone = ZoneId.of(id);
      check(in, zone, in.atZone(zone, to));
    }
  }

  /** The instants of a result may be the input of the call that writes it. */
  @Test
  @DisplayName("the input may share the arrays and the bitmap of the result")
  void theInputMayShareTheResultsArrays() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (long greatest : GREATEST) {
      long[] second = random.longs(67, 0, greatest).toArray();
      var in = InstantVector.wrap(second, new long[67], new long[] {-3, 6});
      ZonedDateTimeVector zoned = in.atZone(ZoneOffset.UTC);
      var shared = InstantVector.wrap(
          zoned.secondArray(), zoned.nanoArray(), zoned.validArray());
      check(in, LOS_ANGELES, shared.atZone(LOS_ANGELES, zoned));
      // The conversions write what the shared arrays already hold.
      zoned.toInstant(shared);
      check(in, LOS_ANGELES, zoned);
    }
  }

  @Test
  @DisplayName("the benchmark's rows match java.time")
  void theBenchmarksRowsAnswerAsJavaTime() {
    for (String inputs : List.of("fixed", "year", "fouryears", "century", "millennium")) {
      var benchmark = new AtZoneBenchmark();
      benchmark.inputs = inputs;
      benchmark.setUp();
      assertArrayEquals(
          Arrays.stream(benchmark.instants).map(i -> i.atZone(benchmark.zone)).toArray(),
          benchmark.atZoneOfInstants());
      check(benchmark.in, benchmark.zone, benchmark.atZoneNewResult());
      check(benchmark.in, benchmark.zone, benchmark.atZonePreferred());
      assertArrayEquals(
          Arrays.stream(benchmark.locals).map(l -> l.atZone(benchmark.zone)).toArray(),
          benchmark.atZoneOfLocals());
      for (var got : List.of(benchmark.localAtZoneNewResult(), benchmark.localAtZonePreferred())) {
        check(benchmark.locals.length, null, benchmark.zone,
            i -> benchmark.locals[i].atZone(benchmark.zone), got);
      }
    }
  }

  /** Rules that no entry serves, which no {@code ZoneId} has, are asked for each row. */
  @Test
  @DisplayName("rules that are not served are answered with the offsets of ZoneRules")
  void rulesThatAreNotServed() {
    var rules = ZoneFixtures.outOfYear();
    assertFalse(Zones.of(rules).served());
    long[] second = new SplittableRandom(ZoneFixtures.SEED).longs(67, 0, 1L << 32).toArray();
    second[33] = Instant.parse("2001-01-01T00:00:00Z").getEpochSecond();
    var got = new ZonedDateTimeVector(67)
        .set(InstantVector.wrap(second, new long[67]), null, rules);
    for (int i = 0; i < 67; i++) {
      assertEquals(rules.getOffset(Instant.ofEpochSecond(second[i])).getTotalSeconds(),
          got.offsetArray()[i], "row " + i);
    }
  }

  /** Both ends of {@code LocalDateTime}, whose instants are within 18 hours of them. */
  @Test
  @DisplayName("the ends of LocalDateTime are answered, and an instant a second past them throws")
  void theEnds() {
    for (String id : List.of("Z", "+18:00", "-18:00", "America/Los_Angeles")) {
      ZoneId zone = ZoneId.of(id);
      Instant first = LocalDateTime.MIN.atZone(zone).toInstant();
      Instant last = LocalDateTime.MAX.atZone(zone).toInstant();
      var in = InstantVector.wrap(new long[] {first.getEpochSecond(), 0, last.getEpochSecond()},
          new long[] {first.getNano(), 0, last.getNano()});
      check(in, zone, in.atZone(zone));
      for (long past : new long[] {first.getEpochSecond() - 1, last.getEpochSecond() + 1}) {
        var one = InstantVector.wrap(new long[] {0, past}, new long[2]);
        var to = new ZonedDateTimeVector(2);
        to.offsetArray()[0] = 9;
        String message = assertThrows(DateTimeException.class,
            () -> Instant.ofEpochSecond(past).atZone(zone)).getMessage();
        refused("row 1, " + past + " s and 0 ns: " + message, DateTimeException.class,
            () -> one.atZone(zone, to));
        assertArrayEquals(new long[] {9, 0}, to.offsetArray());
      }
    }
  }

  @Test
  @DisplayName("a result has a bitmap of its own; a wrong length or a null zone is refused")
  void bitmapsLengthsAndNulls() {
    var in = InstantVector.wrap(new long[3], new long[3], new long[] {~2L});
    ZonedDateTimeVector got = in.atZone(LOS_ANGELES);
    assertArrayEquals(new long[] {5}, got.validArray());
    assertArrayEquals(new long[] {~2L}, in.validArray());
    var all = InstantVector.wrap(new long[3], new long[3]);
    assertNull(all.atZone(LOS_ANGELES).validArray());
    assertArrayEquals(new long[] {7}, all.atZone(LOS_ANGELES, got).validArray());
    assertNotSame(got.offsetArray(), got.getOffset());
    assertNotSame(got.nanoArray(), got.getNano());
    assertNotSame(got.secondArray(), got.toEpochSecond());
    String length = "result has 2 rows, not 3";
    var illegal = IllegalArgumentException.class;
    refused(length, illegal, () -> in.atZone(LOS_ANGELES, new ZonedDateTimeVector(2)));
    refused(length, illegal, () -> got.toInstant(InstantVector.wrap(new long[2], new long[2])));
    refused(length, illegal,
        () -> got.toLocalDateTime(LocalDateTimeVector.wrap(new long[2], new long[2])));
    refused("result has 4 rows, not 3", illegal,
        () -> got.toLocalDateTime(LocalDateTimeVector.wrap(new long[4], new long[4])));
    refused(length, illegal, () -> got.getOffset(new long[2]));
    refused(length, illegal, () -> got.getNano(new long[2]));
    refused(length, illegal, () -> got.toEpochSecond(new long[2]));
    var none = InstantVector.wrap(new long[0], new long[0]);
    assertThrows(NullPointerException.class, () -> none.atZone(null));
  }

  /** As {@code OfInstantTest.aCallAllocatesNothing}: the zones and the ranges follow each other. */
  @Test
  @DisplayName(
      "atZone and both conversions allocate nothing after warm-up, for each zone and range")
  @Tag("alone")
  void aCallAllocatesNothing() {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    assumeTrue(bean.isThreadAllocatedMemorySupported());
    long id = Thread.currentThread().threadId();
    var random = new SplittableRandom(ZoneFixtures.SEED);
    var instants = InstantVector.wrap(new long[67], new long[67]);
    var locals = LocalDateTimeVector.wrap(new long[67], new long[67]);
    var to = new ZonedDateTimeVector(67);
    for (ZoneId zone : List.of(LOS_ANGELES, ZoneOffset.ofHours(-7), LOS_ANGELES)) {
      for (long greatest : new long[] {1000, 40_000_000, 100_000_000, 1L << 31, 1L << 40}) {
        var in = InstantVector.wrap(random.longs(67, 0, greatest).toArray(), new long[67]);
        // The JIT compiles beside this thread, so the calls run until it is done or time is up.
        long until = System.nanoTime() + 5_000_000_000L;
        long allocated;
        do {
          long before = bean.getThreadAllocatedBytes(id);
          for (int i = 0; i < 1000; i++) {
            in.atZone(zone, to);
            to.toInstant(instants);
            to.toLocalDateTime(locals);
          }
          allocated = bean.getThreadAllocatedBytes(id) - before;
        } while (allocated > 8192 && System.nanoTime() < until);
        assertTrue(allocated <= 8192, zone + " to " + greatest + ", "
            + Rows.workspace().offsets.form() + ": 1000 calls allocated " + allocated);
      }
    }
  }
}

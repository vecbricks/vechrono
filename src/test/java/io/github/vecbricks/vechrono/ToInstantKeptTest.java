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

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.opentest4j.AssertionFailedError;

/** {@link VChrono#toInstantKept} by steps, in both units, against {@code java.time}. */
class ToInstantKeptTest {

  private static final long YEAR_2025 = 1_735_689_600L;
  private static final long YEAR = 365 * 86_400L;
  private static final long DAY = 86_400L;
  private static final ZoneId LOS_ANGELES = ZoneId.of("America/Los_Angeles");
  private static final List<Shape> SHAPES = List.of(Shape.values());

  static Map<String, Executable> faultCatchers() {
    return Map.of("toInstant.keptIgnored", () -> PlantedFaultTest.assertCaught(
        "toInstant.keptIgnored", () -> atEveryWindowBody(LongVector.SPECIES_PREFERRED)));
  }

  /** The steps of a range of local seconds, both ends included; a count of -1 is the least. */
  private static LocalSteps steps(
      ZoneData zone, Shape shape, long least, long greatest, int count) {
    return ZoneFixtures.localSteps(zone, shape, Resolve.KEPT, least, greatest, count);
  }

  /** Every local second with every kept value, which is in the shape's unit. */
  private static void check(VectorSpecies<Long> species, ZoneId zone, LocalSteps steps,
      Shape shape, long[] seconds, long[] offsets, VectorMask<Long> live) {
    int n = seconds.length * offsets.length;
    int padded = (n + species.length() - 1) / species.length() * species.length();
    long[] first = new long[padded];
    long[] second = new long[padded];
    long[] kept = new long[padded];
    for (int i = 0; i < padded; i++) {
      int k = i % n;
      first[i] = seconds[k / offsets.length] * shape.perSecond + k % 2 * (shape.perSecond - 1);
      second[i] = k % 3 * (shape.nanosPerUnit - 1) / 2;
      kept[i] = offsets[k % offsets.length];
    }
    var in = new Lanes(shape, first, second);
    Lanes got = in.copy();
    boolean[] isLive = live == null ? null : new boolean[padded];
    for (int i = 0; i < padded; i += species.length()) {
      var x = LongVector.fromArray(species, first, i);
      var k = LongVector.fromArray(species, kept, i);
      form(x, k, steps, live).intoArray(got.first(), i);
      if (live != null) {
        live.intoArray(isLive, i);
      }
    }
    new Oracle.Call("toInstantKept", zone, in).withKept(kept).withLive(isLive)
        .check(got, lane -> Oracle.toInstantKept(zone, lane.value(), lane.kept()));
    // Each arm by itself, whichever one the host took.
    long[] arm = new long[padded];
    for (boolean noMask : new boolean[] {false, true}) {
      if (live != null || noMask && !steps.noMaskExact) {
        continue;
      }
      for (int i = 0; i < padded; i += species.length()) {
        var x = LongVector.fromArray(species, first, i);
        var k = LongVector.fromArray(species, kept, i);
        ToInstant.kept(x, k, steps, noMask).intoArray(arm, i);
      }
      assertArrayEquals(got.first(), arm, () -> "with no mask: " + noMask + ", " + zone);
    }
  }

  private static LongVector form(
      LongVector x, LongVector kept, LocalSteps steps, VectorMask<Long> live) {
    return switch (steps.unit()) {
      case SECONDS -> live == null ? VChrono.toInstantKept(x, kept, steps)
          : VChrono.toInstantKept(x, kept, steps, live);
      case MICROS -> live == null ? VChrono.toInstantKeptMicros(x, kept, steps)
          : VChrono.toInstantKeptMicros(x, kept, steps, live);
      case NANOS -> live == null ? VChrono.toInstantKeptNanos(x, kept, steps)
          : VChrono.toInstantKeptNanos(x, kept, steps, live);
    };
  }

  /** Both offsets of a change, one an hour away, and three values that are no offset. */
  private static long[] offsets(Shape shape, long before, long after) {
    long unit = shape.perSecond;
    return new long[] {before * unit, after * unit, (before + 3600) * unit, after * unit + 1,
        after * unit + unit - 1, Long.MIN_VALUE};
  }

  private static long[] random(long from, long until, int n) {
    return Inputs.random(new SplittableRandom(ZoneFixtures.SEED), from, until, n);
  }

  // ---------------------------------------------------------------------------------------------

  private static void atEveryWindowBody(VectorSpecies<Long> species) {
    ZoneFixtures.eachSet(Inputs.sets(), (set, wrong) -> {
      ZoneData data = Zones.of(set.rules());
      try {
        for (int r = 0; r < data.size(); r++) {
          long lo = data.loOf(r);
          long hi = data.hiOf(r);
          long[] seconds = {lo - 1, lo, lo + 1, (lo + hi) / 2, hi - 1, hi, hi + 1};
          for (Shape shape : ZoneFixtures.shapes(lo, hi)) {
            check(species, ZoneId.of(set.id()), steps(data, shape, lo - DAY, hi + DAY, -1), shape,
                seconds, offsets(shape, data.secondsOf(r), data.secondsOf(r + 1)), null);
          }
        }
      } catch (AssertionFailedError e) {
        wrong.add(e.getMessage());
      }
    });
  }

  @ParameterizedTest
  @DisplayName("toInstantKept matches java.time around every gap and overlap of every zone")
  @EnumSource(VectorWidth.class)
  void everyZoneAtEveryWindow(VectorWidth width) {
    atEveryWindowBody(width.species());
  }

  /** An instant's own offset brings it back, in an overlap too. */
  @Test
  @DisplayName("a local time with its own offset kept leads back to the instant")
  void thereAndBack() {
    var species = LongVector.SPECIES_PREFERRED;
    ZoneFixtures.eachSet(Inputs.sets(), (set, wrong) -> {
      ZoneData data = Zones.of(set.rules());
      for (int r = 0; r < data.size(); r += 1 + data.size() / 5) {
        long at = data.atOf(r);
        var there = ZoneSteps.of(data, at - DAY, at + DAY);
        long margin = DAY + Inputs.MAX_OFFSET;
        var back = LocalSteps.of(data, Resolve.KEPT, at - margin, at + margin);
        long[] instants = random(at - DAY, at + DAY, 256);
        for (int i = 0; i < instants.length; i += species.length()) {
          var x = LongVector.fromArray(species, instants, i);
          var local = VChrono.toLocal(x, there);
          if (!VChrono.toInstantKept(local, local.sub(x), back).eq(x).allTrue()) {
            wrong.add(set.id() + " around " + at);
          }
        }
      }
    });
  }

  /** The same lanes under every number of steps that holds the range's changes. */
  @ParameterizedTest
  @DisplayName("every number of steps that holds the changes of a range matches java.time")
  @EnumSource(VectorWidth.class)
  void everyCount(VectorWidth width) {
    int eights = 0;
    for (ZoneId zone : Inputs.hardZones()) {
      ZoneData data = Zones.of(zone.getRules());
      // Around 2025, which every shape holds.
      int last = (int) Math.min(data.size() - 1, data.localRank(YEAR_2025));
      if (last < 5) {
        continue;
      }
      long[][] ranges = {{data.loOf(last) - DAY, data.hiOf(last) + DAY},
          {data.loOf(last - 5), data.hiOf(last)}};
      for (long[] range : ranges) {
        int changes = data.localChanges(range[0], range[1]);
        eights += changes > 2 ? 1 : 0;
        LongStream.Builder seconds = LongStream.builder();
        for (int r = last - 5; r <= last; r++) {
          LongStream.of(data.loOf(r), (data.loOf(r) + data.hiOf(r)) / 2, data.hiOf(r) - 1)
              .filter(s -> s >= range[0] && s <= range[1]).forEach(seconds);
        }
        long[] at = seconds.build().toArray();
        for (int count : new int[] {0, 2, 8}) {
          for (Shape shape : count < changes
              ? List.<Shape>of() : ZoneFixtures.shapes(range[0], range[1])) {
            LocalSteps steps = steps(data, shape, range[0], range[1], count);
            assertEquals(count, steps.count());
            check(width.species(), zone, steps, shape, at,
                offsets(shape, data.secondsOf(last), data.secondsOf(last + 1)), null);
          }
        }
      }
    }
    assertTrue(eights > 0, "no range needs 8 steps");
  }

  /** Every number of changes that 8 steps hold, at the edges of each window. */
  @ParameterizedTest
  @DisplayName("8 steps hold a range of 1 to 8 changes, at the edges of each gap and overlap")
  @EnumSource(VectorWidth.class)
  void everyNumberOfChanges(VectorWidth width) {
    ZoneData data = Zones.of(LOS_ANGELES.getRules());
    int first = (int) data.localRank(YEAR_2025);
    for (int n = 1; n <= 8; n++) {
      long least = data.hiOf(first) + 1;
      long greatest = data.hiOf(first + n);
      assertEquals(n, data.localChanges(least, greatest));
      long[] seconds = LongStream.rangeClosed(first + 1, first + n).flatMap(r -> LongStream.of(
          data.loOf(r) - 1, data.loOf(r), data.hiOf(r) - 1, data.hiOf(r))).toArray();
      for (Shape shape : SHAPES) {
        check(width.species(), LOS_ANGELES, steps(data, shape, least, greatest, 8), shape,
            seconds, offsets(shape, -7 * 3600, -8 * 3600), null);
      }
    }
  }

  /** With no mask the first lane would be past the last change. */
  @ParameterizedTest
  @DisplayName("toInstantKept takes masks in a range whose ends are more than a long apart")
  @EnumSource(VectorWidth.class)
  void theWidestRange(VectorWidth width) {
    ZoneId zone = ZoneId.of("Asia/Kathmandu");
    ZoneData data = Zones.of(zone.getRules());
    long end = Long.MAX_VALUE / 1_000_000 - 3 * DAY;
    int last = data.size() - 1;
    LocalSteps steps = steps(data, Shape.MICROS, -end, end, -1);
    assertFalse(steps.noMaskExact);
    check(width.species(), zone, steps, Shape.MICROS,
        new long[] {-end, data.loOf(last) - 1, data.loOf(last), data.hiOf(last), end},
        offsets(Shape.MICROS, data.secondsOf(last), data.secondsOf(last + 1)), null);
  }

  /** Nanoseconds in one long, to the first and the last that a range may have: 1677 to 2262. */
  @ParameterizedTest
  @DisplayName("a long of nanoseconds matches java.time to both ends, 1677 and 2262")
  @EnumSource(VectorWidth.class)
  void nanosToBothEnds(VectorWidth width) {
    var species = width.species();
    long most = Long.MAX_VALUE - 2 * Inputs.MAX_OFFSET * Shape.NANOS.perSecond;
    long year = YEAR * Shape.NANOS.perSecond;
    ZoneData data = Zones.of(LOS_ANGELES.getRules());
    for (long[] range : new long[][] {{-most - 1, -most - 1 + year}, {most - year, most}}) {
      long[] in = ZoneFixtures.nanosOf(data, range[0], range[1]);
      for (int count : new int[] {2, 8}) {
        var steps = LocalSteps.ofNanos(data, Resolve.KEPT, range[0], range[1], count);
        for (long local : in) {
          for (int hours : new int[] {-7, -8, 0}) {
            var x = LongVector.broadcast(species, local);
            var kept = LongVector.broadcast(species, hours * 3600 * Shape.NANOS.perSecond);
            long want = Shape.NANOS.first(Oracle.toInstantKept(
                LOS_ANGELES, Shape.NANOS.pair(local, 0), ZoneOffset.ofHours(hours)));
            assertArrayEquals(LongVector.broadcast(species, want).toArray(),
                VChrono.toInstantKeptNanos(x, kept, steps).toArray(), local + " kept " + hours);
          }
        }
      }
    }
  }

  @ParameterizedTest
  @DisplayName("only the live lanes get the instant, and the others stay as they were")
  @EnumSource(VectorWidth.class)
  void maskedLanes(VectorWidth width) {
    var species = width.species();
    ZoneData data = Zones.of(LOS_ANGELES.getRules());
    // Local times on both sides of 01:00 to 02:00 on 2 November, which is in an overlap.
    long[] seconds = random(1_762_045_200L - 3600, 1_762_048_800L + 3600, 64);
    for (Shape shape : SHAPES) {
      LocalSteps steps = steps(data, shape, YEAR_2025, YEAR_2025 + YEAR, -1);
      for (VectorMask<Long> live : Inputs.masks(species, ZoneFixtures.SEED)) {
        check(species, LOS_ANGELES, steps, shape, seconds,
            offsets(shape, -7 * 3600, -8 * 3600), live);
      }
    }
  }

  /** Years that only the yearly rules answer: one inside the cycle held, one far past it. */
  @ParameterizedTest
  @DisplayName("toInstantKept matches java.time in 2437 and 9999, which only yearly rules answer")
  @EnumSource(VectorWidth.class)
  void yearsPastTheStoredChanges(VectorWidth width) {
    for (var set : Inputs.sets()) {
      ZoneData data = Zones.of(set.rules());
      for (int year : data.block() == 0 ? new int[0] : new int[] {2437, 9999}) {
        long least = LocalDateTime.of(year, 1, 1, 0, 0).toEpochSecond(ZoneOffset.UTC);
        long greatest = least + YEAR;
        for (long r = data.localRank(least); data.hiOf(r) <= greatest; r++) {
          long lo = data.loOf(r);
          long hi = data.hiOf(r);
          for (Shape shape : List.of(Shape.SECONDS, Shape.MICROS)) {
            check(width.species(), ZoneId.of(set.id()), steps(data, shape, least, greatest, -1),
                shape, new long[] {lo - 1, lo, (lo + hi) / 2, hi - 1, hi},
                offsets(shape, data.secondsOf(r), data.secondsOf(r + 1)), null);
          }
        }
      }
    }
  }

  @Test
  @DisplayName("the scalar forms match java.time at every gap and overlap of the hard zones")
  void scalarTwins() {
    for (ZoneId zone : Inputs.hardZones()) {
      ZoneData data = Zones.of(zone.getRules());
      for (int r = 0; r < data.size(); r++) {
        for (long local : new long[] {data.loOf(r) - 1, data.loOf(r), data.hiOf(r) - 1,
            data.hiOf(r)}) {
          for (Shape shape : ZoneFixtures.shapes(local, local)) {
            long value = local * shape.perSecond + shape.perSecond - 1;
            var pair = shape.pair(value, 0);
            for (long kept : offsets(shape, data.secondsOf(r), data.secondsOf(r + 1))) {
              assertEquals(shape.first(Oracle.toInstantKept(zone, pair, shape.offset(kept))),
                  switch (shape) {
                    case SECONDS -> VChrono.toInstantKept(value, kept, data);
                    case MICROS -> VChrono.toInstantKeptMicros(value, kept, data);
                    case NANOS -> VChrono.toInstantKeptNanos(value, kept, data);
                  });
            }
          }
        }
      }
    }
  }

  @Test
  @DisplayName("toInstantKept refuses other rules, wrong units and nulls, and says what is wrong")
  void refusals() {
    ZoneData zone = Zones.of(LOS_ANGELES.getRules());
    LongVector x = LongVector.zero(LongVector.SPECIES_PREFERRED);
    LocalSteps kept = LocalSteps.of(zone, Resolve.KEPT, 0, 1);
    LocalSteps micros = LocalSteps.ofMicros(zone, Resolve.KEPT, 0, 1);
    LocalSteps earlier = LocalSteps.of(zone, Resolve.EARLIER, 0, 1);
    refused("toInstantKept takes KEPT, not EARLIER", () -> VChrono.toInstantKept(x, x, earlier));
    refused("the steps are in MICROS, not SECONDS", () -> VChrono.toInstantKept(x, x, micros));
    refused("the steps are in SECONDS, not MICROS",
        () -> VChrono.toInstantKeptMicros(x, x, kept));
    isNull("localSecond", () -> VChrono.toInstantKept(null, x, kept));
    isNull("localMicro", () -> VChrono.toInstantKeptMicros(null, x, micros));
    isNull("keptOffset", () -> VChrono.toInstantKept(x, null, kept));
    isNull("steps", () -> VChrono.toInstantKept(x, x, null));
    isNull("live", () -> VChrono.toInstantKept(x, x, kept, null));
  }

  private static void refused(String message, Executable call) {
    assertEquals(message, assertThrows(IllegalArgumentException.class, call).getMessage());
  }

  private static void isNull(String name, Executable call) {
    assertEquals(name, assertThrows(NullPointerException.class, call).getMessage());
  }
}

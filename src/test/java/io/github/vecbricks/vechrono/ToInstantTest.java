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
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.management.ManagementFactory;
import java.math.BigInteger;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.opentest4j.AssertionFailedError;

/** {@link VChrono#toInstant} by steps, in both units, against {@code java.time}. */
class ToInstantTest {

  private static final long YEAR_2025 = 1_735_689_600L;
  private static final long NANOS = 1_000_000_000L;
  private static final long YEAR = 365 * 86_400L;
  private static final long DAY = 86_400L;
  private static final ZoneId LOS_ANGELES = ZoneId.of("America/Los_Angeles");
  private static final List<Shape> SHAPES = List.of(Shape.values());
  private static final List<Resolve> RULES =
      List.of(Resolve.EARLIER, Resolve.LATER, Resolve.GAP_END);

  static Map<String, Executable> faultCatchers() {
    return Map.of("toInstant.gapEndAsEarlier", () -> PlantedFaultTest.assertCaught(
        "toInstant.gapEndAsEarlier",
        () -> atEveryWindowBody(LongVector.SPECIES_PREFERRED, Resolve.GAP_END)),
        "toInstant.noMaskOffByOne", () -> PlantedFaultTest.assertCaught(
        "toInstant.noMaskOffByOne",
        () -> atEveryWindowBody(LongVector.SPECIES_PREFERRED, Resolve.EARLIER)));
  }

  /** The steps of a range of local seconds, both ends included; a count of -1 is the least. */
  private static LocalSteps steps(
      ZoneData zone, Shape shape, Resolve rule, long least, long greatest, int count) {
    return ZoneFixtures.localSteps(zone, shape, rule, least, greatest, count);
  }

  /** The seconds as lanes of the shape, each with a second word of 0 and one that is not. */
  private static Lanes lanes(Shape shape, long[] seconds) {
    long[] first = shape == Shape.SECONDS ? seconds
        : Arrays.stream(seconds).flatMap(s -> LongStream.of(
            s * shape.perSecond, s * shape.perSecond + shape.perSecond - 1)).toArray();
    return Lanes.cross(shape, first, new long[] {0, shape.nanosPerUnit - 1});
  }

  private static LongVector form(LongVector x, LocalSteps steps, VectorMask<Long> live) {
    return ZoneFixtures.toInstant(x, steps, live);
  }

  /** Runs the form as its Javadoc tells a caller to, the second word included. */
  private static void check(VectorSpecies<Long> species, ZoneId zone, LocalSteps steps,
      Lanes lanes, VectorMask<Long> live) {
    Lanes in = lanes.padTo(species.length());
    Lanes got = in.copy();
    boolean[] isLive = live == null ? null : new boolean[in.length()];
    for (int i = 0; i < in.length(); i += species.length()) {
      var x = LongVector.fromArray(species, in.first(), i);
      form(x, steps, live).intoArray(got.first(), i);
      if (steps.rule() == Resolve.GAP_END) {
        VectorMask<Long> gap = VChrono.insideGap(x, steps);
        LongVector.fromArray(species, in.second(), i)
            .blend(0, live == null ? gap : gap.and(live)).intoArray(got.second(), i);
      }
      if (live != null) {
        live.intoArray(isLive, i);
      }
    }
    new Oracle.Call("toInstant " + steps.rule(), zone, in).withLive(isLive)
        .check(got, lane -> Oracle.toInstant(zone, lane.value(), steps.rule()));
    // Each arm by itself, whichever one the host took.
    Lanes arm = in.copy();
    for (boolean noMask : new boolean[] {false, true}) {
      if (live != null || noMask && !steps.noMaskExact) {
        continue;
      }
      for (int i = 0; i < in.length(); i += species.length()) {
        var x = LongVector.fromArray(species, in.first(), i);
        if (steps.rule() == Resolve.GAP_END) {
          ToInstant.gapEnd(x, steps, noMask).intoArray(arm.first(), i);
          LongVector.fromArray(species, in.second(), i)
              .blend(0, ToInstant.insideGap(x, steps, noMask)).intoArray(arm.second(), i);
        } else {
          ToInstant.earlier(x, steps, noMask).intoArray(arm.first(), i);
        }
      }
      assertArrayEquals(got.first(), arm.first(), () -> "with no mask: " + noMask + ", " + zone);
      assertArrayEquals(
          got.second(), arm.second(), () -> "inside a gap, no mask: " + noMask + ", " + zone);
    }
  }

  private static long[] random(long from, long until, int n) {
    return Inputs.random(new SplittableRandom(ZoneFixtures.SEED), from, until, n);
  }

  // ---------------------------------------------------------------------------------------------

  private static void atEveryWindowBody(VectorSpecies<Long> species, Resolve rule) {
    ZoneFixtures.eachSet(Inputs.sets(), (set, wrong) -> {
      ZoneData data = Zones.of(set.rules());
      ZoneId zone = ZoneId.of(set.id());
      try {
        for (int r = 0; r < data.size(); r++) {
          long lo = data.loOf(r);
          long hi = data.hiOf(r);
          long[] seconds = LongStream.concat(
              LongStream.of(lo - 1, lo, lo + 1, (lo + hi) / 2, hi - 1, hi, hi + 1),
              LongStream.rangeClosed(-8, 8).map(i -> hi + 900 * i)).toArray();
          for (Shape shape : ZoneFixtures.shapes(lo, hi)) {
            check(species, zone, steps(data, shape, rule, lo - DAY, hi + DAY, -1),
                lanes(shape, seconds), null);
          }
        }
      } catch (AssertionFailedError e) {
        wrong.add(e.getMessage());
      }
    });
  }

  @ParameterizedTest
  @DisplayName("EARLIER matches java.time around every gap and overlap of every zone")
  @EnumSource(VectorWidth.class)
  void earlierAtEveryWindow(VectorWidth width) {
    atEveryWindowBody(width.species(), Resolve.EARLIER);
  }

  @ParameterizedTest
  @DisplayName("LATER matches java.time around every gap and overlap of every zone")
  @EnumSource(VectorWidth.class)
  void laterAtEveryWindow(VectorWidth width) {
    atEveryWindowBody(width.species(), Resolve.LATER);
  }

  @ParameterizedTest
  @DisplayName("GAP_END matches java.time around every gap and overlap of every zone")
  @EnumSource(VectorWidth.class)
  void gapEndAtEveryWindow(VectorWidth width) {
    atEveryWindowBody(width.species(), Resolve.GAP_END);
  }

  /** The same lanes under every number of steps that holds the range's changes. */
  @ParameterizedTest
  @DisplayName("every number of steps that holds the changes of a range matches java.time")
  @EnumSource(VectorWidth.class)
  void everyCount(VectorWidth width) {
    var species = width.species();
    int fives = 0;
    for (ZoneId zone : Inputs.hardZones()) {
      ZoneData data = Zones.of(zone.getRules());
      // Around 2025, which every shape holds.
      int last = (int) Math.min(data.size() - 1, data.localRank(YEAR_2025));
      long[][] ranges = {{YEAR_2025, YEAR_2025 + 7 * DAY}, {YEAR_2025, YEAR_2025 + YEAR},
          last < 5 ? new long[] {0, 0} : new long[] {data.hiOf(last - 5), data.hiOf(last)}};
      for (long[] range : ranges) {
        int changes = data.localChanges(range[0], range[1]);
        fives += changes == 5 ? 1 : 0;
        long[] seconds = random(range[0], range[1] + 1, 256);
        for (int count : new int[] {0, 2, 8}) {
          for (Shape shape : count < changes
              ? List.<Shape>of() : ZoneFixtures.shapes(range[0], range[1])) {
            for (Resolve rule : RULES) {
              LocalSteps steps = steps(data, shape, rule, range[0], range[1], count);
              assertEquals(count, steps.count());
              check(species, zone, steps, lanes(shape, seconds), null);
            }
          }
        }
      }
    }
    assertTrue(fives > 0, "no range of 5 changes");
  }

  /**
   * Every number of changes that 8 steps hold, at the edges of each window. A step is a gap in one
   * range and an overlap in the range that starts a change later.
   */
  @ParameterizedTest
  @DisplayName("8 steps hold a range of 1 to 8 changes, at the edges of each gap and overlap")
  @EnumSource(VectorWidth.class)
  void everyNumberOfChanges(VectorWidth width) {
    ZoneData data = Zones.of(LOS_ANGELES.getRules());
    int rank = (int) data.localRank(YEAR_2025);
    for (int first : new int[] {rank, rank + 1}) {
      for (int n = 1; n <= 8; n++) {
        long least = data.hiOf(first) + 1;
        long greatest = data.hiOf(first + n);
        assertEquals(n, data.localChanges(least, greatest));
        long[] seconds = LongStream.rangeClosed(first + 1, first + n).flatMap(r -> LongStream.of(
            data.loOf(r) - 1, data.loOf(r), data.hiOf(r) - 1, data.hiOf(r))).toArray();
        for (Shape shape : SHAPES) {
          for (Resolve rule : RULES) {
            check(width.species(), LOS_ANGELES, steps(data, shape, rule, least, greatest, 8),
                lanes(shape, seconds), null);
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
    // Local times on both sides of 02:00 to 03:00 on 9 March, which is in a gap.
    long[] seconds = random(1_741_485_600L - 3600, 1_741_489_200L + 3600, 64);
    for (Shape shape : SHAPES) {
      for (Resolve rule : RULES) {
        LocalSteps steps = steps(data, shape, rule, YEAR_2025, YEAR_2025 + YEAR, -1);
        for (VectorMask<Long> live : Inputs.masks(species, ZoneFixtures.SEED)) {
          check(species, LOS_ANGELES, steps, lanes(shape, seconds), live);
        }
      }
    }
  }

  /** Years that only the yearly rules answer: one inside the cycle held, one far past it. */
  @ParameterizedTest
  @DisplayName("toInstant matches java.time in 2437 and 9999, which only yearly rules answer")
  @EnumSource(VectorWidth.class)
  void yearsPastTheStoredChanges(VectorWidth width) {
    var species = width.species();
    for (var set : Inputs.sets()) {
      ZoneData data = Zones.of(set.rules());
      for (int year : data.block() == 0 ? new int[0] : new int[] {2437, 9999}) {
        long least = LocalDateTime.of(year, 1, 1, 0, 0).toEpochSecond(ZoneOffset.UTC);
        for (Shape shape : List.of(Shape.SECONDS, Shape.MICROS)) {
          for (Resolve rule : RULES) {
            check(species, ZoneId.of(set.id()),
                steps(data, shape, rule, least, least + YEAR, -1),
                lanes(shape, random(least, least + YEAR, 256)), null);
          }
        }
      }
    }
  }

  @Test
  @DisplayName("the scalar forms match java.time, to the ends of a long of nanoseconds")
  void scalarTwins() {
    for (ZoneId zone : Inputs.hardZones()) {
      ZoneData data = Zones.of(zone.getRules());
      LongStream.Builder locals = LongStream.builder();
      Arrays.stream(random(-2 * YEAR_2025, 8 * YEAR_2025, 1000)).forEach(locals);
      for (int r = 0; r < data.size(); r++) {
        LongStream.of(data.loOf(r) - 1, data.loOf(r), data.hiOf(r) - 1, data.hiOf(r))
            .forEach(locals);
      }
      for (long local : locals.build().toArray()) {
        for (Resolve rule : RULES) {
          assertEquals(Oracle.toInstant(zone, new Pair(local, 0), rule).seconds(),
              VChrono.toInstant(local, data, rule));
          assertEquals(
              Shape.MICROS.first(Oracle.toInstant(zone, new Pair(local, 999_999_000), rule)),
              VChrono.toInstantMicros(local * 1_000_000 + 999_999, data, rule));
          if (Math.abs(local) < 7_258_118_400L) { // the year 2200
            assertEquals(
                Shape.NANOS.first(Oracle.toInstant(zone, new Pair(local, 999_999_999), rule)),
                VChrono.toInstantNanos(local * 1_000_000_000 + 999_999_999, data, rule));
          }
        }
      }
      for (long local : new long[] {Long.MIN_VALUE, Long.MIN_VALUE + 1, Long.MAX_VALUE}) {
        Pair in = Shape.NANOS.pair(local, 0);
        for (Resolve rule : RULES) {
          long offset = in.seconds() - Oracle.toInstant(zone, in, rule).seconds();
          var exact = BigInteger.valueOf(local).subtract(BigInteger.valueOf(offset * NANOS));
          if (exact.bitLength() < Long.SIZE) {
            assertEquals(exact.longValue(), VChrono.toInstantNanos(local, data, rule));
          }
        }
      }
    }
  }

  /** A range whose ends are more than a long apart takes the arm with masks. */
  @ParameterizedTest
  @DisplayName(
      "the widest range of microseconds takes the arm with masks, and half of it needs none")
  @EnumSource(VectorWidth.class)
  void theWidestRange(VectorWidth width) {
    var zone = ZoneOffset.ofHours(2);
    ZoneData data = Zones.of(zone.getRules());
    long end = Long.MAX_VALUE / 1_000_000 - 3 * DAY;
    long[] seconds = {-end, -end + 1, -1, 0, 1, end - 1, end};
    for (Resolve rule : RULES) {
      for (int count : new int[] {0, 2, 8}) {
        LocalSteps steps = steps(data, Shape.MICROS, rule, -end, end, count);
        assertFalse(steps.noMaskExact);
        check(width.species(), zone, steps, lanes(Shape.MICROS, seconds), null);
        LocalSteps half = steps(data, Shape.MICROS, rule, 0, end, count);
        assertTrue(half.noMaskExact);
        check(width.species(), zone, half,
            lanes(Shape.MICROS, new long[] {0, 1, end - 1, end}), null);
      }
    }
  }

  /** With no mask the first lane would be past the last change. */
  @ParameterizedTest
  @DisplayName("the offset is read with masks in a range whose ends are more than a long apart")
  @EnumSource(VectorWidth.class)
  void theOffsetInTheWidestRange(VectorWidth width) {
    ZoneData data = Zones.of(ZoneId.of("Asia/Kathmandu").getRules());
    long end = Long.MAX_VALUE / 1_000_000 - 3 * DAY;
    int last = data.size() - 1;
    long[][] cases = {{-end, data.secondsOf(0)}, {data.loOf(last) - 1, data.secondsOf(last)},
        {data.loOf(last), data.secondsOf(last + 1)}, {end, data.secondsOf(last + 1)}};
    LocalSteps steps = steps(data, Shape.MICROS, Resolve.GAP_END, -end, end, -1);
    assertFalse(steps.noMaskExact);
    for (long[] c : cases) {
      var x = LongVector.broadcast(width.species(), c[0] * 1_000_000);
      assertEquals(x.broadcast(c[1] * 1_000_000), ToInstant.offset(x, steps), "at " + c[0]);
    }
  }

  /** Nanoseconds in one long, to the first and the last that a range may have: 1677 to 2262. */
  @ParameterizedTest
  @DisplayName("a long of nanoseconds matches java.time to both ends, 1677 and 2262")
  @EnumSource(VectorWidth.class)
  void nanosToBothEnds(VectorWidth width) {
    long most = Long.MAX_VALUE - 2 * Inputs.MAX_OFFSET * NANOS;
    long least = -most - 1;
    long year = YEAR * NANOS;
    long[][] ranges = {{least, most}, {least, least + year}, {most - year, most}};
    for (long[] range : ranges) {
      // A zone with yearly rules has too many changes in the whole range.
      ZoneId zone = range[1] - range[0] == year ? LOS_ANGELES : ZoneOffset.ofHours(2);
      ZoneData data = Zones.of(zone.getRules());
      long[] in = ZoneFixtures.nanosOf(data, range[0], range[1]);
      for (Resolve rule : RULES) {
        for (int count : new int[] {2, 8}) {
          var steps = LocalSteps.ofNanos(data, rule, range[0], range[1], count);
          check(width.species(), zone, steps, new Lanes(Shape.NANOS, in, new long[in.length]),
              null);
        }
      }
    }
  }

  /** The thresholds of the steps that stand for no change are past the last local time. */
  @ParameterizedTest
  @DisplayName("a range may end inside a gap or an overlap")
  @EnumSource(VectorWidth.class)
  void theRangeEndsInsideAWindow(VectorWidth width) {
    ZoneData data = Zones.of(LOS_ANGELES.getRules());
    int first = data.localChanges(-100 * YEAR, YEAR_2025);
    for (int r = first; r < first + 4; r++) {
      long lo = data.loOf(r);
      for (long last : new long[] {lo, lo + 1800, data.hiOf(r) - 1}) {
        for (Shape shape : SHAPES) {
          for (Resolve rule : RULES) {
            check(width.species(), LOS_ANGELES, steps(data, shape, rule, lo - DAY, last, 8),
                lanes(shape, new long[] {lo - DAY, lo - 1, lo, last}), null);
          }
        }
      }
    }
  }

  /**
   * Lanes further below a window than half of a long. The arm with no mask takes the sign of the
   * distance. The bit beside the sign differs from it only that far away, and an odd difference of
   * offsets lets it through.
   */
  @ParameterizedTest
  @DisplayName("both arms are right over half of a long below a change by odd seconds")
  @EnumSource(VectorWidth.class)
  void farBelowAnOddChange(VectorWidth width) {
    int odd = 0;
    for (var set : Inputs.sets()) {
      ZoneData data = Zones.of(set.rules());
      if (data.size() == 0 || (data.secondsOf(1) - data.secondsOf(0)) % 2 == 0) {
        continue;
      }
      odd++;
      long lo = data.loOf(0);
      long far = lo - 1 - (1L << 62);
      for (Resolve rule : RULES) {
        LocalSteps steps = LocalSteps.of(data, rule, far, lo);
        assertTrue(steps.noMaskExact);
        for (long second : new long[] {far, far + 1, lo - 1}) {
          var x = LongVector.broadcast(width.species(), second);
          var expected = x.sub(data.secondsOf(0));
          for (boolean noMask : new boolean[] {false, true}) {
            assertEquals(expected, rule == Resolve.GAP_END ? ToInstant.gapEnd(x, steps, noMask)
                : ToInstant.earlier(x, steps, noMask), set.id());
          }
        }
      }
    }
    assertTrue(odd > 0, "no first change by an odd number of seconds");
  }

  /** The same for each of 8 steps. */
  @ParameterizedTest
  @DisplayName("both arms are right over half of a long below eight changes by odd seconds")
  @EnumSource(VectorWidth.class)
  void farBelowEightOddChanges(VectorWidth width) {
    ZoneData data = Zones.of(ZoneFixtures.eightOddChanges());
    long far = data.loOf(0) - 1 - (1L << 62);
    var x = LongVector.broadcast(width.species(), far);
    var expected = x.sub(data.secondsOf(0));
    for (Resolve rule : RULES) {
      LocalSteps steps = LocalSteps.of(data, rule, far, data.loOf(7));
      assertEquals(8, steps.count());
      assertTrue(steps.noMaskExact);
      for (boolean noMask : new boolean[] {false, true}) {
        assertEquals(expected, rule == Resolve.GAP_END ? ToInstant.gapEnd(x, steps, noMask)
            : ToInstant.earlier(x, steps, noMask), rule + ", with no mask: " + noMask);
      }
    }
  }

  /** Which ranges the arm with no mask takes, in each unit. */
  @Test
  @DisplayName("the arm with no mask is allowed up to its widest range, and no further")
  void noMaskIsExactToTheWidest() {
    ZoneData data = Zones.of(ZoneOffset.UTC.getRules());
    long half = Long.MAX_VALUE / 2;
    for (Shape shape : SHAPES) {
      long widest = Long.MAX_VALUE - 2 * DAY * shape.perSecond;
      assertTrue(noMaskExact(data, shape, -half, widest - half));
      assertFalse(noMaskExact(data, shape, -half, widest - half + 1));
      assertTrue(noMaskExact(data, shape, 7, 7));
      assertFalse(noMaskExact(data, shape, 8, 7));
      // The length is past a long.
      assertFalse(noMaskExact(data, shape, -half - half / 2, half + half / 2));
    }
  }

  private static boolean noMaskExact(ZoneData data, Shape shape, long least, long greatest) {
    return (switch (shape) {
      case SECONDS -> LocalSteps.of(data, Resolve.EARLIER, least, greatest);
      case MICROS -> LocalSteps.ofMicros(data, Resolve.EARLIER, least, greatest);
      case NANOS -> LocalSteps.ofNanos(data, Resolve.EARLIER, least, greatest);
    }).noMaskExact;
  }

  /** The widest range for the arm with no mask, whose last threshold is past its end. */
  @ParameterizedTest
  @DisplayName("both ends are right in the widest range with no mask, and in wider ones with masks")
  @EnumSource(VectorWidth.class)
  void theWidestRangeWithNoMask(VectorWidth width) {
    var zone = ZoneId.of("Asia/Kathmandu");
    ZoneData data = Zones.of(zone.getRules());
    long greatest = data.loOf(data.size() - 1) + 60;
    long widest = Long.MAX_VALUE - 2 * DAY;
    for (long length : new long[] {widest, widest + 1, Long.MAX_VALUE - 100}) {
      for (Resolve rule : RULES) {
        long least = greatest - length;
        LocalSteps steps = LocalSteps.of(data, rule, least, greatest);
        assertEquals(length == widest, steps.noMaskExact);
        long[] in = new long[width.species().length()];
        Arrays.fill(in, greatest);
        in[0] = least;
        long[] out = new long[in.length];
        var x = LongVector.fromArray(width.species(), in, 0);
        for (boolean noMask : new boolean[] {false, steps.noMaskExact}) {
          (rule == Resolve.GAP_END ? ToInstant.gapEnd(x, steps, noMask)
              : ToInstant.earlier(x, steps, noMask)).intoArray(out, 0);
          // java.time has no local time that far back, and the first offset holds before 1919.
          assertEquals(least - data.secondsOf(0), out[0]);
          assertEquals(VChrono.toInstant(greatest, data, rule), out[1]);
        }
      }
    }
  }

  @Test
  @DisplayName("steps give back the range they were made for")
  void stepsNameTheirRange() {
    ZoneData zone = Zones.of(LOS_ANGELES.getRules());
    for (LocalSteps s : List.of(LocalSteps.of(zone, Resolve.KEPT, -7, 5),
        LocalSteps.ofMicros(zone, Resolve.KEPT, -7, 5),
        LocalSteps.ofNanos(zone, Resolve.KEPT, -7, 5))) {
      assertEquals(-7, s.least());
      assertEquals(5, s.greatest());
    }
  }

  @Test
  @DisplayName(
      "toInstant refuses wrong rules, units, ranges, counts and nulls, and says what is wrong")
  void refusals() {
    ZoneData zone = Zones.of(LOS_ANGELES.getRules());
    LongVector x = LongVector.zero(LongVector.SPECIES_PREFERRED);
    LocalSteps earlier = LocalSteps.of(zone, Resolve.EARLIER, 0, 1);
    LocalSteps kept = LocalSteps.of(zone, Resolve.KEPT, 0, 1);
    LocalSteps micros = LocalSteps.ofMicros(zone, Resolve.EARLIER, 0, 1);
    refused("steps must be 0, 2 or 8, not 3",
        () -> LocalSteps.of(zone, Resolve.EARLIER, 0, 1, 3));
    refused("a range of " + zone.localChanges(0, 10 * YEAR) + " changes does not fit 8 steps",
        () -> LocalSteps.of(zone, Resolve.EARLIER, 0, 10 * YEAR));
    ZoneData broken = ZoneData.build(ZoneFixtures.outOfYear());
    refused("the zone is not served: " + broken.check().failure(),
        () -> LocalSteps.of(broken, Resolve.EARLIER, 0, 1));
    refused("the zone is not served: " + broken.check().failure(),
        () -> LocalSteps.of(broken, Resolve.EARLIER, 0, 1, 8));
    String room = "a range within 36 hours of an end of a long";
    long margin = 2 * Inputs.MAX_OFFSET;
    long end = Long.MAX_VALUE - margin;
    assertEquals(0, LocalSteps.of(Zones.of(ZoneOffset.UTC.getRules()), Resolve.EARLIER, end, end)
        .count());
    refused(room, () -> LocalSteps.of(zone, Resolve.EARLIER, end, end + 1));
    long microEnd = Long.MIN_VALUE + margin * 1_000_000;
    refused(room, () -> LocalSteps.ofMicros(zone, Resolve.EARLIER, microEnd - 1, microEnd));
    long nanoEnd = Long.MAX_VALUE - margin * NANOS;
    refused(room, () -> LocalSteps.ofNanos(zone, Resolve.EARLIER, nanoEnd, nanoEnd + 1));
    String notKept = "toInstant does not take KEPT: use toInstantKept";
    refused(notKept, () -> VChrono.toInstant(x, kept));
    refused(notKept, () -> VChrono.toInstant(0, zone, Resolve.KEPT));
    LocalSteps gapEnd = LocalSteps.of(zone, Resolve.GAP_END, 0, 1);
    refused("toInstant does not take GAP_END: use toInstantGapEnd",
        () -> VChrono.toInstant(x, gapEnd));
    refused("toInstantGapEnd takes GAP_END steps, not EARLIER",
        () -> VChrono.toInstantGapEnd(x, earlier));
    refused("the steps are in SECONDS, not MICROS", () -> VChrono.toInstantGapEndMicros(x, gapEnd));
    refused("the steps are in SECONDS, not NANOS", () -> VChrono.toInstantGapEndNanos(x, gapEnd));
    LocalSteps gapEndNanos = LocalSteps.ofNanos(zone, Resolve.GAP_END, 0, 1);
    refused("the steps are in NANOS, not SECONDS", () -> VChrono.toInstantGapEnd(x, gapEndNanos));
    refused("toInstantGapEnd takes GAP_END steps, not EARLIER",
        () -> VChrono.toInstantGapEndMicros(x, micros));
    LocalSteps laterNanos = LocalSteps.ofNanos(zone, Resolve.LATER, 0, 1);
    refused("toInstantGapEnd takes GAP_END steps, not LATER",
        () -> VChrono.toInstantGapEndNanos(x, laterNanos));
    isNull("localSecond", () -> VChrono.toInstantGapEnd(null, gapEnd));
    isNull("live", () -> VChrono.toInstantGapEnd(x, gapEnd, null));
    refused("insideGap takes GAP_END steps, not EARLIER", () -> VChrono.insideGap(x, earlier));
    LocalSteps later = LocalSteps.of(zone, Resolve.LATER, 0, 1);
    refused("insideGap takes GAP_END steps, not LATER", () -> VChrono.insideGap(x, later));
    refused("the steps are in MICROS, not SECONDS", () -> VChrono.toInstant(x, micros));
    refused("the steps are in SECONDS, not MICROS", () -> VChrono.toInstantMicros(x, earlier));
    LocalSteps nanos = LocalSteps.ofNanos(zone, Resolve.EARLIER, 0, 1);
    refused("the steps are in NANOS, not SECONDS", () -> VChrono.toInstant(x, nanos));
    refused("the steps are in MICROS, not NANOS", () -> VChrono.toInstantNanos(x, micros));
    refused("the steps are in SECONDS, not NANOS", () -> VChrono.toInstantKeptNanos(x, x, kept));
    isNull("zone", () -> LocalSteps.of(null, Resolve.EARLIER, 0, 1));
    isNull("zone", () -> LocalSteps.ofMicros(null, Resolve.EARLIER, 0, 1));
    isNull("zone", () -> LocalSteps.ofNanos(null, Resolve.EARLIER, 0, 1));
    isNull("zone", () -> VChrono.toInstantMicros(0, null, Resolve.GAP_END));
    isNull("rule", () -> LocalSteps.of(zone, null, 0, 1));
    isNull("localSecond", () -> VChrono.toInstant(null, earlier));
    isNull("localMicro", () -> VChrono.toInstantMicros(null, micros));
    isNull("steps", () -> VChrono.toInstant(x, null));
    isNull("live", () -> VChrono.toInstant(x, earlier, null));
  }

  private static void refused(String message, Executable call) {
    assertEquals(message, assertThrows(IllegalArgumentException.class, call).getMessage());
  }

  private static void isNull(String name, Executable call) {
    assertEquals(name, assertThrows(NullPointerException.class, call).getMessage());
  }

  // A loop for each rule, as a caller has: a loop that chose the rule in each step would box.

  private static void earlier(LocalSteps steps, long[] in, long[] out) {
    VectorSpecies<Long> species = LongVector.SPECIES_PREFERRED;
    for (int i = 0; i < in.length; i += species.length()) {
      VChrono.toInstant(LongVector.fromArray(species, in, i), steps).intoArray(out, i);
    }
  }

  private static void gapEnd(LocalSteps steps, long[] in, long[] out) {
    VectorSpecies<Long> species = LongVector.SPECIES_PREFERRED;
    for (int i = 0; i < in.length; i += species.length()) {
      VChrono.toInstantGapEnd(LongVector.fromArray(species, in, i), steps).intoArray(out, i);
    }
  }

  private static void kept(LocalSteps steps, long[] in, long[] kept, long[] out) {
    VectorSpecies<Long> species = LongVector.SPECIES_PREFERRED;
    for (int i = 0; i < in.length; i += species.length()) {
      var x = LongVector.fromArray(species, in, i);
      VChrono.toInstantKept(x, LongVector.fromArray(species, kept, i), steps).intoArray(out, i);
    }
  }

  /**
   * As {@code OfInstantTest.aCallAllocatesNothing}: the rules and the ranges follow each other. Two
   * lanes on x86 take the arm with no mask, and there the loops of {@code GAP_END} and {@code KEPT}
   * with 8 steps are past C2's limit on a loop's graph ({@code PLAN.md}, "The API's two levels").
   */
  @Test
  @DisplayName("a call allocates nothing after warm-up, for each rule and range within C2's limits")
  @Tag("alone")
  void aCallAllocatesNothing() {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    assumeTrue(bean.isThreadAllocatedMemorySupported());
    boolean narrow = ToLocal.X86 && LongVector.SPECIES_PREFERRED.length() == 2;
    var lengths = new ArrayList<Long>(List.of(1000L, YEAR, 4 * YEAR));
    if (!narrow) {
      // A short range again. After the loops past the limit it may allocate too.
      lengths.add(1000L);
    }
    long id = Thread.currentThread().threadId();
    var random = new SplittableRandom(ZoneFixtures.SEED);
    ZoneData zone = Zones.of(LOS_ANGELES.getRules());
    long[] kept = random.longs(64, 7, 9).map(hours -> -hours * 3600).toArray();
    long[] out = new long[64];
    var allocating = new LinkedHashMap<String, Long>();
    for (long length : lengths) {
      for (Resolve rule : Resolve.values()) {
        long[] in = random.longs(64, YEAR_2025, YEAR_2025 + length).toArray();
        LocalSteps steps = LocalSteps.of(zone, rule, YEAR_2025, YEAR_2025 + length);
        // The JIT compiles beside this thread, so the calls run until it is done or time is up.
        long until = System.nanoTime() + 5_000_000_000L;
        long allocated;
        do {
          long before = bean.getThreadAllocatedBytes(id);
          for (int i = 0; i < 1000; i++) {
            switch (rule) {
              case EARLIER, LATER -> earlier(steps, in, out);
              case GAP_END -> gapEnd(steps, in, out);
              case KEPT -> kept(steps, in, kept, out);
            }
          }
          allocated = bean.getThreadAllocatedBytes(id) - before;
        } while (allocated > 8192 && System.nanoTime() < until);
        if (allocated > 8192) {
          allocating.put(rule + ", " + steps.count() + " steps", allocated);
        }
      }
    }
    if (narrow) {
      allocating.keySet().removeAll(List.of("GAP_END, 8 steps", "KEPT, 8 steps"));
    }
    assertEquals(Map.of(), allocating, "bytes in 1000 calls");
  }
}

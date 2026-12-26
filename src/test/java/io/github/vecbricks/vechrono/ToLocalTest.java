/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.opentest4j.AssertionFailedError;

/** {@link VChrono#toLocal} by steps, in seconds and in microseconds, against {@code java.time}. */
class ToLocalTest {

  private static final long YEAR_2025 = 1_735_689_600L;
  private static final long YEAR = 365 * 86_400L;
  private static final long YEAR_2200 = 7_258_118_400L;
  private static final ZoneId LOS_ANGELES = ZoneId.of("America/Los_Angeles");
  private static final List<Shape> SHAPES = List.of(Shape.values());

  /** A form over whole vectors. */
  private interface Form {
    LongVector apply(LongVector first, ZoneSteps steps);
  }

  static Map<String, Executable> faultCatchers() {
    var species = LongVector.SPECIES_PREFERRED;
    var bodies = new LinkedHashMap<String, Executable>();
    bodies.put("toLocal.gtForGe", () -> atEveryChange(species, ToLocalTest::masked));
    bodies.put("toLocal.deltaSign", () -> everyCountBody(species, ToLocalTest::noMask));
    bodies.put("toLocal.noMaskOffByOne", () -> atEveryChange(species, ToLocalTest::noMask));
    bodies.put("toLocal.maskedLaneTouched", () -> maskedLanesBody(species));
    var catchers = new LinkedHashMap<String, Executable>();
    bodies.forEach((name, body) ->
        catchers.put(name, () -> PlantedFaultTest.assertCaught(name, body)));
    return catchers;
  }

  private static LongVector masked(LongVector x, ZoneSteps steps) {
    return x.add(ToLocal.maskedOffset(x, steps));
  }

  private static LongVector noMask(LongVector x, ZoneSteps steps) {
    return x.add(ToLocal.noMaskOffset(x, steps));
  }

  private static LongVector publicForm(LongVector first, ZoneSteps steps) {
    return switch (steps.unit()) {
      case SECONDS -> VChrono.toLocal(first, steps);
      case MICROS -> VChrono.toLocalMicros(first, steps);
      case NANOS -> VChrono.toLocalNanos(first, steps);
    };
  }

  private static ZoneSteps steps(ZoneData zone, Shape shape, long least, long greatest, int count) {
    return ZoneFixtures.zoneSteps(zone, shape, least, greatest, count);
  }

  private static ZoneSteps steps(ZoneData zone, Shape shape, long least, long greatest) {
    return ZoneFixtures.zoneSteps(zone, shape, least, greatest, -1);
  }

  /** The seconds as lanes of the shape; in a finer unit also the last one of each second. */
  private static Lanes lanes(Shape shape, long[] seconds) {
    long[] first = shape == Shape.SECONDS ? seconds
        : Arrays.stream(seconds).flatMap(s -> LongStream.of(
            s * shape.perSecond, s * shape.perSecond + shape.perSecond - 1)).toArray();
    return new Lanes(shape, first, new long[first.length]);
  }

  private static void check(VectorSpecies<Long> species, Form form, ZoneId zone, ZoneSteps steps,
      Lanes lanes) {
    Lanes in = lanes.padTo(species.length());
    Lanes got = in.copy();
    for (int i = 0; i < in.length(); i += species.length()) {
      form.apply(LongVector.fromArray(species, in.first(), i), steps).intoArray(got.first(), i);
    }
    new Oracle.Call("toLocal", zone, in).check(got, lane -> Oracle.toLocal(zone, lane.value()));
  }

  private static long[] random(long from, long until, int n) {
    return Inputs.random(new SplittableRandom(ZoneFixtures.SEED), from, until, n);
  }

  // ---------------------------------------------------------------------------------------------

  /** Around each change of each zone, in a range that starts at the change before it. */
  private static void atEveryChange(VectorSpecies<Long> species, Form form) {
    ZoneFixtures.eachSet(Inputs.sets(), (set, wrong) -> {
      ZoneData data = Zones.of(set.rules());
      ZoneId zone = ZoneId.of(set.id());
      try {
        for (int r = 0; r < data.size(); r++) {
          long at = data.atOf(r);
          long least = r == 0 ? at - 7200 : data.atOf(r - 1);
          long greatest = r + 1 == data.size() ? at + 7200 : data.atOf(r + 1);
          long[] seconds = LongStream.concat(
              LongStream.of(least, at - 1, at, at + 1, greatest),
              LongStream.rangeClosed(-8, 8).map(i -> at + 900 * i)).toArray();
          for (Shape shape : ZoneFixtures.shapes(least, greatest)) {
            check(species, form, zone, steps(data, shape, least, greatest), lanes(shape, seconds));
          }
        }
      } catch (AssertionFailedError e) {
        wrong.add(e.getMessage());
      }
    });
  }

  @ParameterizedTest
  @DisplayName("toLocal matches java.time around every change of every zone")
  @EnumSource(VectorWidth.class)
  void atEveryChange(VectorWidth width) {
    atEveryChange(width.species(), ToLocalTest::publicForm);
  }

  /** Each arm by itself, whichever one the host takes. */
  @ParameterizedTest
  @DisplayName("the arm with masks and the one without match java.time around every change")
  @EnumSource(VectorWidth.class)
  void eachArmAtEveryChange(VectorWidth width) {
    atEveryChange(width.species(), ToLocalTest::masked);
    atEveryChange(width.species(), ToLocalTest::noMask);
  }

  /** The same lanes under every number of steps that holds the range's changes. */
  private static void everyCountBody(VectorSpecies<Long> species, Form form) {
    int fives = 0;
    for (ZoneId zone : Inputs.hardZones()) {
      ZoneData data = Zones.of(zone.getRules());
      // Around 2025, which every shape holds.
      int last = (int) Math.min(data.size() - 1, data.rank(YEAR_2025));
      long[][] ranges = {{YEAR_2025, YEAR_2025 + 7 * 86_400}, {YEAR_2025, YEAR_2025 + YEAR},
          last < 5 ? new long[] {0, 0} : new long[] {data.atOf(last - 5), data.atOf(last)}};
      for (long[] range : ranges) {
        int changes = data.changes(range[0], range[1]);
        fives += changes == 5 ? 1 : 0;
        long[] seconds = random(range[0], range[1] + 1, 256);
        for (int count : new int[] {0, 2, 8}) {
          for (Shape shape : count < changes
              ? List.<Shape>of() : ZoneFixtures.shapes(range[0], range[1])) {
            ZoneSteps steps = steps(data, shape, range[0], range[1], count);
            assertEquals(count, steps.count());
            check(species, form, zone, steps, lanes(shape, seconds));
          }
        }
      }
    }
    assertTrue(fives > 0, "no range of 5 changes");
  }

  @ParameterizedTest
  @DisplayName("every number of steps that holds the changes of a range matches java.time")
  @EnumSource(VectorWidth.class)
  void everyCount(VectorWidth width) {
    everyCountBody(width.species(), ToLocalTest::masked);
    everyCountBody(width.species(), ToLocalTest::noMask);
  }

  /** Every number of changes that 8 steps hold, on both sides of each change. */
  @ParameterizedTest
  @DisplayName("8 steps hold a range of 1 to 8 changes, on both sides of each change")
  @EnumSource(VectorWidth.class)
  void everyNumberOfChanges(VectorWidth width) {
    ZoneData data = Zones.of(LOS_ANGELES.getRules());
    int first = (int) data.localRank(YEAR_2025);
    for (int n = 1; n <= 8; n++) {
      long least = data.atOf(first);
      long greatest = data.atOf(first + n);
      assertEquals(n, data.changes(least, greatest));
      long[] seconds = LongStream.rangeClosed(first + 1, first + n).map(data::atOf)
          .flatMap(at -> LongStream.of(at - 1, at)).toArray();
      for (Shape shape : SHAPES) {
        ZoneSteps steps = steps(data, shape, least, greatest, 8);
        check(width.species(), ToLocalTest::masked, LOS_ANGELES, steps, lanes(shape, seconds));
        check(width.species(), ToLocalTest::noMask, LOS_ANGELES, steps, lanes(shape, seconds));
      }
    }
  }

  /**
   * Lanes further below a change than half of a long. The arm with no mask takes the sign of the
   * distance, and a bit beside the sign shows only there, under an odd difference of offsets. No
   * unit but the second has one, and java.time has no such second, so the entry's offsets answer.
   */
  @ParameterizedTest
  @DisplayName("both arms are right over half of a long below a change by odd seconds")
  @EnumSource(VectorWidth.class)
  void farBelowAnOddChange(VectorWidth width) {
    var species = width.species();
    int odd = 0;
    for (var set : Inputs.sets()) {
      ZoneData data = Zones.of(set.rules());
      if (data.size() == 0 || (data.secondsOf(1) - data.secondsOf(0)) % 2 == 0) {
        continue;
      }
      odd++;
      long at = data.atOf(0);
      long far = at - 1 - (1L << 62);
      ZoneSteps steps = ZoneSteps.of(data, far, at);
      assertTrue(steps.noMaskExact());
      for (long second : new long[] {far, far + 1, at - 1, at}) {
        var x = LongVector.broadcast(species, second);
        var expected = x.broadcast(data.secondsOf(second < at ? 0 : 1));
        assertEquals(expected, ToLocal.maskedOffset(x, steps), set.id());
        assertEquals(expected, ToLocal.noMaskOffset(x, steps), set.id());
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
    long far = data.atOf(0) - 1 - (1L << 62);
    ZoneSteps steps = ZoneSteps.of(data, far, data.atOf(7));
    assertEquals(8, steps.count());
    assertTrue(steps.noMaskExact());
    var x = LongVector.broadcast(width.species(), far);
    var expected = x.broadcast(data.secondsOf(0));
    assertEquals(expected, ToLocal.maskedOffset(x, steps));
    assertEquals(expected, ToLocal.noMaskOffset(x, steps));
  }

  /** The caller keeps the second word: the whole value is then java.time's, to the nanosecond. */
  @ParameterizedTest
  @DisplayName("toLocal is right to the nanosecond when the caller keeps the second word")
  @EnumSource(VectorWidth.class)
  void secondWordIsLeftAlone(VectorWidth width) {
    var species = width.species();
    for (ZoneId zone : Inputs.hardZones()) {
      for (Shape shape : SHAPES) {
        ZoneSteps steps =
            steps(Zones.of(zone.getRules()), shape, YEAR_2025, YEAR_2025 + YEAR);
        long[] first = lanes(shape, random(YEAR_2025, YEAR_2025 + YEAR, 256)).first();
        check(species, ToLocalTest::publicForm, zone, steps,
            Lanes.cross(shape, first, Inputs.secondWords(shape)));
      }
    }
  }

  private static void maskedLanesBody(VectorSpecies<Long> species) {
    ZoneData data = Zones.of(LOS_ANGELES.getRules());
    for (Shape shape : SHAPES) {
      ZoneSteps steps = steps(data, shape, YEAR_2025, YEAR_2025 + YEAR);
      for (VectorMask<Long> live : Inputs.masks(species, ZoneFixtures.SEED)) {
        long[] first = lanes(shape, random(YEAR_2025, YEAR_2025 + YEAR, species.length())).first();
        var in = new Lanes(shape, Arrays.copyOf(first, species.length()),
            new long[species.length()]);
        Lanes got = in.copy();
        var x = LongVector.fromArray(species, in.first(), 0);
        (switch (shape) {
          case SECONDS -> VChrono.toLocal(x, steps, live);
          case MICROS -> VChrono.toLocalMicros(x, steps, live);
          case NANOS -> VChrono.toLocalNanos(x, steps, live);
        }).intoArray(got.first(), 0);
        new Oracle.Call("toLocal", LOS_ANGELES, in).withLive(live.toArray())
            .check(got, lane -> Oracle.toLocal(LOS_ANGELES, lane.value()));
      }
    }
  }

  @ParameterizedTest
  @DisplayName("only the live lanes get the local time, and the others stay as they were")
  @EnumSource(VectorWidth.class)
  void maskedLanes(VectorWidth width) {
    maskedLanesBody(width.species());
  }

  /** Years that only the yearly rules answer: one inside the cycle held, one far past it. */
  @ParameterizedTest
  @DisplayName("toLocal matches java.time in 2437 and 9999, which only yearly rules answer")
  @EnumSource(VectorWidth.class)
  void yearsPastTheStoredChanges(VectorWidth width) {
    var species = width.species();
    for (var set : Inputs.sets()) {
      ZoneData data = Zones.of(set.rules());
      for (int year : data.block() == 0 ? new int[0] : new int[] {2437, 9999}) {
        long least = LocalDateTime.of(year, 1, 1, 0, 0).toEpochSecond(ZoneOffset.UTC);
        for (Shape shape : List.of(Shape.SECONDS, Shape.MICROS)) {
          check(species, ToLocalTest::publicForm, ZoneId.of(set.id()),
              steps(data, shape, least, least + YEAR),
              lanes(shape, random(least, least + YEAR, 512)));
        }
      }
    }
  }

  @ParameterizedTest
  @DisplayName("toLocal matches java.time at both ends of the range of each shape")
  @EnumSource(VectorWidth.class)
  void endsOfTheRange(VectorWidth width) {
    var species = width.species();
    long[] ends = {LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC) + Inputs.MAX_OFFSET,
        LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC) - Inputs.MAX_OFFSET};
    for (ZoneId zone : Inputs.hardZones()) {
      ZoneData data = Zones.of(zone.getRules());
      for (long end : ends) {
        check(species, ToLocalTest::publicForm, zone, ZoneSteps.of(data, end, end),
            new Lanes(Shape.SECONDS, new long[] {end}, new long[1]));
      }
      for (Shape shape : List.of(Shape.MICROS, Shape.NANOS)) {
        long margin = 2 * Inputs.MAX_OFFSET * shape.perSecond;
        for (long end : new long[] {Long.MIN_VALUE + margin, Long.MAX_VALUE - margin}) {
          check(species, ToLocalTest::publicForm, zone, shape == Shape.MICROS
                  ? ZoneSteps.ofMicros(data, end, end) : ZoneSteps.ofNanos(data, end, end),
              new Lanes(shape, new long[] {end}, new long[1]));
        }
      }
    }
  }

  /** A range whose width is no long, where the arm with no mask may not be taken. */
  @Test
  @DisplayName("the arm with no mask is not taken for a range whose width is no long")
  void aRangeWiderThanALong() {
    ZoneData data = ZoneData.build(ZoneOffset.ofHours(1).getRules());
    assertFalse(ZoneSteps.of(data, Long.MIN_VALUE, Long.MAX_VALUE).noMaskExact());
    assertFalse(ZoneSteps.of(data, -2, Long.MAX_VALUE).noMaskExact());
    assertTrue(ZoneSteps.of(data, -1, Long.MAX_VALUE - 1).noMaskExact());
    assertFalse(ZoneSteps.of(data, 1, 0).noMaskExact());
  }

  /** The widest range of a zone with a change: the arm with no mask is wrong at its end. */
  @Test
  @DisplayName("toLocal is right where the arm with no mask would be wrong")
  void theArmWithNoMaskIsNotTakenWhereItIsWrong() {
    ZoneId zone = ZoneId.of("Africa/Addis_Ababa");
    long margin = 2 * Inputs.MAX_OFFSET * Shape.MICROS.perSecond;
    long end = Long.MAX_VALUE - margin;
    ZoneSteps steps = ZoneSteps.ofMicros(Zones.of(zone.getRules()), Long.MIN_VALUE + margin, end);
    var in = new Lanes(Shape.MICROS, new long[] {end}, new long[1]);
    check(LongVector.SPECIES_128, ToLocalTest::publicForm, zone, steps, in);
    check(LongVector.SPECIES_PREFERRED, ToLocalTest::publicForm, zone, steps, in);
    assertThrows(AssertionFailedError.class,
        () -> check(LongVector.SPECIES_128, ToLocalTest::noMask, zone, steps, in));
  }

  @Test
  @DisplayName("the scalar forms match java.time, to the ends of a long of nanoseconds")
  void scalarTwins() {
    for (ZoneId zone : Inputs.hardZones()) {
      ZoneData data = Zones.of(zone.getRules());
      for (long second : random(-2 * YEAR_2025, 8 * YEAR_2025, 1000)) {
        long expected = Oracle.toLocal(zone, new Pair(second, 0)).seconds();
        assertEquals(expected, VChrono.toLocal(second, data));
        assertEquals(expected * 1_000_000 + 999_999,
            VChrono.toLocalMicros(second * 1_000_000 + 999_999, data));
        if (Math.abs(second) < YEAR_2200) {
          assertEquals(expected * 1_000_000_000 + 999_999_999,
              VChrono.toLocalNanos(second * 1_000_000_000 + 999_999_999, data));
        }
      }
      for (long instant : new long[] {Long.MIN_VALUE, Long.MIN_VALUE + 1, Long.MAX_VALUE}) {
        Pair in = Shape.NANOS.pair(instant, 0);
        long offset = Oracle.toLocal(zone, in).seconds() - in.seconds();
        var exact = BigInteger.valueOf(instant).add(BigInteger.valueOf(offset * 1_000_000_000));
        if (exact.bitLength() < Long.SIZE) {
          assertEquals(exact.longValue(), VChrono.toLocalNanos(instant, data));
        }
      }
    }
  }

  /** The microsecond before a change of 1883 belongs to the second before it, not after it. */
  @Test
  @DisplayName("the microsecond before a change of 1883 belongs to the second before it")
  void theMicrosecondBeforeAChangeBefore1970() {
    ZoneData data = Zones.of(LOS_ANGELES.getRules());
    long at = data.atOf(0);
    assertTrue(at < 0);
    var in = new Lanes(Shape.MICROS, new long[] {at * 1_000_000 - 1}, new long[1]);
    long expected = Shape.MICROS.first(Oracle.toLocal(LOS_ANGELES, in.pair(0)));
    assertEquals(expected, VChrono.toLocalMicros(in.first()[0], data));
    ZoneSteps steps = ZoneSteps.ofMicros(data, in.first()[0], at * 1_000_000);
    assertEquals(2, steps.count());
    check(LongVector.SPECIES_PREFERRED, ToLocalTest::publicForm, LOS_ANGELES, steps, in);
  }

  @Test
  @DisplayName("0 to 4 changes take 0, 2 or 8 steps, the fewest that hold them")
  void theFewestSteps() {
    int[] steps = {0, 2, 2, 8, 8};
    for (int changes = 0; changes < steps.length; changes++) {
      assertEquals(steps[changes], ZoneSteps.stepsFor(changes), "changes: " + changes);
    }
  }

  @Test
  @DisplayName("steps give back the range they were made for")
  void stepsNameTheirRange() {
    ZoneData zone = Zones.of(LOS_ANGELES.getRules());
    for (ZoneSteps s : List.of(ZoneSteps.of(zone, -7, 5), ZoneSteps.ofMicros(zone, -7, 5),
        ZoneSteps.ofNanos(zone, -7, 5))) {
      assertEquals(-7, s.least());
      assertEquals(5, s.greatest());
    }
  }

  @Test
  @DisplayName("toLocal refuses wrong units, ranges, counts and nulls, and says what is wrong")
  void refusals() {
    ZoneData zone = Zones.of(LOS_ANGELES.getRules());
    LongVector x = LongVector.zero(LongVector.SPECIES_PREFERRED);
    ZoneSteps seconds = ZoneSteps.of(zone, 0, 1);
    ZoneSteps micros = ZoneSteps.ofMicros(zone, 0, 1);
    refused("steps must be 0, 2 or 8, not 3", () -> ZoneSteps.of(zone, 0, 1, 3));
    refused("a range of " + zone.changes(0, 10 * YEAR) + " changes does not fit 8 steps",
        () -> ZoneSteps.of(zone, 0, 10 * YEAR));
    ZoneData broken = ZoneData.build(ZoneFixtures.outOfYear());
    refused("the zone is not served: " + broken.check().failure(),
        () -> ZoneSteps.of(broken, 0, 1));
    refused("the zone is not served: " + broken.check().failure(),
        () -> ZoneSteps.of(broken, 0, 1, 8));
    long margin = 2 * Inputs.MAX_OFFSET * Shape.MICROS.perSecond;
    refused("a range within 36 hours of an end of a long",
        () -> ZoneSteps.ofMicros(zone, Long.MIN_VALUE + margin - 1, 0, 8));
    refused("a range within 36 hours of an end of a long",
        () -> ZoneSteps.ofMicros(zone, 0, Long.MAX_VALUE - margin + 1, 8));
    long nanoMargin = 2 * Inputs.MAX_OFFSET * Shape.NANOS.perSecond;
    refused("a range within 36 hours of an end of a long",
        () -> ZoneSteps.ofNanos(zone, Long.MIN_VALUE + nanoMargin - 1, 0, 8));
    refused("a range within 36 hours of an end of a long",
        () -> ZoneSteps.ofNanos(zone, 0, Long.MAX_VALUE - nanoMargin + 1, 8));
    refused("the steps are in MICROS, not NANOS", () -> VChrono.toLocalNanos(x, micros));
    refused("the steps are in NANOS, not MICROS",
        () -> VChrono.toLocalMicros(x, ZoneSteps.ofNanos(zone, 0, 1)));
    isNull("epochNano", () -> VChrono.toLocalNanos(null, ZoneSteps.ofNanos(zone, 0, 1)));
    refused("the steps are in MICROS, not SECONDS", () -> VChrono.toLocal(x, micros));
    refused("the steps are in SECONDS, not MICROS", () -> VChrono.toLocalMicros(x, seconds));
    VectorMask<Long> live = x.species().maskAll(true);
    refused("the steps are in MICROS, not SECONDS", () -> VChrono.toLocal(x, micros, live));
    refused("the steps are in SECONDS, not MICROS",
        () -> VChrono.toLocalMicros(x, seconds, live));
    refused("the steps are in MICROS, not NANOS", () -> VChrono.toLocalNanos(x, micros, live));
    isNull("zone", () -> ZoneSteps.of(null, 0, 1));
    isNull("epochSecond", () -> VChrono.toLocal(null, seconds));
    isNull("epochMicro", () -> VChrono.toLocalMicros(null, micros));
    isNull("steps", () -> VChrono.toLocal(x, null));
    isNull("live", () -> VChrono.toLocal(x, seconds, null));
  }

  private static void refused(String message, Executable call) {
    assertEquals(message, assertThrows(IllegalArgumentException.class, call).getMessage());
  }

  private static void isNull(String name, Executable call) {
    assertEquals(name, assertThrows(NullPointerException.class, call).getMessage());
  }
}

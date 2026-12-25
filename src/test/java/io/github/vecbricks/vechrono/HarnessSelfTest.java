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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.function.Function;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.opentest4j.AssertionFailedError;

/**
 * Tests of the harness itself: the check passes a correct form in every shape at every width, and
 * fails on one wrong word of one lane; the three shapes hold one value; and the oracle resolves
 * gaps and overlaps by the three rules.
 *
 * <p>The form under test is a stand-in, {@code toLocal} in a zone of the fixed offset +01:00. It
 * reads {@link Faults} as a form does; the fault runs are {@link PlantedFaultTest}'s.
 */
class HarnessSelfTest {

  private static final boolean OFF_BY_ONE = Faults.is("selftest.offByOne");
  private static final boolean NOT_LIVE_LANE = Faults.is("selftest.notLiveLane");

  private static final ZoneId ZONE = ZoneOffset.ofHours(1);

  // ---------------------------------------------------------------------------------------------
  // The stand-in for a form

  private static LongVector fake(Shape shape, LongVector first) {
    LongVector local = first.add(3600 * shape.perSecond);
    return OFF_BY_ONE ? local.withLane(0, local.lane(0) + 1) : local;
  }

  private static LongVector fake(Shape shape, LongVector first, VectorMask<Long> live) {
    LongVector local = fake(shape, first);
    return NOT_LIVE_LANE ? local : first.blend(local, live);
  }

  private static Lanes inputs(Shape shape) {
    return Lanes.cross(shape, Inputs.around(0, 32, 1), Inputs.secondWords(shape));
  }

  private static Pair expected(Oracle.Lane lane) {
    return Oracle.toLocal(ZONE, lane.value());
  }

  private static void fakePassesBody(VectorSpecies<Long> species) {
    for (Shape shape : Shape.values()) {
      Lanes in = inputs(shape).padTo(species.length());
      Lanes got = in.copy();
      for (int i = 0; i < in.length(); i += species.length()) {
        fake(shape, LongVector.fromArray(species, in.first(), i)).intoArray(got.first(), i);
      }
      new Oracle.Call("fake", ZONE, in).check(got, HarnessSelfTest::expected);
    }
  }

  private static void fakeMaskedPassesBody(VectorSpecies<Long> species) {
    for (Shape shape : Shape.values()) {
      Lanes in = inputs(shape).padTo(species.length());
      for (VectorMask<Long> mask : Inputs.masks(species, 1)) {
        Lanes got = in.copy();
        boolean[] live = new boolean[in.length()];
        for (int i = 0; i < in.length(); i += species.length()) {
          fake(shape, LongVector.fromArray(species, in.first(), i), mask)
              .intoArray(got.first(), i);
          mask.intoArray(live, i);
        }
        new Oracle.Call("fakeMasked", ZONE, in).withLive(live)
            .check(got, HarnessSelfTest::expected);
      }
    }
  }

  static Map<String, Executable> faultCatchers() {
    var catchers = new LinkedHashMap<String, Executable>();
    catchers.put("selftest.offByOne", () -> PlantedFaultTest.assertCaught(
        "selftest.offByOne", () -> fakePassesBody(LongVector.SPECIES_PREFERRED)));
    catchers.put("selftest.notLiveLane", () -> PlantedFaultTest.assertCaught(
        "selftest.notLiveLane", () -> fakeMaskedPassesBody(LongVector.SPECIES_PREFERRED)));
    return catchers;
  }

  @ParameterizedTest
  @EnumSource(VectorWidth.class)
  void fakePasses(VectorWidth width) {
    fakePassesBody(width.species());
  }

  @ParameterizedTest
  @EnumSource(VectorWidth.class)
  void fakeMaskedPasses(VectorWidth width) {
    fakeMaskedPassesBody(width.species());
  }

  // ---------------------------------------------------------------------------------------------
  // The check fails on one wrong word, and says which

  private static Lanes correct(Lanes in, Function<Pair, Pair> form) {
    var values = new ArrayList<Pair>();
    for (int i = 0; i < in.length(); i++) {
      values.add(form.apply(in.pair(i)));
    }
    return Lanes.of(in.shape(), values);
  }

  private static void assertFails(
      Oracle.Call call, Lanes got, Function<Oracle.Lane, Pair> expected, String... parts) {
    String message = assertThrows(
        AssertionFailedError.class, () -> call.check(got, expected)).getMessage();
    for (String part : parts) {
      assertTrue(message.contains(part), () -> "no '" + part + "' in: " + message);
    }
  }

  @ParameterizedTest
  @EnumSource(Shape.class)
  void checkFailsOnOneWord(Shape shape) {
    Lanes in = inputs(shape);
    var call = new Oracle.Call("fake", ZONE, in);
    Lanes good = correct(in, p -> Oracle.toLocal(ZONE, p));
    call.check(good, HarnessSelfTest::expected);

    Lanes wrongFirst = good.copy();
    wrongFirst.first()[2]--;
    assertFails(call, wrongFirst, HarnessSelfTest::expected,
        shape + " +01:00 lane 2: input " + in.first()[2], "tzdb " + Inputs.tzdb());

    Lanes wrongSecond = good.copy();
    wrongSecond.second()[1]++;
    if (shape.hasSecondWord()) {
      assertFails(call, wrongSecond, HarnessSelfTest::expected,
          "lane 1: input " + in.first()[1] + " " + in.second()[1]);
    } else {
      call.check(wrongSecond, HarnessSelfTest::expected);
    }
  }

  @ParameterizedTest
  @EnumSource(Shape.class)
  void checkReadsKeptDeltaAndLive(Shape shape) {
    Lanes in = inputs(shape);
    long[] kept = new long[in.length()];
    kept[1] = 1;
    kept[2] = 3600 * shape.perSecond;
    kept[3] = Long.MIN_VALUE;
    var seen = new ArrayList<ZoneOffset>();
    var keptCall = new Oracle.Call("kept", ZONE, in).withKept(kept);
    keptCall.check(in, lane -> {
      seen.add(lane.kept());
      return lane.value();
    });
    // One second is an offset; one microsecond or one nanosecond is none.
    ZoneOffset one = shape == Shape.SECONDS ? ZoneOffset.ofTotalSeconds(1) : null;
    assertEquals(ZoneOffset.UTC, seen.get(0));
    assertEquals(one, seen.get(1));
    assertEquals(ZONE, seen.get(2));
    assertEquals(null, seen.get(3));

    Lanes wrong = in.copy();
    wrong.first()[2]++;
    assertFails(keptCall, wrong, Oracle.Lane::value, "lane 2", " kept " + kept[2]);

    var deltaCall = new Oracle.Call("plusNanos", ZONE, in).withDelta(in);
    Function<Oracle.Lane, Pair> plus = lane -> Oracle.plusNanos(lane.value(), lane.delta());
    deltaCall.check(correct(in, p -> Oracle.plusNanos(p, p)), plus);
    assertFails(deltaCall, in, plus, " delta " + in.first()[0]);

    boolean[] live = new boolean[in.length()];
    var maskedCall = new Oracle.Call("masked", ZONE, in).withLive(live);
    maskedCall.check(in, lane -> {
      throw new AssertionError("the oracle was asked for a lane that is not live");
    });
    assertFails(maskedCall, wrong, HarnessSelfTest::expected, "lane 2 (not live)");
    assertThrows(IllegalArgumentException.class,
        () -> new Oracle.Call("short", ZONE, in).check(Lanes.empty(shape, 1), Oracle.Lane::value));
  }

  // ---------------------------------------------------------------------------------------------
  // One value in three shapes

  @ParameterizedTest
  @EnumSource(Shape.class)
  void shapesHoldOneValue(Shape shape) {
    // Every long is a value of the two arms, and the second at java.time's ends is one of theirs.
    long until = shape == Shape.SECONDS ? Instant.MAX.getEpochSecond() : Long.MAX_VALUE;
    long[] random = Inputs.random(new SplittableRandom(2), -until, until, 1000);
    for (long[] firsts : List.of(random, Inputs.ends(shape))) {
      Lanes lanes = Lanes.cross(shape, firsts, Inputs.secondWords(shape));
      var values = new ArrayList<Pair>();
      for (int i = 0; i < lanes.length(); i++) {
        Pair p = lanes.pair(i);
        assertEquals(p, Pair.of(p.instant()));
        values.add(p);
      }
      Lanes back = Lanes.of(shape, values);
      assertArrayEquals(lanes.first(), back.first());
      assertArrayEquals(lanes.second(), back.second());
    }
    assertThrows(IllegalArgumentException.class, () -> new Pair(0, 1_000_000_000));
    assertThrows(IllegalArgumentException.class, () -> new Pair(0, -1));
    if (shape != Shape.SECONDS) {
      assertThrows(ArithmeticException.class, () -> shape.first(new Pair(Long.MAX_VALUE, 0)));
      assertThrows(ArithmeticException.class, () -> shape.first(new Pair(Long.MIN_VALUE, 0)));
    }
  }

  // ---------------------------------------------------------------------------------------------
  // The oracle

  @Test
  void oracleAgreesWithItself() {
    int compared = 0;
    for (ZoneId zone : Inputs.hardZones()) {
      Lanes ends = Lanes.cross(
          Shape.SECONDS, Inputs.ends(Shape.SECONDS), Inputs.secondWords(Shape.SECONDS));
      for (int i = 0; i < ends.length(); i++) {
        Pair instant = ends.pair(i);
        Pair local;
        try {
          local = Oracle.toLocal(zone, instant);
        } catch (DateTimeException e) {
          // Only past the ends of LocalDateTime, less the largest offset.
          long second = instant.seconds();
          assertTrue(second < LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC) + Inputs.MAX_OFFSET
              || second > LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC) - Inputs.MAX_OFFSET,
              () -> zone + " " + instant);
          continue;
        }
        if (zone.getRules().getValidOffsets(local.local()).size() == 1) {
          assertEquals(instant, Oracle.toInstant(zone, local, Resolve.EARLIER));
          assertEquals(instant, Oracle.toInstant(zone, local, Resolve.LATER));
          assertEquals(instant, Oracle.toInstant(zone, local, Resolve.GAP_END));
          assertEquals(instant, Oracle.toInstantKept(zone, local, ZoneOffset.MAX));
          compared++;
        }
      }
    }
    assertTrue(compared > 0);
  }

  @Test
  void oracleResolvesGapsAndOverlaps() {
    int gaps = 0;
    int overlaps = 0;
    for (ZoneId zone : Inputs.hardZones()) {
      for (ZoneOffsetTransition change : zone.getRules().getTransitions()) {
        long at = change.toEpochSecond();
        ZoneOffset before = change.getOffsetBefore();
        ZoneOffset after = change.getOffsetAfter();
        // A second inside the gap or the overlap, and a nanosecond of it.
        long inside = at + Math.min(before.getTotalSeconds(), after.getTotalSeconds())
            + Math.abs(change.getDuration().toSeconds()) / 2;
        Pair local = new Pair(inside, 7);
        Pair byBefore = new Pair(inside - before.getTotalSeconds(), 7);
        Pair byAfter = new Pair(inside - after.getTotalSeconds(), 7);
        assertEquals(byBefore, Oracle.toInstant(zone, local, Resolve.EARLIER));
        assertEquals(byBefore, Oracle.toInstantKept(zone, local, null));
        for (Resolve rule : List.of(Resolve.EARLIER, Resolve.LATER, Resolve.GAP_END)) {
          assertEquals(Oracle.toInstant(zone, local, rule),
              Fuzz.resolve(zone.getRules(), local, rule, null));
        }
        assertEquals(byBefore, Oracle.toInstantKept(zone, local, before));
        if (change.isGap()) {
          gaps++;
          assertEquals(byBefore, Oracle.toInstant(zone, local, Resolve.LATER));
          assertEquals(new Pair(at, 0), Oracle.toInstant(zone, local, Resolve.GAP_END));
          assertEquals(byBefore, Oracle.toInstantKept(zone, local, after));
        } else {
          overlaps++;
          assertEquals(byAfter, Oracle.toInstant(zone, local, Resolve.LATER));
          assertEquals(byBefore, Oracle.toInstant(zone, local, Resolve.GAP_END));
          assertEquals(byAfter, Oracle.toInstantKept(zone, local, after));
        }
      }
    }
    assertTrue(gaps > 0 && overlaps > 0);
    assertThrows(IllegalArgumentException.class,
        () -> Oracle.toInstant(ZONE, new Pair(0, 0), Resolve.KEPT));
  }

  // ---------------------------------------------------------------------------------------------
  // The inputs

  @Test
  void setsAreDistinctRules() {
    var rules = new HashSet<Object>();
    var ids = new ArrayList<String>();
    for (Inputs.RuleSet set : Inputs.sets()) {
      assertTrue(rules.add(set.rules()), set.id());
      assertEquals(set, Inputs.sets().get(set.index()));
      ids.addAll(set.ids());
    }
    Collections.sort(ids);
    assertEquals(ZoneId.getAvailableZoneIds().stream().sorted().toList(), ids);
    System.out.println("tzdb " + Inputs.tzdb() + " of JDK " + Runtime.version() + ": "
        + ids.size() + " zone ids, " + rules.size() + " sets of rules");
  }

  @Test
  void hardZonesSkipRule() {
    var oneOfFour = List.of("# a comment", "UTC", "No/Such # why", "", "+01:00", "Europe/Paris");
    assertEquals(3, Inputs.hardZones(oneOfFour).size());
    var twoOfFive = List.of("UTC", "No/Such", "No/Such2", "+01:00", "Europe/Paris");
    String message = assertThrows(
        AssertionFailedError.class, () -> Inputs.hardZones(twoOfFive)).getMessage();
    assertTrue(message.contains("more than a quarter skipped"), message);
    assertThrows(AssertionFailedError.class, () -> Inputs.hardZones(List.of("# nothing")));
  }

  @ParameterizedTest
  @EnumSource(VectorWidth.class)
  void masksCoverBothEnds(VectorWidth width) {
    VectorSpecies<Long> species = width.species();
    List<VectorMask<Long>> masks = Inputs.masks(species, 1);
    assertEquals(16, masks.size());
    assertTrue(masks.get(0).allTrue());
    assertEquals(0, masks.get(1).trueCount());
    assertTrue(masks.stream().map(VectorMask::toLong).distinct().count() > 2);
  }
}

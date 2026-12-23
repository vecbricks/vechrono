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

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.function.Function;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.opentest4j.AssertionFailedError;

/**
 * Tests of the harness itself: the check passes a correct form in every shape at every width, and
 * fails on one wrong word of one lane; and the three shapes hold one value.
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

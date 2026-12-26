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
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** {@link VChrono#plusNanos} and its other word, in both units, against {@code Instant}. */
class PlusNanosTest {

  private static final List<Shape> SHAPES = List.of(Shape.values());

  static Map<String, Executable> faultCatchers() {
    var species = LongVector.SPECIES_PREFERRED;
    var catchers = new LinkedHashMap<String, Executable>();
    for (String fault : List.of("plusNanos.noCarry", "plusNanos.carryAboveUnit")) {
      catchers.put(fault, () -> PlantedFaultTest.assertCaught(fault, () -> edgesBody(species)));
    }
    String masked = "plusNanos.maskedLaneTouched";
    catchers.put(masked, () -> PlantedFaultTest.assertCaught(masked, () -> maskedBody(species)));
    return catchers;
  }

  static LongVector first(Shape shape, LongVector x, LongVector n, LongVector d,
      LongVector dn, VectorMask<Long> live) {
    return switch (shape) {
      case SECONDS -> live == null ? VChrono.plusNanos(x, n, d, dn)
          : VChrono.plusNanos(x, n, d, dn, live);
      case MICROS -> live == null ? VChrono.plusNanosMicros(x, n, d, dn)
          : VChrono.plusNanosMicros(x, n, d, dn, live);
      case NANOS -> live == null ? VChrono.plusNanosOneLong(x, d)
          : VChrono.plusNanosOneLong(x, d, live);
    };
  }

  static LongVector second(
      Shape shape, LongVector n, LongVector dn, VectorMask<Long> live) {
    return switch (shape) {
      case SECONDS -> live == null ? VChrono.plusNanosNano(n, dn)
          : VChrono.plusNanosNano(n, dn, live);
      case MICROS -> live == null ? VChrono.plusNanosMicrosNano(n, dn)
          : VChrono.plusNanosMicrosNano(n, dn, live);
      case NANOS -> n; // there is no second word
    };
  }

  static Lanes run(
      VectorSpecies<Long> species, Lanes in, Lanes delta, VectorMask<Long> live) {
    Lanes got = in.copy();
    for (int i = 0; i < in.length(); i += species.length()) {
      var x = LongVector.fromArray(species, in.first(), i);
      var n = LongVector.fromArray(species, in.second(), i);
      var d = LongVector.fromArray(species, delta.first(), i);
      var dn = LongVector.fromArray(species, delta.second(), i);
      first(in.shape(), x, n, d, dn, live).intoArray(got.first(), i);
      second(in.shape(), n, dn, live).intoArray(got.second(), i);
    }
    return got;
  }

  private static void check(
      VectorSpecies<Long> species, Lanes in, Lanes delta, VectorMask<Long> live) {
    var call = new Oracle.Call("plusNanos", ZoneOffset.UTC, in).withDelta(delta);
    (live == null ? call : call.withLive(live.toArray())).check(run(species, in, delta, live),
        lane -> Oracle.plusNanos(lane.value(), lane.delta()));
  }

  /** Second words that add up to one below a unit, to a unit and to the most two can. */
  private static void edgesBody(VectorSpecies<Long> species) {
    for (Shape shape : List.of(Shape.SECONDS, Shape.MICROS)) {
      long unit = shape.nanosPerUnit;
      long[] seconds = {0, 1, unit / 2 - 1, unit / 2, unit - 2, unit - 1};
      Lanes values = Lanes.cross(shape, new long[] {0, -1, 1_767_225_599L}, seconds);
      Lanes deltas = Lanes.cross(shape, new long[] {0, -1, 1}, seconds);
      int n = values.length() * deltas.length();
      Lanes in = Lanes.empty(shape, n);
      Lanes delta = Lanes.empty(shape, n);
      for (int i = 0; i < n; i++) {
        int v = i / deltas.length();
        int d = i % deltas.length();
        in.first()[i] = values.first()[v];
        in.second()[i] = values.second()[v];
        delta.first()[i] = deltas.first()[d];
        delta.second()[i] = deltas.second()[d];
      }
      check(species, in.padTo(species.length()), delta.padTo(species.length()), null);
    }
  }

  @ParameterizedTest
  @DisplayName("the nanoseconds carry into the first word exactly where they reach a unit")
  @EnumSource(VectorWidth.class)
  void edges(VectorWidth width) {
    edgesBody(width.species());
  }

  /** Values over the range of the unit, that of {@code Instant} in seconds. */
  private static Lanes random(Shape shape, SplittableRandom random, long most, int n) {
    return new Lanes(shape, Inputs.random(random, -most, most, n),
        Inputs.random(random, 0, shape.nanosPerUnit, n));
  }

  @ParameterizedTest
  @DisplayName("sums of random values match Instant")
  @EnumSource(VectorWidth.class)
  void randomValues(VectorWidth width) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (Shape shape : SHAPES) {
      long most = shape == Shape.SECONDS ? Instant.MAX.getEpochSecond() : Long.MAX_VALUE;
      check(width.species(), random(shape, random, most / 2, 1 << 16),
          random(shape, random, most / 2, 1 << 16), null);
    }
  }

  /** One long: every sum of two of these that is a long, the ends of the long among them. */
  @ParameterizedTest
  @DisplayName("a sum in one long is right wherever it fits, at both ends of a long too")
  @EnumSource(VectorWidth.class)
  void oneLongToBothEnds(VectorWidth width) {
    long[] ends = {Long.MIN_VALUE, Long.MIN_VALUE + 1, -1, 0, 1, Long.MAX_VALUE - 1,
        Long.MAX_VALUE};
    for (long from : ends) {
      for (long to : ends) {
        long delta = to - from;
        if (((to ^ from) & (to ^ delta)) < 0) {
          continue; // no long takes one to the other
        }
        int n = width.species().length();
        Lanes in = fill(Shape.NANOS, n, from, 0);
        Lanes by = fill(Shape.NANOS, n, delta, 0);
        check(width.species(), in, by, null);
        assertEquals(to, run(width.species(), in, by, null).first()[0]);
      }
    }
  }

  private static void maskedBody(VectorSpecies<Long> species) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    int n = species.length();
    for (Shape shape : SHAPES) {
      for (VectorMask<Long> live : Inputs.masks(species, ZoneFixtures.SEED)) {
        Lanes in = random(shape, random, 1L << 40, n);
        // What a lane that is not live holds is any two longs, and both stay.
        for (int i = 0; i < n; i++) {
          if (!live.laneIsSet(i)) {
            in.first()[i] = Long.MAX_VALUE - i;
            in.second()[i] = Long.MIN_VALUE + i;
          }
        }
        check(species, in, random(shape, random, 1L << 40, n), live);
      }
    }
  }

  @ParameterizedTest
  @DisplayName("only the live lanes get the sum, and the others stay as they were")
  @EnumSource(VectorWidth.class)
  void masked(VectorWidth width) {
    maskedBody(width.species());
  }

  /** The delta's Javadoc: a count of nanoseconds is split by floor, whatever its sign. */
  @Test
  @DisplayName("a negative count of nanoseconds, split by floor, adds as Instant.plusNanos does")
  void aNegativeCountIsSplitByFloor() {
    var species = LongVector.SPECIES_PREFERRED;
    long[] counts = {-1, -999, -1000, -1001, -999_999_999, -1_000_000_000, -1_000_000_001};
    for (Shape shape : SHAPES) {
      for (long count : counts) {
        for (long nano : new long[] {0, shape.nanosPerUnit - 1}) {
          Lanes in = fill(shape, species.length(), 5, nano);
          Lanes delta = fill(shape, species.length(),
              Math.floorDiv(count, shape.nanosPerUnit), Math.floorMod(count, shape.nanosPerUnit));
          Lanes got = run(species, in, delta, null);
          assertEquals(in.pair(0).instant().plusNanos(count), got.pair(0).instant());
        }
      }
    }
  }

  private static Lanes fill(Shape shape, int n, long first, long second) {
    Lanes lanes = Lanes.empty(shape, n);
    Arrays.fill(lanes.first(), first);
    Arrays.fill(lanes.second(), second);
    return lanes;
  }

  @Test
  @DisplayName("each null argument of the sums is refused by its name")
  void refusals() {
    LongVector x = LongVector.zero(LongVector.SPECIES_PREFERRED);
    isNull("epochSecond", () -> VChrono.plusNanos(null, x, x, x));
    isNull("nano", () -> VChrono.plusNanos(x, null, x, x));
    isNull("deltaSeconds", () -> VChrono.plusNanos(x, x, null, x));
    isNull("deltaNano", () -> VChrono.plusNanos(x, x, x, null));
    isNull("live", () -> VChrono.plusNanos(x, x, x, x, null));
    isNull("nano", () -> VChrono.plusNanosNano(null, x));
    isNull("deltaNano", () -> VChrono.plusNanosNano(x, null));
    isNull("live", () -> VChrono.plusNanosNano(x, x, null));
    isNull("epochNano", () -> VChrono.plusNanosOneLong(null, x));
    isNull("deltaNanos", () -> VChrono.plusNanosOneLong(x, null));
    isNull("live", () -> VChrono.plusNanosOneLong(x, x, null));
    isNull("epochMicro", () -> VChrono.plusNanosMicros(null, x, x, x));
    isNull("nano", () -> VChrono.plusNanosMicros(x, null, x, x));
    isNull("deltaMicros", () -> VChrono.plusNanosMicros(x, x, null, x));
    isNull("deltaNano", () -> VChrono.plusNanosMicros(x, x, x, null));
    isNull("live", () -> VChrono.plusNanosMicros(x, x, x, x, null));
    isNull("nano", () -> VChrono.plusNanosMicrosNano(null, x));
    isNull("deltaNano", () -> VChrono.plusNanosMicrosNano(x, null));
    isNull("live", () -> VChrono.plusNanosMicrosNano(x, x, null));
  }

  private static void isNull(String name, Executable call) {
    assertEquals(name, assertThrows(NullPointerException.class, call).getMessage());
  }
}

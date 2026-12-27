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

import java.math.BigInteger;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.function.BiFunction;
import java.util.stream.LongStream;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The forms of {@link VChrono} between epoch milliseconds or microseconds and two words. */
@DisplayName("EpochUnitsTest: epoch milliseconds and microseconds, on one vector")
class EpochUnitsTest {

  private static final long SECOND = 1_000_000_000;

  /** A unit: the nanoseconds in one, and its count in a second. */
  private enum Unit {
    MILLIS(1_000_000), MICROS(1_000);

    final long nanos;
    final long perSecond;

    Unit(long nanos) {
      this.nanos = nanos;
      this.perSecond = SECOND / nanos;
    }

    Instant instant(long count) {
      return this == MILLIS ? Instant.ofEpochMilli(count)
          : Instant.EPOCH.plus(count, ChronoUnit.MICROS);
    }

    LongVector second(LongVector x) {
      return this == MILLIS ? VChrono.splitMillis(x) : VChrono.splitMicros(x);
    }

    LongVector nano(LongVector x, LongVector second) {
      return this == MILLIS ? VChrono.splitMillisNano(x, second)
          : VChrono.splitMicrosNano(x, second);
    }

    LongVector join(LongVector second, LongVector nano) {
      return this == MILLIS ? VChrono.joinMillis(second, nano)
          : VChrono.joinMicros(second, nano);
    }

    /** The count of an instant, rounded down, however far it is from a long. */
    BigInteger count(long second, long nano) {
      return BigInteger.valueOf(second).multiply(BigInteger.valueOf(perSecond))
          .add(BigInteger.valueOf(nano / nanos));
    }
  }

  static Map<String, Executable> faultCatchers() {
    var species = LongVector.SPECIES_PREFERRED;
    var catchers = new LinkedHashMap<String, Executable>();
    catchers.put("epochUnits.magicShort",
        () -> PlantedFaultTest.assertCaught("epochUnits.magicShort", () -> nanos(species)));
    catchers.put("epochUnits.quotientRounded", () -> PlantedFaultTest.assertCaught(
        "epochUnits.quotientRounded", () -> splitEdges(species)));
    catchers.put("epochUnits.maskedLaneTouched", () -> PlantedFaultTest.assertCaught(
        "epochUnits.maskedLaneTouched", () -> masks(species)));
    return catchers;
  }

  private static long[] padded(VectorSpecies<Long> species, long[] values) {
    return Arrays.copyOf(values, Math.ceilDiv(values.length, species.length()) * species.length());
  }

  private static void checkSplit(VectorSpecies<Long> species, Unit unit, long[] counts) {
    long[] in = padded(species, counts);
    long[] second = new long[in.length];
    long[] nano = new long[in.length];
    for (int i = 0; i < in.length; i += species.length()) {
      var x = LongVector.fromArray(species, in, i);
      var seconds = unit.second(x);
      seconds.intoArray(second, i);
      unit.nano(x, seconds).intoArray(nano, i);
    }
    Instant[] want = Arrays.stream(in).mapToObj(unit::instant).toArray(Instant[]::new);
    assertArrayEquals(Arrays.stream(want).mapToLong(Instant::getEpochSecond).toArray(), second,
        unit + " seconds");
    assertArrayEquals(Arrays.stream(want).mapToLong(Instant::getNano).toArray(), nano,
        unit + " nanoseconds");
  }

  /** Where the count is a long it is the lane, and elsewhere the lane is it modulo 2^64. */
  private static void checkJoin(
      VectorSpecies<Long> species, Unit unit, long[] seconds, long[] nanos) {
    long[] s = padded(species, seconds);
    long[] n = padded(species, nanos);
    long[] got = new long[s.length];
    for (int i = 0; i < s.length; i += species.length()) {
      unit.join(LongVector.fromArray(species, s, i), LongVector.fromArray(species, n, i))
          .intoArray(got, i);
    }
    long[] want = new long[s.length];
    Arrays.setAll(want, i -> unit.count(s[i], n[i]).longValue());
    assertArrayEquals(want, got, unit.toString());
  }

  /** Counts beside a whole billion of the unit, a whole second and the ends of a long. */
  private static void splitEdges(VectorSpecies<Long> species) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (Unit unit : Unit.values()) {
      long[] billions = LongStream.concat(
          LongStream.of(-9_223_372_036L, -2, -1, 0, 1, 2, 9_223_372_036L),
          random.longs(500, -9_223_372_036L, 9_223_372_036L)).toArray();
      long p = unit.perSecond;
      long[] rests = {0, 1, p - 1, p, p + 1, SECOND / 2, SECOND - p, SECOND - 1};
      long[] beside = Arrays.stream(billions).flatMap(b -> Arrays.stream(rests)
          .flatMap(r -> LongStream.of(b * SECOND + r, b * SECOND - r))).toArray();
      checkSplit(species, unit, beside);
      // Beside whole and half seconds, where the last step of the floor may round either way.
      checkSplit(species, unit, random.longs(2000, Long.MIN_VALUE / p, Long.MAX_VALUE / p)
          .flatMap(s -> LongStream.of(-1, 0, 1, p / 2 - 1, p / 2, p / 2 + 1, p - 1)
              .map(r -> s * p + r)).toArray());
      checkSplit(species, unit, LongStream.range(0, 1200).flatMap(i -> LongStream.of(
          Long.MIN_VALUE + i, Long.MAX_VALUE - i, i - 600, i * p - 1, i * p)).toArray());
    }
  }

  @ParameterizedTest
  @DisplayName("counts beside whole seconds and the ends of a long split as Instant splits them")
  @EnumSource(VectorWidth.class)
  void edges(VectorWidth width) {
    splitEdges(width.species());
  }

  @ParameterizedTest
  @DisplayName("counts beside powers of two split as Instant splits them")
  @EnumSource(VectorWidth.class)
  void powersOfTwo(VectorWidth width) {
    long[] counts = LongStream.range(0, 64).flatMap(bit -> LongStream.rangeClosed(-600, 600)
        .flatMap(b -> LongStream.of((1L << bit) + b, -(1L << bit) + b))).toArray();
    checkSplit(width.species(), Unit.MILLIS, counts);
    checkSplit(width.species(), Unit.MICROS, counts);
  }

  @ParameterizedTest
  @DisplayName("random milliseconds and microseconds split as Instant splits them")
  @EnumSource(VectorWidth.class)
  void randomCounts(VectorWidth width) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    long[] counts = random.longs(1 << 17).map(x -> x >> random.nextInt(64)).toArray();
    checkSplit(width.species(), Unit.MILLIS, counts);
    checkSplit(width.species(), Unit.MICROS, counts);
  }

  /** Nanoseconds beside each whole unit: the first 2,000, the last, and random ones. */
  private static void nanos(VectorSpecies<Long> species) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (Unit unit : Unit.values()) {
      long last = SECOND / unit.nanos - 1;
      long[] nanos = LongStream.concat(
              LongStream.concat(LongStream.range(0, 2000), LongStream.range(last - 2000, last + 1)),
              random.longs(20_000, 0, last + 1))
          .flatMap(k -> LongStream.of(k * unit.nanos - 1, k * unit.nanos, k * unit.nanos + 1,
              k * unit.nanos + unit.nanos - 1))
          .filter(n -> n >= 0 && n < SECOND).toArray();
      long[] seconds = new long[nanos.length];
      Arrays.setAll(seconds, i -> i % 2 == 0 ? -1 : 1);
      checkJoin(species, unit, seconds, nanos);
    }
  }

  @ParameterizedTest
  @DisplayName("a nanosecond beside a whole unit is rounded down")
  @EnumSource(VectorWidth.class)
  void nanosRoundDown(VectorWidth width) {
    nanos(width.species());
  }

  /** Both ends of a long, where the product alone may be no long though the count is one. */
  @ParameterizedTest
  @DisplayName("a count at an end of a long is joined right, and one past it wraps")
  @EnumSource(VectorWidth.class)
  void joinEnds(VectorWidth width) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (Unit unit : Unit.values()) {
      long least = Math.floorDiv(Long.MIN_VALUE, unit.perSecond);
      long greatest = Math.floorDiv(Long.MAX_VALUE, unit.perSecond);
      long[] seconds = random.longs(4096, -3, 4)
          .map(x -> x < 0 ? least + x + 2 : greatest + x - 1).toArray();
      long[] nanos = random.longs(4096, 0, SECOND).toArray();
      checkJoin(width.species(), unit, seconds, nanos);
      checkJoin(width.species(), unit,
          random.longs(4096, Instant.MIN.getEpochSecond(), Instant.MAX.getEpochSecond()).toArray(),
          nanos);
    }
  }

  /** The two forms that leave the count of a long give it back. */
  @ParameterizedTest
  @DisplayName("a count split and joined again is the same count")
  @EnumSource(VectorWidth.class)
  void splitAndJoin(VectorWidth width) {
    var species = width.species();
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (Unit unit : Unit.values()) {
      long[] counts = padded(species, LongStream.concat(
          LongStream.of(Long.MIN_VALUE, Long.MIN_VALUE + 1, -1, 0, Long.MAX_VALUE),
          random.longs(10_000)).toArray());
      long[] got = new long[counts.length];
      for (int i = 0; i < counts.length; i += species.length()) {
        var x = LongVector.fromArray(species, counts, i);
        var seconds = unit.second(x);
        unit.join(seconds, unit.nano(x, seconds)).intoArray(got, i);
      }
      assertArrayEquals(counts, got, unit.toString());
    }
  }

  /** Each masked form against its own form in the live lanes, and its first input elsewhere. */
  private static void masks(VectorSpecies<Long> species) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int round = 0; round < 200; round++) {
      long[] a = random.longs(species.length()).toArray();
      long[] b = random.longs(species.length(), 0, SECOND).toArray();
      var x = LongVector.fromArray(species, a, 0);
      var y = LongVector.fromArray(species, b, 0);
      var live = VectorMask.fromLong(species, round);
      masked(x, live, VChrono.splitMillis(x), VChrono.splitMillis(x, live));
      masked(x, live, VChrono.splitMillisNano(x, y), VChrono.splitMillisNano(x, y, live));
      masked(x, live, VChrono.splitMicros(x), VChrono.splitMicros(x, live));
      masked(x, live, VChrono.splitMicrosNano(x, y), VChrono.splitMicrosNano(x, y, live));
      masked(x, live, VChrono.joinMillis(x, y), VChrono.joinMillis(x, y, live));
      masked(x, live, VChrono.joinMicros(x, y), VChrono.joinMicros(x, y, live));
    }
  }

  private static void masked(
      LongVector input, VectorMask<Long> live, LongVector all, LongVector got) {
    long[] want = input.toArray();
    for (int lane = 0; lane < want.length; lane++) {
      want[lane] = live.laneIsSet(lane) ? all.lane(lane) : want[lane];
    }
    assertArrayEquals(want, got.toArray());
  }

  @ParameterizedTest
  @DisplayName("a lane that is not live keeps the first input of each masked form")
  @EnumSource(VectorWidth.class)
  void maskedLanes(VectorWidth width) {
    masks(width.species());
  }

  @Test
  @DisplayName("each null argument of the epoch forms is refused by its name")
  void refusals() {
    LongVector x = LongVector.zero(LongVector.SPECIES_PREFERRED);
    isNull("millis", () -> VChrono.splitMillis(null));
    isNull("millis", () -> VChrono.splitMillisNano(null, x));
    isNull("micros", () -> VChrono.splitMicros(null));
    isNull("micros", () -> VChrono.splitMicrosNano(null, x));
    for (BiFunction<LongVector, LongVector, LongVector> form : java.util.List
        .<BiFunction<LongVector, LongVector, LongVector>>of(
            VChrono::joinMillis, VChrono::joinMicros)) {
      isNull("epochSecond", () -> form.apply(null, x));
      isNull("nano", () -> form.apply(x, null));
    }
    isNull("second", () -> VChrono.splitMillisNano(x, null));
    isNull("second", () -> VChrono.splitMicrosNano(x, null));
    isNull("live", () -> VChrono.splitMillis(x, (VectorMask<Long>) null));
    isNull("live", () -> VChrono.joinMicros(x, x, null));
  }

  private static void isNull(String name, Executable call) {
    assertEquals(name, assertThrows(NullPointerException.class, call).getMessage());
  }
}

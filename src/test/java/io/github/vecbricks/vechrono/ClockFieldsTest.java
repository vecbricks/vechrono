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

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashMap;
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

/** {@link VChrono#getHour} and its like, in the three shapes, against {@code LocalDateTime}. */
class ClockFieldsTest {

  private static final long FIRST = LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC);
  private static final long LAST = LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC);

  static Map<String, Executable> faultCatchers() {
    var species = LongVector.SPECIES_PREFERRED;
    var catchers = new LinkedHashMap<String, Executable>();
    catchers.put("clock.dayBiasShort", () -> PlantedFaultTest.assertCaught(
        "clock.dayBiasShort", () -> dayBody(species)));
    catchers.put("clock.hourMagicShort", () -> PlantedFaultTest.assertCaught(
        "clock.hourMagicShort", () -> dayBody(species)));
    catchers.put("clock.turnLeastLost", () -> PlantedFaultTest.assertCaught(
        "clock.turnLeastLost", () -> dayBody(species)));
    catchers.put("clock.maskedLaneTouched", () -> PlantedFaultTest.assertCaught(
        "clock.maskedLaneTouched", () -> maskedBody(species)));
    return catchers;
  }

  /** The least and the greatest first word of a shape. */
  private static long first(Shape shape) {
    return shape == Shape.SECONDS ? FIRST : Long.MIN_VALUE;
  }

  private static long last(Shape shape) {
    return shape == Shape.SECONDS ? LAST : Long.MAX_VALUE;
  }

  /** Every field of the values, padded to whole vectors with the first of them. */
  private static void check(VectorSpecies<Long> species, Shape shape, long[] values) {
    int n = Math.ceilDiv(values.length, species.length()) * species.length();
    long[] in = Arrays.copyOf(values, n);
    Arrays.fill(in, values.length, n, values[0]);
    for (ClockField field : ClockField.values()) {
      long[] got = new long[n];
      for (int i = 0; i < n; i += species.length()) {
        field.run(shape, LongVector.fromArray(species, in, i), null).intoArray(got, i);
      }
      long[] want = Arrays.stream(in).map(x -> field.of(shape, x)).toArray();
      assertArrayEquals(want, got, () -> field + " of " + shape);
    }
  }

  /**
   * Every second of a day, in each shape its first and its last unit, on the day of 1970-01-01, on
   * the day before it, and on the first and the last day that the shape holds whole.
   */
  private static void dayBody(VectorSpecies<Long> species) {
    for (Shape shape : Shape.values()) {
      long day = 86_400 * shape.perSecond;
      long least = Math.ceilDiv(first(shape), day);
      long most = Math.floorDiv(last(shape), day) - 1;
      for (long d : new long[] {0, -1, least, most}) {
        check(species, shape, LongStream.range(0, 86_400).flatMap(s -> {
          long start = d * day + s * shape.perSecond;
          return LongStream.of(start, start + shape.perSecond - 1);
        }).toArray());
      }
    }
  }

  @ParameterizedTest
  @DisplayName("every second of a day has java.time's hour, minute and second in each shape")
  @EnumSource(VectorWidth.class)
  void everySecondOfADay(VectorWidth width) {
    dayBody(width.species());
  }

  /** Beside midnight of random days, where the estimate of the day is nearest to the next. */
  @ParameterizedTest
  @DisplayName("values beside random midnights have java.time's fields")
  @EnumSource(VectorWidth.class)
  void midnights(VectorWidth width) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (Shape shape : Shape.values()) {
      long day = 86_400 * shape.perSecond;
      long least = Math.ceilDiv(first(shape), day) + 1;
      long most = Math.floorDiv(last(shape), day) - 1;
      check(width.species(), shape, LongStream.concat(
              LongStream.of(least, -1, 0, 1, most),
              random.longs(2000, least, most))
          .flatMap(d -> LongStream.rangeClosed(-64, 64).map(b -> d * day + b)).toArray());
    }
  }

  /**
   * The forms of micros cut {@code x + 2^63} at bit 36, 38 or 41 to take whole turns away. What is
   * left is greatest just below a multiple of that power of two and least at it, so the values are
   * beside such multiples, and beside the seconds, minutes and hours on both sides of them.
   */
  @ParameterizedTest
  @DisplayName("micros beside the places where a form cuts a long have java.time's fields")
  @EnumSource(VectorWidth.class)
  void cuts(VectorWidth width) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int bit : new int[] {36, 38, 41}) {
      check(width.species(), Shape.MICROS, random.longs(1 << 13)
          .map(x -> x >> bit << bit)
          // An hour on either side of it is a long.
          .filter(x -> x > Long.MIN_VALUE && x < Long.MAX_VALUE - (1L << 41))
          .flatMap(x -> LongStream.concat(LongStream.of(x - 1, x),
              LongStream.of(1_000_000L, 60_000_000L, 3_600_000_000L).flatMap(unit -> {
                long before = Math.floorDiv(x, unit) * unit;
                return LongStream.of(before - 1, before, before + unit - 1, before + unit);
              }))).toArray());
    }
  }

  @ParameterizedTest
  @DisplayName("random seconds of micros and nanos have java.time's fields at both ends")
  @EnumSource(VectorWidth.class)
  void randomSeconds(VectorWidth width) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (Shape shape : new Shape[] {Shape.MICROS, Shape.NANOS}) {
      long most = Long.MAX_VALUE / shape.perSecond - 1;
      check(width.species(), shape, random.longs(1 << 16, -most, most)
          .map(s -> s * shape.perSecond - random.nextInt(2)).toArray());
    }
  }

  @ParameterizedTest
  @DisplayName("values at the ends of each shape's range have java.time's fields")
  @EnumSource(VectorWidth.class)
  void ends(VectorWidth width) {
    for (Shape shape : Shape.values()) {
      check(width.species(), shape, LongStream.range(0, 1000)
          .flatMap(i -> LongStream.of(first(shape) + i, last(shape) - i)).toArray());
    }
  }

  @ParameterizedTest
  @DisplayName("random values of every size have java.time's fields in each shape")
  @EnumSource(VectorWidth.class)
  void randomValues(VectorWidth width) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    check(width.species(), Shape.SECONDS, random.longs(1 << 16, FIRST, LAST + 1)
        .map(x -> x >> random.nextInt(56)).toArray());
    for (Shape shape : new Shape[] {Shape.MICROS, Shape.NANOS}) {
      check(width.species(), shape, random.longs(1 << 16)
          .map(x -> x >> random.nextInt(64)).toArray());
    }
  }

  @ParameterizedTest
  @DisplayName("the three shapes give the same fields for the same second")
  @EnumSource(VectorWidth.class)
  void shapesAgree(VectorWidth width) {
    VectorSpecies<Long> species = width.species();
    var random = new SplittableRandom(ZoneFixtures.SEED);
    // The seconds that a long of nanoseconds holds.
    long most = Long.MAX_VALUE / 1_000_000_000 - 1;
    for (int round = 0; round < 1000; round++) {
      long[] second = random.longs(species.length(), -most, most).toArray();
      long[] micro = Arrays.stream(second).map(s -> s * 1_000_000 + 999_999).toArray();
      long[] nano = Arrays.stream(second).map(s -> s * 1_000_000_000).toArray();
      for (ClockField field : ClockField.values()) {
        LongVector want =
            field.run(Shape.SECONDS, LongVector.fromArray(species, second, 0), null);
        assertArrayEquals(want.toArray(), field.run(
            Shape.MICROS, LongVector.fromArray(species, micro, 0), null).toArray());
        assertArrayEquals(want.toArray(), field.run(
            Shape.NANOS, LongVector.fromArray(species, nano, 0), null).toArray());
      }
    }
  }

  /** A live lane has its field and another keeps its input, which may be any long. */
  private static void maskedBody(VectorSpecies<Long> species) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int round = 0; round < 200; round++) {
      var live = VectorMask.fromLong(species, random.nextLong() & ~1L | (round & 1));
      for (Shape shape : Shape.values()) {
        long[] in = new long[species.length()];
        for (int i = 0; i < in.length; i++) {
          in[i] = live.laneIsSet(i)
              ? random.nextLong(first(shape), last(shape)) : random.nextLong();
        }
        for (ClockField field : ClockField.values()) {
          long[] want = in.clone();
          for (int i = 0; i < in.length; i++) {
            if (live.laneIsSet(i)) {
              want[i] = field.of(shape, in[i]);
            }
          }
          assertArrayEquals(want,
              field.run(shape, LongVector.fromArray(species, in, 0), live).toArray());
        }
      }
    }
  }

  @ParameterizedTest
  @DisplayName("a lane that is not live keeps its input in each shape")
  @EnumSource(VectorWidth.class)
  void maskedLanes(VectorWidth width) {
    maskedBody(width.species());
  }

  @Test
  @DisplayName("a null vector or mask is refused by its name")
  void refusals() {
    LongVector x = LongVector.zero(LongVector.SPECIES_PREFERRED);
    var live = VectorMask.fromLong(LongVector.SPECIES_PREFERRED, -1);
    for (ClockField field : ClockField.values()) {
      for (Shape shape : Shape.values()) {
        String name = switch (shape) {
          case SECONDS -> "localSecond";
          case MICROS -> "localMicro";
          case NANOS -> "localNano";
        };
        isNull(name, () -> field.run(shape, null, null));
        isNull(name, () -> field.run(shape, null, live));
      }
    }
    isNull("live", () -> VChrono.getHour(x, null));
  }

  @Test
  @DisplayName("the benchmark's rows of each field give the same values")
  void theBenchmarksRowsGiveTheSameValues() {
    var benchmark = new JavaTimeBenchmark();
    for (int size : new int[] {64, 1024, 4096}) {
      var clock = new JavaTimeBenchmark.Clock();
      clock.size = size;
      clock.setUp();
      same(benchmark.vechronoGetHour(clock), benchmark.javaTimeGetHour(clock).clone(),
          benchmark.javaTimeGetHourOfSeconds(clock).clone(), benchmark.scalarLongsGetHour(clock));
      same(benchmark.vechronoGetMinute(clock), benchmark.javaTimeGetMinute(clock).clone(),
          benchmark.javaTimeGetMinuteOfSeconds(clock).clone(), benchmark.scalarLongsGetMinute(clock));
      same(benchmark.vechronoGetSecond(clock), benchmark.javaTimeGetSecond(clock).clone(),
          benchmark.javaTimeGetSecondOfSeconds(clock).clone(), benchmark.scalarLongsGetSecond(clock));
    }
  }

  /** The scalar rows write into one array, so the caller copies all but the last. */
  private static void same(long[][] vechrono, long[]... scalar) {
    long[] values = Arrays.stream(vechrono).flatMapToLong(Arrays::stream).toArray();
    for (long[] row : scalar) {
      assertArrayEquals(row, values);
    }
  }

  private static void isNull(String name, Executable call) {
    assertEquals(name, assertThrows(NullPointerException.class, call).getMessage());
  }
}

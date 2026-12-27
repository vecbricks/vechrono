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

import java.time.Instant;
import java.time.temporal.ChronoUnit;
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

/** {@link VChrono#truncatedTo} and its arms against {@code Instant.truncatedTo}. */
class TruncatedToTest {

  static Map<String, Executable> faultCatchers() {
    var species = LongVector.SPECIES_PREFERRED;
    var catchers = new LinkedHashMap<String, Executable>();
    catchers.put("truncatedTo.halfShort", () -> PlantedFaultTest.assertCaught(
        "truncatedTo.halfShort", () -> dayBody(species)));
    catchers.put("truncatedTo.maskedLaneTouched", () -> PlantedFaultTest.assertCaught(
        "truncatedTo.maskedLaneTouched", () -> maskedBody(species)));
    return catchers;
  }

  private static long nanos(ChronoUnit unit) {
    return unit.getDuration().toNanos();
  }

  /** The least first word of a shape whose result for {@code unit} the shape holds. */
  private static long least(Shape shape, ChronoUnit unit) {
    if (shape == Shape.SECONDS) {
      return Instant.MIN.getEpochSecond();
    }
    long step = Math.max(1, nanos(unit) / shape.nanosPerUnit);
    return Math.ceilDiv(Long.MIN_VALUE, step) * step;
  }

  private static long greatest(Shape shape) {
    return shape == Shape.SECONDS ? Instant.MAX.getEpochSecond() : Long.MAX_VALUE;
  }

  /**
   * Both words of every value and unit. A value is the first word, and the second is taken from
   * {@code seconds} in turn; a value outside what its shape and unit hold is moved to the nearer
   * end.
   */
  private static void check(
      VectorSpecies<Long> species, Shape shape, long[] values, long[] seconds) {
    int lanes = species.length();
    int n = Math.ceilDiv(values.length, lanes) * lanes;
    for (ChronoUnit unit : Truncated.UNITS) {
      long[] first = new long[n];
      long[] second = new long[n];
      long[] wantFirst = new long[n];
      long[] wantSecond = new long[n];
      for (int i = 0; i < n; i++) {
        first[i] = Math.clamp(values[i % values.length], least(shape, unit), greatest(shape));
        second[i] = shape.hasSecondWord() ? seconds[i % seconds.length] : 0;
        Pair want =
            Pair.of(shape.pair(first[i], second[i]).instant().truncatedTo(unit));
        wantFirst[i] = shape.first(want);
        wantSecond[i] = shape.second(want);
      }
      long[] gotFirst = new long[n];
      long[] gotSecond = new long[n];
      for (int i = 0; i < n; i += lanes) {
        Truncated.first(shape, LongVector.fromArray(species, first, i), unit, null)
            .intoArray(gotFirst, i);
        Truncated.second(shape, LongVector.fromArray(species, second, i), unit, null)
            .intoArray(gotSecond, i);
      }
      assertArrayEquals(wantFirst, gotFirst, () -> "to " + unit + " of " + shape);
      assertArrayEquals(wantSecond, gotSecond, () -> "second word to " + unit + " of " + shape);
    }
  }

  /**
   * Every second of a day, in each shape its first and its last unit, on the day of 1970-01-01, on
   * the day before it, and on the first and the last day that the shape holds whole.
   */
  private static void dayBody(VectorSpecies<Long> species) {
    for (Shape shape : Shape.values()) {
      long day = 86_400 * shape.perSecond;
      long low = Math.ceilDiv(least(shape, ChronoUnit.DAYS), day);
      long high = Math.floorDiv(greatest(shape), day) - 1;
      for (long d : new long[] {0, -1, low, high}) {
        check(species, shape, LongStream.range(0, 86_400).flatMap(s -> {
          long start = d * day + s * shape.perSecond;
          return LongStream.of(start, start + shape.perSecond - 1);
        }).toArray(), Inputs.secondWords(shape));
      }
    }
  }

  @ParameterizedTest
  @DisplayName("every second of a day is truncated to every unit as java.time does")
  @EnumSource(VectorWidth.class)
  void everySecondOfADay(VectorWidth width) {
    dayBody(width.species());
  }

  /** Both sides of a multiple of each unit, where the estimate of the rest is nearest to turn. */
  @ParameterizedTest
  @DisplayName("values beside multiples of each unit are truncated as java.time does")
  @EnumSource(VectorWidth.class)
  void besideEachUnit(VectorWidth width) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (Shape shape : Shape.values()) {
      for (ChronoUnit unit : Truncated.UNITS) {
        long step = Math.max(1, nanos(unit) / shape.nanosPerUnit);
        long low = Math.ceilDiv(least(shape, unit), step) + 1;
        long high = Math.floorDiv(greatest(shape), step) - 1;
        long[] values = LongStream.concat(
                LongStream.of(low, -1, 0, 1, high), random.longs(200, low, high))
            .flatMap(q -> LongStream.rangeClosed(-8, 8).map(b -> q * step + b))
            .toArray();
        check(width.species(), shape, values, Inputs.secondWords(shape));
      }
    }
  }

  @ParameterizedTest
  @DisplayName("second words beside multiples of each unit below a second are truncated")
  @EnumSource(VectorWidth.class)
  void secondWordsBesideEachUnit(VectorWidth width) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (Shape shape : new Shape[] {Shape.SECONDS, Shape.MICROS}) {
      for (long step : new long[] {1, 1000, 1_000_000}) {
        long last = shape.nanosPerUnit - 1;
        long[] seconds = random.longs(500, 0, shape.nanosPerUnit / step + 1)
            .flatMap(q -> LongStream.rangeClosed(-2, 2).map(b -> q * step + b))
            .map(x -> Math.clamp(x, 0, last))
            .toArray();
        check(width.species(), shape, random.longs(64, -1L << 40, 1L << 40).toArray(), seconds);
      }
    }
  }

  @ParameterizedTest
  @DisplayName("values at the ends of each shape's range are truncated as java.time does")
  @EnumSource(VectorWidth.class)
  void ends(VectorWidth width) {
    for (Shape shape : Shape.values()) {
      long low = shape == Shape.SECONDS ? Instant.MIN.getEpochSecond() : Long.MIN_VALUE;
      check(width.species(), shape, LongStream.range(0, 1000)
          .flatMap(i -> LongStream.of(low + i, greatest(shape) - i)).toArray(),
          Inputs.secondWords(shape));
    }
  }

  @ParameterizedTest
  @DisplayName("random values of every size are truncated to every unit in each shape")
  @EnumSource(VectorWidth.class)
  void randomValues(VectorWidth width) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (Shape shape : Shape.values()) {
      long[] values = random.longs(1 << 14).map(x -> shape == Shape.SECONDS
          ? x % Instant.MAX.getEpochSecond() >> random.nextInt(56)
          : x >> random.nextInt(64)).toArray();
      check(width.species(), shape, values,
          random.longs(1009, 0, shape.nanosPerUnit).toArray());
    }
  }

  /** A live lane is truncated and another keeps its input, which may be any long. */
  private static void maskedBody(VectorSpecies<Long> species) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    int lanes = species.length();
    for (int round = 0; round < 200; round++) {
      var live = VectorMask.fromLong(species, random.nextLong() & ~1L | (round & 1));
      for (Shape shape : Shape.values()) {
        for (ChronoUnit unit : Truncated.UNITS) {
          long[] first = new long[lanes];
          long[] second = new long[lanes];
          for (int i = 0; i < lanes; i++) {
            first[i] = live.laneIsSet(i)
                ? random.nextLong(least(shape, unit), greatest(shape)) : random.nextLong();
            second[i] = live.laneIsSet(i)
                ? random.nextLong(shape.nanosPerUnit) : random.nextLong();
          }
          long[] wantFirst = first.clone();
          long[] wantSecond = second.clone();
          for (int i = 0; i < lanes; i++) {
            if (live.laneIsSet(i)) {
              Pair want = Pair.of(shape.pair(first[i], second[i]).instant().truncatedTo(unit));
              wantFirst[i] = shape.first(want);
              wantSecond[i] = shape.hasSecondWord() ? shape.second(want) : second[i];
            }
          }
          assertArrayEquals(wantFirst, Truncated.first(
              shape, LongVector.fromArray(species, first, 0), unit, live).toArray());
          assertArrayEquals(wantSecond, Truncated.second(
              shape, LongVector.fromArray(species, second, 0), unit, live).toArray());
        }
      }
    }
  }

  @ParameterizedTest
  @DisplayName("a lane that is not live keeps both words in each shape")
  @EnumSource(VectorWidth.class)
  void maskedLanes(VectorWidth width) {
    maskedBody(width.species());
  }

  @Test
  @DisplayName("a unit that java.time refuses is refused with its exception type by every form")
  void refusedUnits() {
    LongVector x = LongVector.zero(LongVector.SPECIES_PREFERRED);
    var live = VectorMask.fromLong(LongVector.SPECIES_PREFERRED, -1);
    for (ChronoUnit unit : ChronoUnit.values()) {
      Class<? extends Throwable> refusal = null;
      try {
        Instant.EPOCH.truncatedTo(unit);
      } catch (RuntimeException e) {
        refusal = e.getClass();
      }
      for (Shape shape : Shape.values()) {
        for (VectorMask<Long> mask : Arrays.asList(null, live)) {
          if (refusal == null) {
            Truncated.first(shape, x, unit, mask);
            Truncated.second(shape, x, unit, mask);
          } else {
            assertThrows(refusal, () -> Truncated.first(shape, x, unit, mask), unit.name());
            if (shape.hasSecondWord()) {
              assertThrows(refusal, () -> Truncated.second(shape, x, unit, mask), unit.name());
            }
          }
        }
      }
    }
  }

  @Test
  @DisplayName("a null vector, unit or mask is refused by its name")
  void nulls() {
    LongVector x = LongVector.zero(LongVector.SPECIES_PREFERRED);
    var live = VectorMask.fromLong(LongVector.SPECIES_PREFERRED, -1);
    for (Shape shape : Shape.values()) {
      String first = switch (shape) {
        case SECONDS -> "epochSecond";
        case MICROS -> "epochMicro";
        case NANOS -> "epochNano";
      };
      for (VectorMask<Long> mask : Arrays.asList(null, live)) {
        isNull(first, () -> Truncated.first(shape, null, ChronoUnit.HOURS, mask));
        isNull("unit", () -> Truncated.first(shape, x, null, mask));
        if (shape.hasSecondWord()) {
          isNull("nano", () -> Truncated.second(shape, null, ChronoUnit.HOURS, mask));
          isNull("unit", () -> Truncated.second(shape, x, null, mask));
        }
      }
    }
    isNull("live", () -> VChrono.truncatedTo(x, ChronoUnit.HOURS, null));
  }

  private static void isNull(String name, Executable call) {
    assertEquals(name, assertThrows(NullPointerException.class, call).getMessage());
  }
}

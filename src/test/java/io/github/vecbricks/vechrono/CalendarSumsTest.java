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

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** {@link VChrono#plusDays} and its like, in the three shapes, against {@code LocalDateTime}. */
class CalendarSumsTest {

  private static final long FIRST = LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC);
  private static final long LAST = LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC);

  static Map<String, Executable> faultCatchers() {
    var species = LongVector.SPECIES_PREFERRED;
    var catchers = new LinkedHashMap<String, Executable>();
    catchers.put("calendarSums.dayShort", () -> PlantedFaultTest.assertCaught(
        "calendarSums.dayShort", () -> smallBody(species)));
    for (String fault : List.of(
        "calendarSums.monthEndLate", "calendarSums.leapDayKept", "calendarSums.eraLate")) {
      catchers.put(fault,
          () -> PlantedFaultTest.assertCaught(fault, () -> monthEndsBody(species)));
    }
    return catchers;
  }

  /** The least and the greatest first word of a shape. */
  static long first(Shape shape) {
    return shape == Shape.SECONDS ? FIRST : Long.MIN_VALUE;
  }

  static long last(Shape shape) {
    return shape == Shape.SECONDS ? LAST : Long.MAX_VALUE;
  }

  /** A first word of any size that the shape has. */
  static long any(SplittableRandom random, Shape shape) {
    return shape == Shape.SECONDS
        ? random.nextLong(FIRST, LAST + 1) >> random.nextInt(56)
        : random.nextLong() >> random.nextInt(64);
  }

  /**
   * The sum of each value and its amount, and of each value and that amount in every lane. A row
   * that {@code java.time} or the shape has no answer for is left out.
   */
  private static void check(VectorSpecies<Long> species, CalendarSum sum, Shape shape,
      long[] values, long[] amounts) {
    int lanes = species.length();
    int[] rows = IntStream.range(0, values.length)
        .filter(i -> sum.of(shape, values[i], amounts[i]) != null).toArray();
    assertTrue(rows.length > 0, () -> sum + " of " + shape + " has no row");
    int n = Math.ceilDiv(rows.length, lanes) * lanes;
    long[] in = new long[n];
    long[] by = new long[n];
    long[] want = new long[n];
    long[] got = new long[n];
    for (int i = 0; i < n; i++) {
      int row = rows[i % rows.length];
      in[i] = values[row];
      by[i] = amounts[row];
      want[i] = sum.of(shape, in[i], by[i]);
    }
    for (int i = 0; i < n; i += lanes) {
      sum.run(shape, LongVector.fromArray(species, in, i), LongVector.fromArray(species, by, i))
          .intoArray(got, i);
    }
    for (int i = 0; i < n; i++) {
      long[] one =
          sum.run(shape, LongVector.broadcast(species, in[i]), by[i]).toArray();
      long[] wantOne = new long[lanes];
      Arrays.fill(wantOne, want[i]);
      int at = i;
      assertArrayEquals(wantOne, one,
          () -> sum + " of " + shape + ", " + in[at] + " and one amount " + by[at]);
    }
    assertArrayEquals(want, got, () -> sum + " of " + shape);
  }

  /** Each of the values with each of the amounts. */
  private static void checkAll(VectorSpecies<Long> species, CalendarSum sum, Shape shape,
      long[] values, long[] amounts) {
    check(species, sum, shape,
        Arrays.stream(values).flatMap(x -> LongStream.generate(() -> x).limit(amounts.length))
            .toArray(),
        LongStream.range(0, (long) values.length * amounts.length)
            .map(i -> amounts[(int) (i % amounts.length)]).toArray());
  }

  /** Both seconds at the end of some days, as first words that the shape holds. */
  private static long[] turns(Shape shape) {
    return LongStream.of(-62_135_596_800L, -62_167_219_200L, -5_000_054_400L, 0, 951_782_400L,
            951_868_800L, 1_709_164_800L, 1_709_251_200L, 4_107_542_400L, 253_402_300_800L)
        .filter(second -> Math.abs(second) < Long.MAX_VALUE / shape.perSecond)
        .flatMap(second -> LongStream.of(second * shape.perSecond, second * shape.perSecond - 1))
        .toArray();
  }

  private static void smallBody(VectorSpecies<Long> species) {
    for (CalendarSum sum : CalendarSum.OF_VECTORS) {
      for (Shape shape : Shape.values()) {
        checkAll(species, sum, shape, turns(shape), LongStream.rangeClosed(-50, 50).toArray());
      }
    }
  }

  @ParameterizedTest
  @DisplayName("sums of small amounts at the turns of days and years match LocalDateTime")
  @EnumSource(VectorWidth.class)
  void smallAmounts(VectorWidth width) {
    smallBody(width.species());
  }

  /**
   * The last four days and the first of each month of years with a leap day and without, moved by
   * months and years that change the length of the month, the century and the era.
   */
  private static void monthEndsBody(VectorSpecies<Long> species) {
    long[] days = IntStream.of(1899, 1900, 1999, 2000, 2023, 2024)
        .mapToObj(year -> IntStream.rangeClosed(1, 12).mapToObj(m -> YearMonth.of(year, m)))
        .flatMap(months -> months)
        .flatMapToLong(month -> LongStream.rangeClosed(-3, 1)
            .map(day -> month.atEndOfMonth().toEpochDay() + day)).toArray();
    long[] amounts = LongStream.concat(LongStream.rangeClosed(-25, 25),
        LongStream.of(-4800, -1200, -400, -100, -48, 48, 100, 400, 1200, 4800)).toArray();
    for (CalendarSum sum : CalendarSum.OF_VECTORS) {
      for (Shape shape : Shape.values()) {
        // One before the end of the day, so that the time of day is there to keep.
        checkAll(species, sum, shape,
            Arrays.stream(days).map(d -> (d + 1) * 86_400 * shape.perSecond - 1).toArray(),
            amounts);
      }
    }
  }

  @ParameterizedTest
  @DisplayName("a sum from the end of a month stops at the end of a shorter one as java.time's")
  @EnumSource(VectorWidth.class)
  void monthEnds(VectorWidth width) {
    monthEndsBody(width.species());
  }

  @ParameterizedTest
  @DisplayName("every day of an era moved by months and years of an era matches LocalDateTime")
  @EnumSource(VectorWidth.class)
  void everyDayOfAnEra(VectorWidth width) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    long from = LocalDate.of(1600, 3, 1).toEpochDay();
    long[] values = LongStream.range(0, 146_097).map(d -> (from + d) * 86_400).toArray();
    for (CalendarSum sum : List.of(CalendarSum.PLUS_MONTHS, CalendarSum.PLUS_YEARS)) {
      check(width.species(), sum, Shape.SECONDS, values,
          random.longs(values.length, -4800, 4800).toArray());
    }
  }

  /** From each start to the last amount that a shape has a result for, at both its ends. */
  @ParameterizedTest
  @DisplayName("the largest amounts that fit reach both ends of each shape as LocalDateTime does")
  @EnumSource(VectorWidth.class)
  void toBothEnds(VectorWidth width) {
    for (CalendarSum sum : CalendarSum.OF_VECTORS) {
      for (Shape shape : Shape.values()) {
        long[] starts = LongStream.concat(Arrays.stream(turns(shape)),
            LongStream.range(0, 3).flatMap(i -> LongStream.of(
                first(shape) + i * 86_399 * shape.perSecond,
                last(shape) - i * 86_399 * shape.perSecond))).toArray();
        long[] values = Arrays.stream(starts)
            .flatMap(x -> LongStream.generate(() -> x).limit(6)).toArray();
        long[] amounts = Arrays.stream(starts)
            .flatMap(x -> LongStream.of(first(shape), last(shape))
                .map(end -> sum.between(shape, x, end))
                .flatMap(amount -> LongStream.rangeClosed(amount - 1, amount + 1))).toArray();
        check(width.species(), sum, shape, values, amounts);
      }
    }
  }

  @ParameterizedTest
  @DisplayName("sums of random values and amounts of every size match LocalDateTime")
  @EnumSource(VectorWidth.class)
  void randomValues(VectorWidth width) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (CalendarSum sum : CalendarSum.OF_VECTORS) {
      for (Shape shape : Shape.values()) {
        long[] values = new long[1 << 13];
        Arrays.setAll(values, i -> any(random, shape));
        long[] amounts = Arrays.stream(values)
            .map(x -> sum.between(shape, x, any(random, shape))).toArray();
        check(width.species(), sum, shape, values, amounts);
      }
    }
  }

  @Test
  @DisplayName("each null argument of the calendar sums is refused by its name")
  void refusals() {
    LongVector x = LongVector.zero(LongVector.SPECIES_PREFERRED);
    for (CalendarSum sum : CalendarSum.OF_VECTORS) {
      for (Shape shape : Shape.values()) {
        String value = switch (shape) {
          case SECONDS -> "localSecond";
          case MICROS -> "localMicro";
          case NANOS -> "localNano";
        };
        isNull(value, () -> sum.run(shape, null, x));
        isNull(value, () -> sum.run(shape, null, 1));
        isNull(sum.amountName(), () -> sum.run(shape, x, (LongVector) null));
      }
    }
  }

  private static void isNull(String name, Executable call) {
    assertEquals(name, assertThrows(NullPointerException.class, call).getMessage());
  }
}

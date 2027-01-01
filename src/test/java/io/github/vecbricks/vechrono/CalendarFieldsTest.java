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

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** {@link VChrono#getYear} and its like, in the three shapes, against {@code LocalDateTime}. */
class CalendarFieldsTest {

  private static final long FIRST = LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC);
  private static final long LAST = LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC);

  private static final int ERA = 146_097;
  /** 0000-03-01, the first day of the era that the eras are counted from. */
  private static final long MARCH_ZERO = -719_468;
  /** The first and the last day that the narrow form of {@code VarkaChrono} is exact for. */
  private static final long NARROW_FIRST = MARCH_ZERO - 32L * ERA;
  private static final long NARROW_LAST = NARROW_FIRST + 20_161_385;

  static Map<String, Executable> faultCatchers() {
    var species = LongVector.SPECIES_PREFERRED;
    var catchers = new LinkedHashMap<String, Executable>();
    catchers.put("calendar.marchShiftShort", () -> PlantedFaultTest.assertCaught(
        "calendar.marchShiftShort", () -> eraBody(species)));
    catchers.put("calendar.januaryLate", () -> PlantedFaultTest.assertCaught(
        "calendar.januaryLate", () -> eraBody(species)));
    catchers.put("calendar.monthTurnLate", () -> PlantedFaultTest.assertCaught(
        "calendar.monthTurnLate", () -> eraBody(species)));
    catchers.put("calendar.weekdayShort", () -> PlantedFaultTest.assertCaught(
        "calendar.weekdayShort", () -> eraBody(species)));
    catchers.put("calendar.thursdayLate", () -> PlantedFaultTest.assertCaught(
        "calendar.thursdayLate", () -> eraBody(species)));
    catchers.put("calendar.leapOfMarchYear", () -> PlantedFaultTest.assertCaught(
        "calendar.leapOfMarchYear", () -> monthLengthBody(species)));
    catchers.put("calendar.maskedLaneTouched", () -> PlantedFaultTest.assertCaught(
        "calendar.maskedLaneTouched", () -> maskedBody(species)));
    return catchers;
  }

  /** The units of a day in a shape. */
  private static long unitsPerDay(Shape shape) {
    return 86_400 * shape.perSecond;
  }

  /** The least and the greatest first word of a shape. */
  private static long first(Shape shape) {
    return shape == Shape.SECONDS ? FIRST : Long.MIN_VALUE;
  }

  private static long last(Shape shape) {
    return shape == Shape.SECONDS ? LAST : Long.MAX_VALUE;
  }

  /** The first and the last unit of each of the days that the shape holds whole. */
  private static long[] unitsOf(Shape shape, LongStream days) {
    long day = unitsPerDay(shape);
    long least = Math.ceilDiv(first(shape), day);
    long most = Math.floorDiv(last(shape), day) - 1;
    return days.filter(d -> d >= least && d <= most)
        .flatMap(d -> LongStream.of(d * day, d * day + day - 1)).toArray();
  }

  /** Every field of the values, padded to whole vectors with the first of them. */
  private static void check(VectorSpecies<Long> species, Shape shape, long[] values) {
    int n = Math.ceilDiv(values.length, species.length()) * species.length();
    long[] in = Arrays.copyOf(values, n);
    Arrays.fill(in, values.length, n, values[0]);
    for (CalendarField field : CalendarField.values()) {
      long[] got = new long[n];
      for (int i = 0; i < n; i += species.length()) {
        field.run(shape, LongVector.fromArray(species, in, i), null).intoArray(got, i);
      }
      long[] want = Arrays.stream(in).map(x -> field.of(shape, x)).toArray();
      assertArrayEquals(want, got, () -> field + " of " + shape);
    }
  }

  /**
   * Every day of the eras that begin on 1600-03-01 and 2000-03-01, which between them have each
   * day of an era that one long of nanoseconds holds.
   */
  private static void eraBody(VectorSpecies<Long> species) {
    long from = MARCH_ZERO + 4L * ERA;
    for (Shape shape : Shape.values()) {
      check(species, shape, unitsOf(shape, LongStream.range(from, from + 2L * ERA)));
    }
  }

  @ParameterizedTest
  @DisplayName("every day of an era has java.time's day and calendar fields in each shape")
  @EnumSource(VectorWidth.class)
  void everyDayOfAnEra(VectorWidth width) {
    eraBody(width.species());
  }

  /**
   * The days on which something turns: the ends of an era, of its centuries and of its first
   * years, and the leap day and new year. Of the first and the last eras that each shape holds and
   * of random eras between them.
   */
  @ParameterizedTest
  @DisplayName("the turns of years, centuries and eras match java.time across each shape's range")
  @EnumSource(VectorWidth.class)
  void turns(VectorWidth width) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    long[] turns = {0, 305, 306, 364, 365, 366, 1_460, 1_461, 36_524, 36_525, 73_048, 73_049,
        109_572, 109_573, ERA - 1};
    for (Shape shape : Shape.values()) {
      long least = Math.floorDiv(Math.floorDiv(first(shape), unitsPerDay(shape)) - MARCH_ZERO, ERA);
      long most = Math.floorDiv(Math.floorDiv(last(shape), unitsPerDay(shape)) - MARCH_ZERO, ERA);
      LongStream eras = LongStream.concat(
          LongStream.of(least, least + 1, -1, 0, 1, most - 1, most),
          random.longs(500, least, most + 1));
      check(width.species(), shape, unitsOf(shape, eras.flatMap(e -> Arrays.stream(turns)
          .flatMap(t -> LongStream.rangeClosed(-2, 2).map(b -> MARCH_ZERO + e * ERA + t + b)))));
    }
  }

  @ParameterizedTest
  @DisplayName("both ends of each shape and of VarkaChrono's range have java.time's fields")
  @EnumSource(VectorWidth.class)
  void ends(VectorWidth width) {
    for (Shape shape : Shape.values()) {
      check(width.species(), shape, LongStream.range(0, 64)
          .flatMap(i -> LongStream.of(first(shape) + i, last(shape) - i)).toArray());
      check(width.species(), shape, unitsOf(shape,
          LongStream.of(NARROW_FIRST, NARROW_LAST, -1, 0).flatMap(
              d -> LongStream.rangeClosed(d - 64, d + 64))));
    }
  }

  @ParameterizedTest
  @DisplayName("leap days and new years around the centuries have java.time's fields")
  @EnumSource(VectorWidth.class)
  void leapDays(VectorWidth width) {
    int[] years = {-999_999_999, -400, -100, -4, -1, 0, 1, 4, 100, 400, 1600, 1700, 1900, 1970,
        2000, 2024, 2100, 2400, 10_000, 999_999_999};
    for (Shape shape : Shape.values()) {
      check(width.species(), shape, unitsOf(shape, Arrays.stream(years).mapToLong(y -> y)
          .flatMap(y -> {
            long march = LocalDate.of((int) y, 3, 1).toEpochDay();
            long newYear = LocalDate.of((int) y, 1, 1).toEpochDay();
            // The week of the new year turns up to three days from 1 January.
            return LongStream.concat(LongStream.of(march - 2, march - 1, march),
                LongStream.rangeClosed(
                    Math.max(newYear - 4, LocalDate.MIN.toEpochDay()), newYear + 4));
          })));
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

  /**
   * The step between the day of an era and its fields, held alone: the year does not show a wrong
   * carry of the century, since the day of the March year then makes up for it.
   */
  @ParameterizedTest
  @DisplayName("marchDate has java.time's March year and its day for every day of an era")
  @EnumSource(VectorWidth.class)
  void marchDates(VectorWidth width) {
    VectorSpecies<Integer> species =
        VectorSpecies.of(int.class, width.species().vectorShape());
    LocalDate start = LocalDate.of(0, 3, 1);
    int[] dayOfEra = new int[Math.ceilDiv(ERA, species.length()) * species.length()];
    Arrays.setAll(dayOfEra, i -> i % ERA);
    int[] dates = new int[dayOfEra.length];
    for (int i = 0; i < dayOfEra.length; i += species.length()) {
      CalendarFields.marchDate(IntVector.fromArray(species, dayOfEra, i)).intoArray(dates, i);
    }
    for (int i = 0; i < dayOfEra.length; i++) {
      LocalDate date = start.plusDays(dayOfEra[i]);
      // Two months back, January and February are in the year before.
      int year = date.minusMonths(2).getYear();
      long day = date.toEpochDay() - LocalDate.of(year, 3, 1).toEpochDay();
      assertEquals(year, dates[i] >>> 9, date.toString());
      assertEquals(day, dates[i] & 511, date.toString());
    }
  }

  /** Every day of the era of 2000, in the era itself and in the first and the last whole one. */
  private static void monthLengthBody(VectorSpecies<Long> species) {
    long first = Math.ceilDiv(LocalDate.MIN.toEpochDay() - MARCH_ZERO, ERA);
    long last = Math.floorDiv(LocalDate.MAX.toEpochDay() - MARCH_ZERO, ERA) - 1;
    for (long era : new long[] {5, first, last}) {
      long[] day = new long[Math.ceilDiv(ERA, species.length()) * species.length()];
      Arrays.setAll(day, i -> MARCH_ZERO + era * ERA + i % ERA);
      long[] got = new long[day.length];
      for (int i = 0; i < day.length; i += species.length()) {
        CalendarFields.lengthOfMonth(LongVector.fromArray(species, day, i)).intoArray(got, i);
      }
      for (int i = 0; i < day.length; i++) {
        LocalDate date = LocalDate.ofEpochDay(day[i]);
        assertEquals(date.lengthOfMonth(), got[i], date.toString());
      }
    }
  }

  @ParameterizedTest
  @DisplayName("lengthOfMonth matches java.time for every day of three eras")
  @EnumSource(VectorWidth.class)
  void monthLengths(VectorWidth width) {
    monthLengthBody(width.species());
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
      for (CalendarField field : CalendarField.values()) {
        long[] want =
            field.run(Shape.SECONDS, LongVector.fromArray(species, second, 0), null).toArray();
        assertArrayEquals(want, field.run(
            Shape.MICROS, LongVector.fromArray(species, micro, 0), null).toArray());
        assertArrayEquals(want, field.run(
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
        for (CalendarField field : CalendarField.values()) {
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
    for (CalendarField field : CalendarField.values()) {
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
    isNull("live", () -> VChrono.getYear(x, null));
  }

  /**
   * The getters of the type over arrays, on lengths around a vector's, with rows that are not
   * valid and hold any long.
   */
  @Test
  @DisplayName("the date getters give java.time's values for the valid rows of any length")
  void arrayGetters() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int length = 0; length <= 3 * Rows.LANES + 1; length++) {
      long[] second = new long[length];
      long[] valid = new long[Rows.words(length)];
      for (int i = 0; i < length; i++) {
        boolean on = random.nextBoolean();
        second[i] = on ? random.nextLong(FIRST, LAST + 1) >> random.nextInt(32)
            : random.nextLong();
        valid[i >>> 6] |= on ? 1L << i : 0;
      }
      var local = LocalDateTimeVector.wrap(second, new long[length], valid);
      long[][] got = {local.getYear(), local.getMonthValue(), local.getDayOfMonth(),
          local.getDayOfYear()};
      CalendarField[] fields = {CalendarField.YEAR, CalendarField.MONTH,
          CalendarField.DAY_OF_MONTH, CalendarField.DAY_OF_YEAR};
      for (int f = 0; f < fields.length; f++) {
        for (int i = 0; i < length; i++) {
          if (Rows.isValid(valid, i)) {
            assertEquals(fields[f].of(Shape.SECONDS, second[i]), got[f][i],
                fields[f] + ", row " + i + " of " + length);
          }
        }
      }
    }
  }

  @Test
  @DisplayName("the benchmark's rows of each date getter give the same values")
  void theBenchmarksRowsGiveTheSameValues() {
    var benchmark = new JavaTimeBenchmark();
    for (int size : new int[] {64, 1024, 4096}) {
      var clock = new JavaTimeBenchmark.Clock();
      clock.size = size;
      clock.setUp();
      same(benchmark.vechronoGetYear(clock), benchmark.javaTimeGetYear(clock).clone(),
          benchmark.javaTimeGetYearOfSeconds(clock).clone(), benchmark.scalarLongsGetYear(clock));
      same(benchmark.vechronoGetMonthValue(clock), benchmark.javaTimeGetMonthValue(clock).clone(),
          benchmark.javaTimeGetMonthValueOfSeconds(clock).clone(),
          benchmark.scalarLongsGetMonthValue(clock));
      same(benchmark.vechronoGetDayOfMonth(clock), benchmark.javaTimeGetDayOfMonth(clock).clone(),
          benchmark.javaTimeGetDayOfMonthOfSeconds(clock).clone(),
          benchmark.scalarLongsGetDayOfMonth(clock));
      same(benchmark.vechronoGetDayOfYear(clock), benchmark.javaTimeGetDayOfYear(clock).clone(),
          benchmark.javaTimeGetDayOfYearOfSeconds(clock).clone(),
          benchmark.scalarLongsGetDayOfYear(clock));
      same(benchmark.vechronoGetDayOfWeek(clock), benchmark.javaTimeGetDayOfWeek(clock).clone(),
          benchmark.javaTimeGetDayOfWeekOfSeconds(clock).clone(),
          benchmark.scalarLongsGetDayOfWeek(clock));
      same(benchmark.vechronoGetQuarterOfYear(clock),
          benchmark.javaTimeGetQuarterOfYear(clock).clone(),
          benchmark.javaTimeGetQuarterOfYearOfSeconds(clock).clone(),
          benchmark.scalarLongsGetQuarterOfYear(clock));
      same(benchmark.vechronoGetWeekOfWeekBasedYear(clock),
          benchmark.javaTimeGetWeekOfWeekBasedYear(clock).clone(),
          benchmark.javaTimeGetWeekOfWeekBasedYearOfSeconds(clock).clone(),
          benchmark.scalarLongsGetWeekOfWeekBasedYear(clock));
      same(benchmark.vechronoGetWeekBasedYear(clock),
          benchmark.javaTimeGetWeekBasedYear(clock).clone(),
          benchmark.javaTimeGetWeekBasedYearOfSeconds(clock).clone(),
          benchmark.scalarLongsGetWeekBasedYear(clock));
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

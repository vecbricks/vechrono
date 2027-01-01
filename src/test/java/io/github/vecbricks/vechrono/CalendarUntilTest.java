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
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** {@link VChrono#daysUntil} and its like, in the three shapes, against {@code LocalDateTime}. */
class CalendarUntilTest {

  static Map<String, Executable> faultCatchers() {
    var species = LongVector.SPECIES_PREFERRED;
    var catchers = new LinkedHashMap<String, Executable>();
    for (String fault : List.of("calendarUntil.aheadLost", "calendarUntil.monthsFloored",
        "calendarUntil.eraShort")) {
      catchers.put(fault, () -> PlantedFaultTest.assertCaught(fault, () -> turnsBody(species)));
    }
    return catchers;
  }

  /** The form of a shape for {@code DAYS} or {@code MONTHS}. */
  static LongVector run(ChronoUnit unit, Shape shape, LongVector x, LongVector end) {
    boolean days = unit == ChronoUnit.DAYS;
    return switch (shape) {
      case SECONDS -> days ? VChrono.daysUntil(x, end) : VChrono.monthsUntil(x, end);
      case MICROS -> days ? VChrono.daysUntilMicros(x, end) : VChrono.monthsUntilMicros(x, end);
      case NANOS -> days ? VChrono.daysUntilNanos(x, end) : VChrono.monthsUntilNanos(x, end);
    };
  }

  /** {@code java.time}'s answer for two first words. */
  static long want(ChronoUnit unit, Shape shape, long first, long end) {
    return shape.pair(first, 0).local().until(shape.pair(end, 0).local(), unit);
  }

  /** Each start with the end of its place, both ways round, in days and months. */
  private static void check(
      VectorSpecies<Long> species, Shape shape, long[] starts, long[] ends) {
    int n = Math.ceilDiv(starts.length, species.length()) * species.length();
    long[] in = IntStream.range(0, n).mapToLong(i -> starts[i % starts.length]).toArray();
    long[] end = IntStream.range(0, n).mapToLong(i -> ends[i % starts.length]).toArray();
    for (ChronoUnit unit : List.of(ChronoUnit.DAYS, ChronoUnit.MONTHS)) {
      long[] got = new long[n];
      long[] back = new long[n];
      for (int i = 0; i < n; i += species.length()) {
        var x = LongVector.fromArray(species, in, i);
        var y = LongVector.fromArray(species, end, i);
        run(unit, shape, x, y).intoArray(got, i);
        run(unit, shape, y, x).intoArray(back, i);
      }
      for (int i = 0; i < n; i++) {
        int at = i;
        assertEquals(want(unit, shape, in[i], end[i]), got[i],
            () -> unit + " of " + shape + " from " + in[at] + " to " + end[at]);
        assertEquals(want(unit, shape, end[i], in[i]), back[i],
            () -> unit + " of " + shape + " from " + end[at] + " to " + in[at]);
      }
    }
  }

  /** Turns of months, leap years, a century, an era and the year 1, at four times of the day. */
  private static List<LocalDateTime> turns() {
    var times = List.of(LocalTime.MIDNIGHT, LocalTime.of(6, 0), LocalTime.NOON,
        LocalTime.of(23, 59, 59));
    return Stream.of("2012-01-31", "2012-02-28", "2012-02-29", "2012-03-01", "2012-03-31",
            "2011-02-28", "2011-03-01", "2011-04-30", "2000-02-29", "2000-03-01", "1900-02-28",
            "1900-03-01", "1969-12-31", "1970-01-01", "0000-12-31", "0001-01-01", "-0001-02-28")
        .map(LocalDate::parse).flatMap(date -> times.stream().map(date::atTime)).toList();
  }

  private static void turnsBody(VectorSpecies<Long> species) {
    for (Shape shape : Shape.values()) {
      var firsts = new ArrayList<Long>();
      for (LocalDateTime local : turns()) {
        if (shape != Shape.NANOS || local.getYear() > 1700) {
          firsts.add(shape.first(Pair.of(local)));
        }
      }
      int n = firsts.size();
      check(species, shape,
          IntStream.range(0, n * n).mapToLong(i -> firsts.get(i / n)).toArray(),
          IntStream.range(0, n * n).mapToLong(i -> firsts.get(i % n)).toArray());
    }
  }

  @ParameterizedTest
  @DisplayName("days and months between the turns of months and years match LocalDateTime")
  @EnumSource(VectorWidth.class)
  void betweenTurns(VectorWidth width) {
    turnsBody(width.species());
  }

  /** The rule that the steps were proved against, which the Javadoc of java.time does not say. */
  @Test
  @DisplayName("java.time moves the end by a day and then counts months by the day alone")
  void theRuleOfJavaTime() {
    var start = LocalDateTime.of(2012, 1, 31, 12, 0);
    assertEquals(0, start.until(LocalDateTime.of(2012, 3, 1, 6, 0), ChronoUnit.MONTHS));
    assertEquals(1, start.until(LocalDateTime.of(2012, 3, 1, 12, 0), ChronoUnit.MONTHS));
  }

  @ParameterizedTest
  @DisplayName("from every day of an era, days and months to a day of an era near it match")
  @EnumSource(VectorWidth.class)
  void everyDayOfAnEra(VectorWidth width) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    long from = LocalDate.of(1600, 3, 1).toEpochDay();
    long[] starts = LongStream.range(0, 146_097)
        .map(day -> (from + day) * 86_400 + random.nextInt(86_400)).toArray();
    long[] ends = Arrays.stream(starts)
        .map(s -> s + (random.nextLong(-15_000_000_000L, 15_000_000_000L) >> random.nextInt(20)))
        .toArray();
    check(width.species(), Shape.SECONDS, starts, ends);
  }

  @ParameterizedTest
  @DisplayName("days and months between random values and the ends of each shape match")
  @EnumSource(VectorWidth.class)
  void randomValues(VectorWidth width) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (Shape shape : Shape.values()) {
      long first = CalendarSumsTest.first(shape);
      long last = CalendarSumsTest.last(shape);
      long[] starts = new long[1 << 13];
      long[] ends = new long[starts.length];
      Arrays.setAll(starts, i -> i < 8 ? first + i : CalendarSumsTest.any(random, shape));
      Arrays.setAll(ends, i -> i < 16 ? last - i : CalendarSumsTest.any(random, shape));
      check(width.species(), shape, starts, ends);
    }
  }

  /**
   * Values of both words: the seconds or micros themselves, and then days and months to the end
   * that they make of them, as {@link VChrono} tells a caller.
   */
  @ParameterizedTest
  @DisplayName("whole seconds and micros of both words match, and so do days and months from them")
  @EnumSource(VectorWidth.class)
  void bothWords(VectorWidth width) {
    var species = width.species();
    int lanes = species.length();
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (Shape shape : List.of(Shape.SECONDS, Shape.MICROS)) {
      // Half of the range, so that a long holds every difference.
      int n = 1 << 13;
      long[] s = new long[n];
      long[] e = new long[n];
      long[] sn = random.longs(n, 0, shape.nanosPerUnit).toArray();
      long[] en = random.longs(n, 0, shape.nanosPerUnit).toArray();
      for (int i = 0; i < n; i++) {
        s[i] = CalendarSumsTest.any(random, shape) / 2;
        e[i] = switch (i % 4) {
          case 0 -> CalendarSumsTest.any(random, shape) / 2;
          case 1 -> s[i] + random.nextInt(-2, 3);
          // A whole number of days away, or the same value, so that the nanoseconds decide.
          case 2 -> s[i] + random.nextInt(-800, 800) * 86_400L * shape.perSecond;
          default -> s[i];
        };
        en[i] = i % 8 < 4 ? sn[i] + random.nextInt(-1, 2) : en[i];
        en[i] = Math.floorMod(en[i], shape.nanosPerUnit);
      }
      for (int i = 0; i < n; i += lanes) {
        var x = LongVector.fromArray(species, s, i);
        var y = LongVector.fromArray(species, e, i);
        var xn = LongVector.fromArray(species, sn, i);
        var yn = LongVector.fromArray(species, en, i);
        LongVector whole = shape == Shape.SECONDS
            ? VChrono.secondsUntil(x, xn, y, yn) : VChrono.microsUntil(x, xn, y, yn);
        LongVector end = x.add(whole);
        same(shape == Shape.SECONDS ? ChronoUnit.SECONDS : ChronoUnit.MICROS,
            shape, s, sn, e, en, i, whole);
        same(ChronoUnit.DAYS, shape, s, sn, e, en, i, run(ChronoUnit.DAYS, shape, x, end));
        same(ChronoUnit.MONTHS, shape, s, sn, e, en, i, run(ChronoUnit.MONTHS, shape, x, end));
      }
    }
  }

  /** From 1970-01-01T00:00 and 1 ns, with an end whose nanoseconds are fewer, as many or more. */
  @ParameterizedTest
  @DisplayName("whole micros match up to the largest differences that a long holds, each way")
  @EnumSource(VectorWidth.class)
  void endsOfALongOfMicros(VectorWidth width) {
    LongVector x = LongVector.zero(width.species());
    long[] s = x.toArray();
    long[] sn = x.add(1).toArray();
    for (long by : new long[] {Long.MIN_VALUE, Long.MIN_VALUE + 1, -3L << 61, 3L << 61,
        Long.MAX_VALUE}) {
      for (long nano = 0; nano < 3; nano++) {
        LongVector y = x.add(by);
        LongVector yn = x.add(nano);
        LongVector whole = VChrono.microsUntil(x, x.add(1), y, yn);
        long[] e = y.toArray();
        long[] en = yn.toArray();
        same(ChronoUnit.MICROS, Shape.MICROS, s, sn, e, en, 0, whole);
        for (ChronoUnit unit : List.of(ChronoUnit.DAYS, ChronoUnit.MONTHS)) {
          same(unit, Shape.MICROS, s, sn, e, en, 0, run(unit, Shape.MICROS, x, x.add(whole)));
        }
      }
    }
  }

  private static void same(ChronoUnit unit, Shape shape, long[] s, long[] sn, long[] e, long[] en,
      int from, LongVector got) {
    long[] want = IntStream.range(from, from + got.length())
        .mapToLong(i -> shape.pair(s[i], sn[i]).local()
            .until(shape.pair(e[i], en[i]).local(), unit))
        .toArray();
    assertArrayEquals(want, got.toArray(), () -> unit + " of " + shape + " from row " + from);
  }

  @Test
  @DisplayName("each null argument of the forms of until is refused by its name")
  void refusals() {
    LongVector x = LongVector.zero(LongVector.SPECIES_PREFERRED);
    for (ChronoUnit unit : List.of(ChronoUnit.DAYS, ChronoUnit.MONTHS)) {
      isNull("localSecond", () -> run(unit, Shape.SECONDS, null, x));
      isNull("endSecond", () -> run(unit, Shape.SECONDS, x, null));
      isNull("localMicro", () -> run(unit, Shape.MICROS, null, x));
      isNull("endMicro", () -> run(unit, Shape.MICROS, x, null));
      isNull("localNano", () -> run(unit, Shape.NANOS, null, x));
      isNull("endNano", () -> run(unit, Shape.NANOS, x, null));
    }
    isNull("localSecond", () -> VChrono.secondsUntil(null, x, x, x));
    isNull("nano", () -> VChrono.secondsUntil(x, null, x, x));
    isNull("endSecond", () -> VChrono.secondsUntil(x, x, null, x));
    isNull("endNano", () -> VChrono.secondsUntil(x, x, x, null));
    isNull("localMicro", () -> VChrono.microsUntil(null, x, x, x));
    isNull("nano", () -> VChrono.microsUntil(x, null, x, x));
    isNull("endMicro", () -> VChrono.microsUntil(x, x, null, x));
    isNull("endNano", () -> VChrono.microsUntil(x, x, x, null));
  }

  private static void isNull(String name, Executable call) {
    assertEquals(name, assertThrows(NullPointerException.class, call).getMessage());
  }
}

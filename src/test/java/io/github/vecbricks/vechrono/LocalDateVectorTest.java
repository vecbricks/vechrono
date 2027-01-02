/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static io.github.vecbricks.vechrono.InstantVectorTest.LENGTHS;
import static io.github.vecbricks.vechrono.InstantVectorTest.bitmaps;
import static io.github.vecbricks.vechrono.InstantVectorTest.on;
import static io.github.vecbricks.vechrono.InstantVectorTest.refused;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoField;
import java.time.temporal.IsoFields;
import java.time.temporal.JulianFields;
import java.time.temporal.TemporalField;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** {@link LocalDateVector} against {@code LocalDate}, row by row, and the way from local times. */
class LocalDateVectorTest {

  private static final long MIN = LocalDate.MIN.toEpochDay();
  private static final long MAX = LocalDate.MAX.toEpochDay();
  private static final long FIRST = LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC);
  private static final long LAST = LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC);

  static Map<String, Executable> faultCatchers() {
    var catchers = new LinkedHashMap<String, Executable>();
    Map.<String, Executable>of(
        "date.endsUnchecked", () -> new LocalDateVectorTest().firstRowThatThrows(),
        "date.nanoKept", () -> new LocalDateVectorTest().everyLength(),
        "date.intWrapped", () -> new LocalDateIntTest().firstDayThatNoIntHolds(),
        "dateOf.februaryKept", () -> new LocalDateOfTest().everyLength(),
        "dateOf.leapEvery4", () -> new LocalDateOfTest().firstRowThatThrows(),
        "dateOf.unchecked", () -> new LocalDateOfTest().firstRowThatThrows())
        .forEach((fault, check) ->
            catchers.put(fault, () -> PlantedFaultTest.assertCaught(fault, check)));
    return catchers;
  }

  /** Dates over arrays that were used before, whose rows were all valid or none. */
  private static LocalDateVector used(int length) {
    long[] days = new long[length];
    Arrays.fill(days, 9);
    return length % 2 == 0 ? LocalDateVector.wrap(days)
        : LocalDateVector.wrap(days, new long[Rows.words(length)]);
  }

  /** Local times likewise, with a nanosecond that is not 0. */
  private static LocalDateTimeVector usedTimes(int length) {
    long[] nines = new long[length];
    Arrays.fill(nines, 9);
    return length % 2 == 0 ? LocalDateTimeVector.wrap(nines, nines.clone())
        : LocalDateTimeVector.wrap(nines, nines.clone(), new long[Rows.words(length)]);
  }

  /** The bitmap of a result is that of the input, with 0 past the last row. */
  private static void bitmap(long[] valid, long[] got, int length) {
    for (int i = 0; i < length; i++) {
      assertEquals(on(valid, i), on(got, i), "row " + i);
    }
    if (got != null && length % 64 != 0) {
      assertEquals(0, got[length / 64] >>> length % 64, "bits past the last row");
    }
  }

  private static void holds(long[] day, long[] valid, LocalDateVector got) {
    assertEquals(day.length, got.length());
    bitmap(valid, got.validArray(), day.length);
    for (int i = 0; i < day.length; i++) {
      if (on(valid, i)) {
        assertEquals(LocalDate.ofEpochDay(day[i]).toEpochDay(), got.epochDayArray()[i]);
      }
    }
  }

  /** The midnight of each valid row, in a new result and in one used before. */
  private static void midnights(LocalDateVector in) {
    int length = in.length();
    LocalDateTimeVector to = usedTimes(length);
    assertSame(to, in.atStartOfDay(to));
    for (LocalDateTimeVector start : List.of(in.atStartOfDay(), to)) {
      assertEquals(length, start.length());
      bitmap(in.validArray(), start.validArray(), length);
      for (int i = 0; i < length; i++) {
        if (on(in.validArray(), i)) {
          LocalDateTime want = LocalDate.ofEpochDay(in.epochDayArray()[i]).atStartOfDay();
          assertEquals(want.toEpochSecond(ZoneOffset.UTC), start.secondArray()[i], "row " + i);
          assertEquals(0, start.nanoArray()[i], "the nanosecond of row " + i);
        }
      }
    }
  }

  /** The getters of each valid row. */
  private static void fields(LocalDateVector in) {
    long[][] got = {in.getYear(), in.getMonthValue(), in.getDayOfMonth(), in.getDayOfYear(),
        in.lengthOfMonth()};
    for (int i = 0; i < in.length(); i++) {
      if (on(in.validArray(), i)) {
        LocalDate date = LocalDate.ofEpochDay(in.epochDayArray()[i]);
        long[] want = {date.getYear(), date.getMonthValue(), date.getDayOfMonth(),
            date.getDayOfYear(), date.lengthOfMonth()};
        for (int f = 0; f < want.length; f++) {
          assertEquals(want[f], got[f][i], "field " + f + " of " + date);
        }
      }
    }
  }

  /** Rows that are not valid hold any longs. */
  @Test
  @DisplayName("the conversions and getters match java.time across lengths and bitmaps")
  void everyLength() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int length : LENGTHS) {
      for (long[] valid : bitmaps(random, length)) {
        long[] day = new long[length];
        Arrays.setAll(day, i -> on(valid, i)
            ? random.nextLong(MIN, MAX + 1) >> random.nextInt(39) : random.nextLong());
        LocalDateVector to = used(length);
        assertSame(to, LocalDateVector.ofEpochDay(day, valid, to));
        holds(day, valid, to);
        holds(day, valid, LocalDateVector.ofEpochDay(day, valid));
        if (valid == null) {
          LocalDateVector other = used(length);
          assertSame(other, LocalDateVector.ofEpochDay(day, other));
          holds(day, null, other);
          holds(day, null, LocalDateVector.ofEpochDay(day));
        }
        midnights(LocalDateVector.wrap(day, valid));
        fields(LocalDateVector.wrap(day, valid));
      }
    }
  }

  @Test
  @DisplayName("every day of an era, and the days beside both ends, have java.time's fields")
  void everyDayOfAnEra() {
    fields(LocalDateVector.wrap(LongStream.range(0, 146_097).toArray()));
    fields(LocalDateVector.wrap(LongStream.range(0, 2 * 366)
        .flatMap(i -> LongStream.of(MIN + i, MAX - i)).toArray()));
  }

  /** The first valid row is row 1, and a field that {@code LocalDate} refuses names it. */
  @Test
  @DisplayName("get gives java.time's value or exception class for each field and valid row")
  void everyField() {
    var fields = new ArrayList<TemporalField>(Arrays.asList(ChronoField.values()));
    fields.addAll(List.of(IsoFields.DAY_OF_QUARTER, IsoFields.QUARTER_OF_YEAR,
        IsoFields.WEEK_OF_WEEK_BASED_YEAR, IsoFields.WEEK_BASED_YEAR, JulianFields.JULIAN_DAY));
    var random = new SplittableRandom(ZoneFixtures.SEED);
    long[] valid = {0x6DB6_DB6D_B6DB_6DB6L, -1, 7};
    long[] day = new long[131];
    Arrays.setAll(day, i -> !on(valid, i) ? random.nextLong() : i == 1 ? MIN : i == 2 ? MAX
        : random.nextLong(MIN, MAX + 1) >> random.nextInt(39));
    var in = LocalDateVector.wrap(day, valid);
    for (TemporalField field : fields) {
      long[] result = new long[day.length];
      try {
        LocalDate.MIN.get(field);
      } catch (DateTimeException e) {
        var thrown = assertThrows(DateTimeException.class, () -> in.get(field, result));
        assertEquals(e.getClass(), thrown.getClass(), field.toString());
        assertEquals("row 1, epoch day " + MIN + ": " + e.getMessage(), thrown.getMessage());
        continue;
      }
      assertSame(result, in.get(field, result), field.toString());
      long[] made = in.get(field);
      for (int i = 0; i < day.length; i++) {
        if (on(valid, i)) {
          LocalDate date = LocalDate.ofEpochDay(day[i]);
          assertEquals(date.get(field), result[i], field + " of " + date);
          assertEquals(result[i], made[i], field + " of " + date);
        }
      }
    }
  }

  @Test
  @DisplayName("get asks nothing of dates with no valid row, and refuses a null field and lengths")
  void getWithNoValidRow() {
    var none = LocalDateVector.wrap(new long[] {Long.MIN_VALUE, Long.MAX_VALUE}, new long[1]);
    long[] result = {7, 7};
    assertSame(result, none.get(ChronoField.HOUR_OF_DAY, result));
    assertArrayEquals(new long[] {7, 7}, result);
    assertEquals("field", assertThrows(
        NullPointerException.class, () -> none.get(null)).getMessage());
    for (TemporalField field : List.of(ChronoField.DAY_OF_WEEK, IsoFields.QUARTER_OF_YEAR,
        IsoFields.WEEK_OF_WEEK_BASED_YEAR, IsoFields.WEEK_BASED_YEAR, ChronoField.ERA)) {
      for (int length : new int[] {1, 65}) {
        refused("result has " + length, IllegalArgumentException.class,
            () -> none.get(field, new long[length]));
      }
    }
  }

  /** A day beside both ends and at the ends of a long, in the first, a middle and the last row. */
  @Test
  @DisplayName("the first valid row that LocalDate refuses throws, and nothing is written")
  void firstRowThatThrows() {
    int length = 11;
    for (long bad : new long[] {MIN - 1, MAX + 1, Long.MIN_VALUE, Long.MAX_VALUE}) {
      for (int at : new int[] {0, 5, 10}) {
        long[] day = new long[length];
        day[at] = bad;
        day[length - 1] = bad;
        String why = assertThrows(
            DateTimeException.class, () -> LocalDate.ofEpochDay(bad)).getMessage();
        String message = "row " + at + ", epoch day " + bad + ": " + why;
        LocalDateVector to = used(length);
        for (Executable call : List.<Executable>of(() -> LocalDateVector.ofEpochDay(day),
            () -> LocalDateVector.ofEpochDay(day, new long[] {-1}, to),
            () -> LocalDateVector.wrap(day), () -> LocalDateVector.wrap(day, new long[] {-1}))) {
          assertEquals(message, assertThrows(DateTimeException.class, call).getMessage());
        }
        assertArrayEquals(used(length).epochDayArray(), to.epochDayArray());
        assertArrayEquals(used(length).validArray(), to.validArray());
        long[] others = {~(1L << at | 1L << length - 1)};
        holds(day, others, LocalDateVector.ofEpochDay(day, others));
      }
    }
    holds(new long[] {MIN, MAX}, null, LocalDateVector.ofEpochDay(new long[] {MIN, MAX}));
  }

  /** The first and the last second of days of every size, and rows that hold any longs. */
  @Test
  @DisplayName("toLocalDate matches java.time across lengths, bitmaps and LocalDateTime's range")
  void toLocalDate() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int length : LENGTHS) {
      for (long[] valid : bitmaps(random, length)) {
        long[] second = new long[length];
        long[] nano = new long[length];
        for (int i = 0; i < length; i++) {
          long day = random.nextLong(MIN, MAX + 1) >> random.nextInt(39);
          second[i] = !on(valid, i) ? random.nextLong() : i == 0 ? FIRST : i == 1 ? LAST
              : day * 86_400 + new long[] {0, 86_399, random.nextInt(86_400)}[i % 3];
          nano[i] = on(valid, i) ? random.nextInt(1_000_000_000) : random.nextLong();
        }
        var in = LocalDateTimeVector.wrap(second, nano, valid);
        LocalDateVector to = used(length);
        assertSame(to, in.toLocalDate(to));
        for (LocalDateVector got : List.of(in.toLocalDate(), to)) {
          assertEquals(length, got.length());
          bitmap(valid, got.validArray(), length);
          for (int i = 0; i < length; i++) {
            if (on(valid, i)) {
              LocalDate want = LocalDateTime.ofEpochSecond(
                  second[i], (int) nano[i], ZoneOffset.UTC).toLocalDate();
              assertEquals(want.toEpochDay(), got.epochDayArray()[i], "row " + i);
            }
          }
        }
      }
    }
  }

  @Test
  @DisplayName("wrap shares the arrays, and ofEpochDay and toEpochDay copy theirs")
  void wrapSharesAndTheOthersCopy() {
    long[] day = {MIN, MAX};
    long[] valid = {3};
    var in = LocalDateVector.wrap(day, valid);
    assertSame(day, in.epochDayArray());
    assertSame(valid, in.validArray());
    assertSame(day, LocalDateVector.wrap(day).epochDayArray());
    assertArrayEquals(day, in.toEpochDay(new long[2]));
    in.toEpochDay()[0] = 9;
    assertArrayEquals(new long[] {MIN, MAX}, day);
    var made = LocalDateVector.ofEpochDay(day, valid);
    assertNotSame(day, made.epochDayArray());
    made.validArray()[0] = 0;
    assertArrayEquals(new long[] {3}, valid);
    assertNull(LocalDateVector.ofEpochDay(day).validArray());
    assertNotSame(valid, in.atStartOfDay().validArray());
    assertArrayEquals(valid, in.atStartOfDay().validArray());
  }

  @Test
  @DisplayName("the getters fill and return the caller's array")
  void gettersReturnTheCallersArray() {
    for (int length : new int[] {0, 1, 65}) {
      long[] result = new long[length];
      var in = LocalDateVector.wrap(new long[length]);
      assertSame(result, in.getYear(result));
      assertSame(result, in.getMonthValue(result));
      assertSame(result, in.getDayOfMonth(result));
      assertSame(result, in.getDayOfYear(result));
      assertSame(result, in.lengthOfMonth(result));
    }
  }

  @Test
  @DisplayName("arrays, results and bitmaps of another length are refused")
  void lengthsMustAgree() {
    Class<IllegalArgumentException> e = IllegalArgumentException.class;
    long[] one = new long[1];
    long[] many = new long[65];
    var two = LocalDateVector.wrap(new long[2]);
    // A result of another length is refused before the days are looked at.
    refused("result has 1", e, () -> LocalDateVector.ofEpochDay(new long[] {0, MIN - 1}, used(1)));
    refused("result has 1", e, () -> two.toEpochDay(one));
    refused("result has 65", e, () -> two.toEpochDay(many));
    for (long[] other : List.of(one, many)) {
      String start = "result has " + other.length;
      refused(start, e, () -> two.getYear(other));
      refused(start, e, () -> two.getMonthValue(other));
      refused(start, e, () -> two.getDayOfMonth(other));
      refused(start, e, () -> two.getDayOfYear(other));
      refused(start, e, () -> two.lengthOfMonth(other));
    }
    refused("result has 1", e, () -> two.atStartOfDay(usedTimes(1)));
    refused("result has 1", e, () -> usedTimes(2).toLocalDate(used(1)));
    refused("a bitmap of 1", e, () -> LocalDateVector.wrap(many, one));
    refused("a bitmap of 1", e, () -> LocalDateVector.ofEpochDay(many, one));
  }

  @Test
  @DisplayName("the rows of LocalDateBenchmark give the same values")
  void theBenchmarksRowsGiveTheSameValues() {
    var benchmark = new LocalDateBenchmark();
    for (int size : new int[] {64, 4096}) {
      var s = new LocalDateBenchmark.Dates();
      s.size = size;
      s.setUp();
      same(s.out, benchmark.vechronoGetYear(s), benchmark.javaTimeGetYear(s).clone(),
          benchmark.javaTimeGetYearOfDays(s).clone(), benchmark.scalarLongsGetYear(s).clone());
      same(s.out, benchmark.vechronoGetDayOfMonth(s), benchmark.javaTimeGetDayOfMonth(s).clone(),
          benchmark.javaTimeGetDayOfMonthOfDays(s).clone(),
          benchmark.scalarLongsGetDayOfMonth(s).clone());
      same(s.out, benchmark.vechronoLengthOfMonth(s), benchmark.javaTimeLengthOfMonth(s).clone(),
          benchmark.javaTimeLengthOfMonthOfDays(s).clone(),
          benchmark.scalarLongsLengthOfMonth(s).clone());
      long[] day = Arrays.stream(benchmark.vechronoToLocalDate(s))
          .flatMapToLong(d -> Arrays.stream(d.epochDayArray())).toArray();
      assertArrayEquals(s.day, day);
      assertArrayEquals(day, Arrays.stream(benchmark.javaTimeToLocalDateOfSeconds(s))
          .mapToLong(LocalDate::toEpochDay).toArray());
      assertArrayEquals(day, benchmark.scalarLongsToLocalDate(s));
      long[] start = Arrays.stream(benchmark.vechronoAtStartOfDay(s))
          .flatMapToLong(d -> Arrays.stream(d.secondArray())).toArray();
      assertArrayEquals(start, Arrays.stream(benchmark.javaTimeAtStartOfDay(s))
          .mapToLong(at -> at.toEpochSecond(ZoneOffset.UTC)).toArray());
      assertArrayEquals(start, benchmark.scalarLongsAtStartOfDay(s));
      sameDates(s.outDate, benchmark.vechronoPlusDays(s), benchmark.javaTimePlusDays(s),
          benchmark.scalarLongsPlusDays(s));
      sameDates(s.outDate, benchmark.vechronoPlusMonths(s), benchmark.javaTimePlusMonths(s),
          benchmark.scalarLongsPlusMonths(s));
      sameDates(s.outDate, benchmark.vechronoPlusYears(s), benchmark.javaTimePlusYears(s),
          benchmark.scalarLongsPlusYears(s));
      same(s.out, benchmark.vechronoUntilDays(s), benchmark.javaTimeUntilDays(s).clone(),
          benchmark.scalarLongsUntilDays(s).clone());
      same(s.out, benchmark.vechronoUntilMonths(s), benchmark.javaTimeUntilMonths(s).clone(),
          benchmark.scalarLongsUntilMonths(s).clone());
      same(s.out, benchmark.vechronoUntilYears(s), benchmark.javaTimeUntilYears(s).clone(),
          benchmark.scalarLongsUntilYears(s).clone());
    }
  }

  private static void sameDates(
      LocalDateVector[] out, LocalDateVector[] vechrono, LocalDate[] javaTime, long[] scalar) {
    assertSame(out, vechrono);
    long[] days = Arrays.stream(vechrono)
        .flatMapToLong(d -> Arrays.stream(d.epochDayArray())).toArray();
    assertArrayEquals(Arrays.stream(javaTime).mapToLong(LocalDate::toEpochDay).toArray(), days);
    assertArrayEquals(scalar, days);
  }

  private static void same(long[][] out, long[][] vechrono, long[]... scalar) {
    assertSame(out, vechrono);
    long[] values = Arrays.stream(vechrono).flatMapToLong(Arrays::stream).toArray();
    for (long[] row : scalar) {
      assertArrayEquals(row, values);
    }
  }
}

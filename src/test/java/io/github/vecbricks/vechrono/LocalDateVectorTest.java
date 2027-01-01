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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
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
        "date.nanoKept", () -> new LocalDateVectorTest().everyLength())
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

  /** Rows that are not valid hold any longs. */
  @Test
  @DisplayName("ofEpochDay and atStartOfDay match java.time across lengths and bitmaps")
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
    }
  }
}

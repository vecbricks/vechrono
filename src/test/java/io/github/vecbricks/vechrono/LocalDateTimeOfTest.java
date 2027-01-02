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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** {@link LocalDateTimeVector#of} against {@code LocalDateTime.of}. */
class LocalDateTimeOfTest {

  private static final long MIN = LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC);
  private static final long MAX = LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC);

  private static final String[] NAMES =
      {"year", "month", "day of month", "hour", "minute", "second", "nano"};

  /** The last second of a leap day, and a bad row, whose date and whose time are both bad. */
  private static final long[] GOOD = {2000, 2, 29, 23, 59, 59, 999_999_999};
  private static final long[] BAD = {2007, 2, 29, 24, 0, 0, 0};

  /** The number of a field, and a value with which {@link #GOOD} is no local time. */
  private static final long[][] NO_FIELD = {
      {0, 2007}, {0, 1_000_000_000}, {0, -1_000_000_000}, {0, 1L << 32 | 2000}, {1, 0}, {1, 13},
      {1, 1L << 32 | 2}, {2, 0}, {2, 30}, {2, 1L << 32 | 1},
      {3, -1}, {3, 24}, {3, Long.MIN_VALUE}, {3, Long.MAX_VALUE}, {3, 1L << 32},
      {4, -1}, {4, 60}, {4, Long.MIN_VALUE}, {4, Long.MAX_VALUE}, {4, 1L << 32},
      {5, -1}, {5, 60}, {5, Long.MIN_VALUE}, {5, Long.MAX_VALUE}, {5, 1L << 32},
      {6, -1}, {6, 1_000_000_000}, {6, Long.MIN_VALUE}, {6, Long.MAX_VALUE}, {6, 1L << 32}};

  /**
   * {@code LocalDateTime.of} of seven fields, whose ints are longs that the fields refuse where no
   * int holds them.
   */
  static LocalDateTime local(long... f) {
    return LocalDateTime.of(LocalDateOfTest.date(f[0], f[1], f[2]),
        LocalTime.of(ChronoField.HOUR_OF_DAY.checkValidIntValue(f[3]),
            ChronoField.MINUTE_OF_HOUR.checkValidIntValue(f[4]),
            ChronoField.SECOND_OF_MINUTE.checkValidIntValue(f[5]),
            ChronoField.NANO_OF_SECOND.checkValidIntValue(f[6])));
  }

  /** The fields of a local time, in the order of {@code of}. */
  static long[] fields(LocalDateTime t) {
    return new long[] {t.getYear(), t.getMonthValue(), t.getDayOfMonth(), t.getHour(),
        t.getMinute(), t.getSecond(), t.getNano()};
  }

  /** {@code of} over seven arrays, with a bitmap and a result, or null for a form without it. */
  static LocalDateTimeVector of(long[][] in, long[] valid, LocalDateTimeVector to) {
    if (valid == null) {
      return to == null
          ? LocalDateTimeVector.of(in[0], in[1], in[2], in[3], in[4], in[5], in[6])
          : LocalDateTimeVector.of(in[0], in[1], in[2], in[3], in[4], in[5], in[6], to);
    }
    return to == null
        ? LocalDateTimeVector.of(in[0], in[1], in[2], in[3], in[4], in[5], in[6], valid)
        : LocalDateTimeVector.of(in[0], in[1], in[2], in[3], in[4], in[5], in[6], valid, to);
  }

  /** Seven arrays, one a field. */
  private static long[][] columns(List<long[]> rows) {
    long[][] in = new long[7][rows.size()];
    for (int i = 0; i < rows.size(); i++) {
      for (int f = 0; f < 7; f++) {
        in[f][i] = rows.get(i)[f];
      }
    }
    return in;
  }

  private static LocalDateTimeVector used(int length) {
    long[] nines = new long[length];
    Arrays.fill(nines, 9);
    return LocalDateTimeVector.wrap(nines, nines.clone(), new long[Rows.words(length)]);
  }

  /** Rows that are not valid hold any longs. */
  @Test
  @DisplayName("of matches java.time across lengths, bitmaps and LocalDateTime's range")
  void everyLength() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int length : LENGTHS) {
      for (long[] valid : bitmaps(random, length)) {
        var want = new LocalDateTime[length];
        var rows = new ArrayList<long[]>();
        for (int i = 0; i < length; i++) {
          want[i] = i == 0 ? LocalDateTime.MIN : i == 1 ? LocalDateTime.MAX
              : LocalDateTime.ofEpochSecond(random.nextLong(MIN, MAX + 1) >> random.nextInt(56),
                  random.nextInt(1_000_000_000), ZoneOffset.UTC);
          rows.add(on(valid, i) ? fields(want[i]) : random.longs(7).toArray());
        }
        long[][] in = columns(rows);
        LocalDateTimeVector to = used(length);
        assertSame(to, of(in, valid, to));
        LocalDateTimeVector made = of(in, valid, null);
        if (valid == null) {
          assertNull(made.validArray());
        }
        for (LocalDateTimeVector got : List.of(to, made)) {
          assertEquals(length, got.length());
          for (int i = 0; i < length; i++) {
            assertEquals(on(valid, i), on(got.validArray(), i), "row " + i);
            if (on(valid, i)) {
              assertEquals(
                  want[i].toEpochSecond(ZoneOffset.UTC), got.secondArray()[i], "row " + i);
              assertEquals(want[i].getNano(), got.nanoArray()[i], "row " + i);
            }
          }
        }
      }
    }
  }

  /**
   * The bad row is once the only one, so that in a whole vector the check on lanes has to find it,
   * and once the last row is bad too, in its date. A call that throws writes nothing.
   */
  @Test
  @DisplayName("of throws java.time's exception for the first valid row that is no local time")
  void firstRowThatThrows() {
    var bads = new ArrayList<long[]>(List.of(BAD));
    for (long[] change : NO_FIELD) {
      long[] bad = GOOD.clone();
      bad[(int) change[0]] = change[1];
      bads.add(bad);
    }
    for (long[] bad : bads) {
      String why = assertThrows(DateTimeException.class, () -> local(bad)).getMessage();
      if (Arrays.stream(bad).allMatch(x -> x == (int) x)) {
        int[] f = Arrays.stream(bad).mapToInt(x -> (int) x).toArray();
        assertEquals(assertThrows(DateTimeException.class,
            () -> LocalDateTime.of(f[0], f[1], f[2], f[3], f[4], f[5], f[6])).getMessage(), why);
      }
      int length = 2 * Rows.LANES + 1;
      for (int k = 0; k < 2 * length; k++) {
        int at = k / 2;
        var rows = new ArrayList<long[]>();
        for (int i = 0; i < length; i++) {
          rows.add(i == at ? bad : i == length - 1 && k % 2 == 1 ? BAD : GOOD);
        }
        long[][] in = columns(rows);
        var message = new StringBuilder("row " + at);
        for (int f = 0; f < 7; f++) {
          message.append(", ").append(NAMES[f]).append(' ').append(bad[f]);
        }
        message.append(": ").append(why);
        LocalDateTimeVector to = used(length);
        for (Executable call : List.<Executable>of(() -> of(in, null, null),
            () -> of(in, null, to), () -> of(in, new long[] {-1}, null),
            () -> of(in, new long[] {-1}, to))) {
          assertEquals(message.toString(),
              assertThrows(DateTimeException.class, call).getMessage());
        }
        assertArrayEquals(used(length).secondArray(), to.secondArray());
        assertArrayEquals(used(length).nanoArray(), to.nanoArray());
        assertArrayEquals(used(length).validArray(), to.validArray());
        long[] others = {~(1L << at | 1L << length - 1)};
        LocalDateTimeVector got = of(in, others, null);
        for (int i = 0; i < length; i++) {
          if (on(others, i)) {
            assertEquals(local(GOOD).toEpochSecond(ZoneOffset.UTC), got.secondArray()[i]);
            assertEquals(GOOD[6], got.nanoArray()[i]);
          }
        }
      }
    }
  }

  @Test
  @DisplayName("of refuses arrays and results of another length, and a bitmap that is too short")
  void lengthsMustAgree() {
    String[] names = {"month", "dayOfMonth", "hour", "minute", "second", "nanoOfSecond"};
    Class<IllegalArgumentException> e = IllegalArgumentException.class;
    // The lengths are looked at before the rows, which are no dates.
    for (int f = 1; f < 7; f++) {
      long[][] in = new long[7][65];
      in[f] = new long[1];
      refused(names[f - 1] + " has 1 rows, not 65", e, () -> of(in, null, null));
    }
    long[][] many = new long[7][65];
    refused("result has 1", e, () -> of(many, null, used(1)));
    refused("a bitmap of 1", e, () -> of(many, new long[1], null));
  }

  @Test
  @DisplayName("the rows of LocalDateTimeOfBenchmark give the same values")
  void theBenchmarksRowsGiveTheSameValues() {
    var benchmark = new LocalDateTimeOfBenchmark();
    for (int size : new int[] {64, 4096}) {
      var s = new LocalDateTimeOfBenchmark.Fields();
      s.size = size;
      s.setUp();
      LocalDateTime[] want = s.local;
      assertArrayEquals(want, benchmark.javaTimeOf(s));
      benchmark.scalarLongsOf(s);
      LocalDateTimeVector[] got = benchmark.vechronoOf(s);
      for (int i = 0; i < want.length; i++) {
        long second = want[i].toEpochSecond(ZoneOffset.UTC);
        assertEquals(second, s.toSecond[i]);
        assertEquals(want[i].getNano(), s.toNano[i]);
        assertEquals(second, got[i / size].secondArray()[i % size]);
        assertEquals(want[i].getNano(), got[i / size].nanoArray()[i % size]);
      }
    }
  }
}

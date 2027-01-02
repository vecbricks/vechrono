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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** {@link LocalDateTimeVector#until} against {@code LocalDateTime.until}, row by row. */
class LocalDateTimeVectorUntilTest {

  private static final long DAY = 86_400;

  static Map<String, Executable> faultCatchers() {
    var catchers = new LinkedHashMap<String, Executable>();
    catchers.put("calendarUntil.quotientFloored", () -> PlantedFaultTest.assertCaught(
        "calendarUntil.quotientFloored", () -> new LocalDateTimeVectorUntilTest().betweenTurns()));
    catchers.put("local.countUnchecked", () -> PlantedFaultTest.assertCaught(
        "local.countUnchecked", () -> new LocalDateTimeVectorUntilTest().endsOfALong()));
    return catchers;
  }

  private static LocalDateTimeVector of(List<LocalDateTime> rows) {
    return LocalDateTimeVector.wrap(
        rows.stream().mapToLong(local -> Pair.of(local).seconds()).toArray(),
        rows.stream().mapToLong(local -> Pair.of(local).nanos()).toArray());
  }

  private static LocalDateTime local(LocalDateTimeVector in, int row) {
    return new Pair(in.secondArray()[row], in.nanoArray()[row]).local();
  }

  /**
   * Holds a call to the scalar rows: the exception of the first valid one that throws, with
   * nothing written, or every row.
   *
   * @param to the array to write into, which may be one of an input, or null
   */
  private static void check(
      ChronoUnit unit, LocalDateTimeVector in, LocalDateTimeVector end, long[] to) {
    int length = in.length();
    String what = unit + ", " + length + " rows";
    Long[] want = new Long[length];
    String[] rows = new String[length];
    for (int i = 0; i < length; i++) {
      if (on(in.validArray(), i) && on(end.validArray(), i)) {
        rows[i] = what + ", row " + i + ", " + local(in, i) + " to " + local(end, i);
        try {
          want[i] = local(in, i).until(local(end, i), unit);
        } catch (DateTimeException | ArithmeticException e) {
          long[] before = to == null ? null : to.clone();
          var thrown = assertThrows(RuntimeException.class,
              () -> in.until(end, unit, to == null ? new long[length] : to), rows[i]);
          assertSame(e.getClass(), thrown.getClass(), rows[i]);
          String start = "row " + i + (unit == ChronoUnit.FOREVER ? ", Forever: " + e.getMessage()
              : ", " + in.secondArray()[i] + " s and " + in.nanoArray()[i] + " ns, until "
                  + end.secondArray()[i] + " s and " + end.nanoArray()[i] + " ns, " + unit + ": ");
          assertTrue(thrown.getMessage().startsWith(start), thrown.getMessage());
          assertArrayEquals(before, to, what);
          return;
        }
      }
    }
    long[] got = to == null ? in.until(end, unit) : in.until(end, unit, to);
    if (to != null) {
      assertSame(to, got, what);
    }
    for (int i = 0; i < length; i++) {
      if (want[i] != null) {
        assertEquals(want[i], got[i], rows[i]);
      }
    }
  }

  @Test
  @DisplayName("until matches LocalDateTime for every unit, length and bitmap, in place too")
  void everyLength() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int length : LENGTHS) {
      for (long[] a : bitmaps(random, length)) {
        for (long[] b : bitmaps(random, length)) {
          for (ChronoUnit unit : ChronoUnit.values()) {
            // So near that the nanoseconds of every difference fit a long, or in all the range.
            long most = CalendarUntil.perSecond(unit) > 1 ? 1L << 32 : 1L << 54;
            long[] s = random.longs(length, -most, most).toArray();
            long[] e = random.longs(length, -most, most).toArray();
            long[] n = random.longs(length, 0, 1_000_000_000).toArray();
            long[] m = random.longs(length, 0, 1_000_000_000).toArray();
            for (int i = 0; i < length; i++) {
              // The same second, a day or some days away, or any; the same nanosecond at times.
              e[i] = switch (i % 4) {
                case 0 -> s[i];
                case 1 -> s[i] + random.nextInt(-40, 40) * DAY;
                default -> e[i];
              };
              m[i] = i % 3 == 0 ? n[i] : m[i];
              // Any two longs in a row that is not valid.
              s[i] = on(a, i) ? s[i] : random.nextLong();
              e[i] = on(b, i) ? e[i] : random.nextLong();
            }
            // Each time over copies, since the result may be any of the words.
            for (int word = -2; word < 4; word++) {
              var in = LocalDateTimeVector.wrap(s.clone(), n.clone(), a);
              var end = LocalDateTimeVector.wrap(e.clone(), m.clone(), b);
              check(unit, in, end, switch (word) {
                case -2 -> null;
                case -1 -> new long[length];
                case 0 -> in.secondArray();
                case 1 -> in.nanoArray();
                case 2 -> end.secondArray();
                default -> end.nanoArray();
              });
            }
          }
        }
      }
    }
  }

  /** Ends of months, years, decades, centuries and eras, at nanoseconds of both sides. */
  @Test
  @DisplayName("until between the turns of months, centuries and eras matches for every unit")
  void betweenTurns() {
    var turns = new ArrayList<>(CalendarUntilTest.turns());
    for (int year : new int[] {-12_000, -10, 0, 1, 2, 1012, 2002, 2022, 2112, 12_012}) {
      turns.add(LocalDateTime.of(year, 1, 31, 12, 0));
      turns.add(LocalDateTime.of(year, 3, 1, 11, 59, 59, 999_999_999));
      turns.add(LocalDateTime.of(year, 3, 1, 12, 0, 0, 1));
    }
    turns.add(LocalDateTime.MIN);
    turns.add(LocalDateTime.MAX);
    int n = turns.size();
    var starts = of(IntStream.range(0, n * n).mapToObj(i -> turns.get(i / n)).toList());
    var ends = of(IntStream.range(0, n * n).mapToObj(i -> turns.get(i % n)).toList());
    for (ChronoUnit unit : ChronoUnit.values()) {
      if (CalendarUntil.perSecond(unit) == 1) {
        check(unit, starts, ends, null);
      }
    }
  }

  /** Just before, at and just after each whole unit, each way, from a start with nanoseconds. */
  @Test
  @DisplayName("until at whole units of a clock or a week, and one nanosecond beside, matches")
  void besideWholeUnits() {
    var start = LocalDateTime.of(2012, 2, 29, 23, 59, 59, 999_999_500);
    for (ChronoUnit unit : ChronoUnit.values()) {
      if (unit.compareTo(ChronoUnit.WEEKS) <= 0) {
        var ends = new ArrayList<LocalDateTime>();
        for (long by : new long[] {-100_000, -1441, -61, -2, -1, 0, 1, 2, 23, 24, 59, 60, 99_999}) {
          for (long beside = -1; beside <= 1; beside++) {
            ends.add(start.plus(by, unit).plusNanos(beside));
          }
        }
        var in = of(ends.stream().map(end -> start).toList());
        check(unit, in, of(ends), null);
        check(unit, of(ends), in, null);
      }
    }
  }

  /** The counts that a long just holds and just does not, in a row of each kind. */
  @Test
  @DisplayName("the first row whose count no long holds throws and is named, and the last fits")
  void endsOfALong() {
    int length = 21;
    int threw = 0;
    for (ChronoUnit unit : List.of(ChronoUnit.NANOS, ChronoUnit.MICROS, ChronoUnit.MILLIS)) {
      long nanos = unit.getDuration().toNanos();
      for (long count : new long[] {Long.MIN_VALUE, Long.MAX_VALUE}) {
        var start = LocalDateTime.of(1970, 1, 1, 0, 0, 0, 123_456_789)
            .minusSeconds(count / CalendarUntil.perSecond(unit) / 2);
        for (long beside : new long[] {-nanos, 1 - nanos, -1, 0, 1, nanos - 1, nanos}) {
          var end = start.plus(count, unit).plusNanos(beside);
          for (int at : new int[] {0, 5, 20}) {
            var starts = new ArrayList<LocalDateTime>();
            var ends = new ArrayList<LocalDateTime>();
            for (int i = 0; i < length; i++) {
              // A second row that throws, after the first.
              boolean far = i == at || i == length - 1;
              starts.add(far ? start : end);
              ends.add(end);
            }
            check(unit, of(starts), of(ends), null);
            check(unit, of(starts), of(ends), new long[length]);
          }
          // Alone, so that the range needs both the starts and the ends.
          check(unit, of(List.of(start)), of(List.of(end)), null);
          try {
            start.until(end, unit);
          } catch (ArithmeticException e) {
            threw++;
          }
        }
      }
    }
    // One unit past a long, each way in three units, which is twice among the 7 of NANOS.
    assertEquals(8, threw);
  }

  /** Case 15 of the fuzz's seed 1. */
  @Test
  @DisplayName("a count of microseconds over a billion years throws")
  void farPastALong() {
    var start = LocalDateTime.ofEpochSecond(-31_557_014_135_553_188L, 0, ZoneOffset.UTC);
    var end = LocalDateTime.ofEpochSecond(-3_694_973_411L, 999_999_999, ZoneOffset.UTC);
    assertThrows(ArithmeticException.class, () -> start.until(end, ChronoUnit.MICROS));
    check(ChronoUnit.MICROS, of(List.of(start)), of(List.of(end)), null);
  }

  @Test
  @DisplayName("with no row valid in both, no unit and no count makes until throw")
  void noValidRow() {
    var min = of(List.of(LocalDateTime.MIN, LocalDateTime.MIN));
    var max = of(List.of(LocalDateTime.MAX, LocalDateTime.MAX));
    var in = LocalDateTimeVector.wrap(min.secondArray(), min.nanoArray(), new long[] {1});
    var end = LocalDateTimeVector.wrap(max.secondArray(), max.nanoArray(), new long[] {2});
    for (ChronoUnit unit : ChronoUnit.values()) {
      check(unit, in, end, null);
      check(unit, end, in, new long[2]);
    }
  }

  @Test
  @DisplayName("an end or a result of another length is refused, and so are nulls")
  void refusals() {
    var in = new LocalDateTimeVector(65);
    Class<IllegalArgumentException> e = IllegalArgumentException.class;
    for (ChronoUnit unit : ChronoUnit.values()) {
      refused("end has 64 rows, not 65", e, () -> in.until(new LocalDateTimeVector(64), unit));
      refused("result has 64 rows, not 65", e, () -> in.until(in, unit, new long[64]));
    }
    refused("unit", NullPointerException.class, () -> in.until(in, null));
    assertThrows(NullPointerException.class, () -> in.until(null, ChronoUnit.DAYS));
  }
}

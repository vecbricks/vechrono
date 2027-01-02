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

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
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

/** {@link LocalDateVector#until} against {@code LocalDate.until}, row by row. */
class LocalDateVectorUntilTest {

  private static final long MIN = LocalDate.MIN.toEpochDay();
  private static final long MAX = LocalDate.MAX.toEpochDay();

  static Map<String, Executable> faultCatchers() {
    var catchers = new LinkedHashMap<String, Executable>();
    catchers.put("date.eraEarly", () -> PlantedFaultTest.assertCaught(
        "date.eraEarly", () -> new LocalDateVectorUntilTest().betweenTurns()));
    catchers.put("date.unitUnchecked", () -> PlantedFaultTest.assertCaught(
        "date.unitUnchecked", () -> new LocalDateVectorUntilTest().betweenTurns()));
    return catchers;
  }

  private static LocalDateVector of(List<LocalDate> rows) {
    return LocalDateVector.wrap(rows.stream().mapToLong(LocalDate::toEpochDay).toArray());
  }

  private static LocalDate date(LocalDateVector in, int row) {
    return LocalDate.ofEpochDay(in.epochDayArray()[row]);
  }

  /**
   * Holds a call to the scalar rows: the exception of the first valid one that throws, with
   * nothing written, or every row.
   *
   * @param to the array to write into, which may be that of an input, or null
   */
  private static void check(ChronoUnit unit, LocalDateVector in, LocalDateVector end, long[] to) {
    int length = in.length();
    String what = unit + ", " + length + " rows";
    Long[] want = new Long[length];
    String[] rows = new String[length];
    for (int i = 0; i < length; i++) {
      if (on(in.validArray(), i) && on(end.validArray(), i)) {
        rows[i] = what + ", row " + i + ", " + date(in, i) + " to " + date(end, i);
        try {
          want[i] = date(in, i).until(date(end, i), unit);
        } catch (DateTimeException e) {
          long[] before = to == null ? null : to.clone();
          var thrown = assertThrows(DateTimeException.class,
              () -> in.until(end, unit, to == null ? new long[length] : to), rows[i]);
          assertSame(e.getClass(), thrown.getClass(), rows[i]);
          assertEquals("row " + i + ", " + unit + ": " + e.getMessage(), thrown.getMessage());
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
  @DisplayName("until of dates matches LocalDate for every unit, length and bitmap, in place too")
  void everyLength() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int length : LENGTHS) {
      for (long[] a : bitmaps(random, length)) {
        for (long[] b : bitmaps(random, length)) {
          for (ChronoUnit unit : ChronoUnit.values()) {
            long[] d = random.longs(length, MIN, MAX + 1).toArray();
            long[] e = random.longs(length, MIN, MAX + 1).toArray();
            for (int i = 0; i < length; i++) {
              // The same day, some days away, or any.
              e[i] = switch (i % 4) {
                case 0 -> d[i];
                case 1 -> Math.clamp(d[i] + random.nextInt(-400, 400), MIN, MAX);
                default -> e[i];
              };
              // Any two longs in a row that is not valid.
              d[i] = on(a, i) ? d[i] : random.nextLong();
              e[i] = on(b, i) ? e[i] : random.nextLong();
            }
            // Each time over copies, since the result may be either of the words.
            for (int word = -2; word < 2; word++) {
              var in = LocalDateVector.wrap(d.clone(), a);
              var end = LocalDateVector.wrap(e.clone(), b);
              check(unit, in, end, switch (word) {
                case -2 -> null;
                case -1 -> new long[length];
                case 0 -> in.epochDayArray();
                default -> end.epochDayArray();
              });
            }
          }
        }
      }
    }
  }

  /** Ends of months, years, decades, centuries and eras, and days beside whole weeks. */
  @Test
  @DisplayName("until between the turns of weeks, months, centuries and eras matches LocalDate")
  void betweenTurns() {
    var turns = new ArrayList<>(
        CalendarUntilTest.turns().stream().map(LocalDateTime::toLocalDate).distinct().toList());
    for (int year : new int[] {-12_000, -10, 0, 1, 2, 1012, 2002, 2022, 2112, 12_012}) {
      turns.add(LocalDate.of(year, 1, 1));
      turns.add(LocalDate.of(year, 1, 31));
      turns.add(LocalDate.of(year, 3, 1));
      turns.add(LocalDate.of(year, 12, 31));
    }
    for (int day = -8; day <= 8; day++) {
      turns.add(LocalDate.of(2012, 2, 29).plusDays(day));
    }
    turns.add(LocalDate.MIN);
    turns.add(LocalDate.MAX);
    int n = turns.size();
    var starts = of(IntStream.range(0, n * n).mapToObj(i -> turns.get(i / n)).toList());
    var ends = of(IntStream.range(0, n * n).mapToObj(i -> turns.get(i % n)).toList());
    for (ChronoUnit unit : ChronoUnit.values()) {
      check(unit, starts, ends, null);
    }
  }

  @Test
  @DisplayName("with no row valid in both, no unit makes until of dates throw")
  void noValidRow() {
    var in = LocalDateVector.wrap(new long[] {MIN, MIN}, new long[] {1});
    var end = LocalDateVector.wrap(new long[] {MAX, MAX}, new long[] {2});
    for (ChronoUnit unit : ChronoUnit.values()) {
      check(unit, in, end, null);
      check(unit, end, in, new long[2]);
    }
  }

  @Test
  @DisplayName("until of dates refuses an end or a result of another length, and nulls")
  void refusals() {
    var in = new LocalDateVector(65);
    Class<IllegalArgumentException> e = IllegalArgumentException.class;
    for (ChronoUnit unit : ChronoUnit.values()) {
      refused("end has 64 rows, not 65", e, () -> in.until(new LocalDateVector(64), unit));
      refused("result has 64 rows, not 65", e, () -> in.until(in, unit, new long[64]));
    }
    refused("unit", NullPointerException.class, () -> in.until(in, null));
    assertThrows(NullPointerException.class, () -> in.until(null, ChronoUnit.DAYS));
  }
}

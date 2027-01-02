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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.SplittableRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** {@link LocalDateVector#plusDays} and its like against {@code LocalDate}, row by row. */
class LocalDateVectorSumsTest {

  private static final long MIN = LocalDate.MIN.toEpochDay();
  private static final long MAX = LocalDate.MAX.toEpochDay();

  static Map<String, Executable> faultCatchers() {
    var catchers = new LinkedHashMap<String, Executable>();
    catchers.put("date.sumRoomSwapped", () -> PlantedFaultTest.assertCaught(
        "date.sumRoomSwapped", () -> new LocalDateVectorSumsTest().firstRowThatThrows()));
    catchers.put("date.weekShort", () -> PlantedFaultTest.assertCaught(
        "date.weekShort", () -> new LocalDateVectorSumsTest().everyLength()));
    return catchers;
  }

  /**
   * Holds a call to the scalar rows: the exception of the first valid one that throws, with
   * nothing written, or every row.
   *
   * @param amount a {@code Long}, or an amount for each row
   * @param b the bitmap of the amounts, or null
   * @param to the result to write into, which may be {@code in}, or null
   */
  private static void check(CalendarSum sum, LocalDateVector in, Object amount, long[] b,
      LocalDateVector to) {
    int length = in.length();
    long[] a = in.validArray() == null ? null : in.validArray().clone();
    long[] day = in.toEpochDay();
    String what = sum + ", " + length + " rows";
    var want = new LocalDate[length];
    for (int i = 0; i < length; i++) {
      if (on(a, i) && on(b, i)) {
        long by = amount instanceof long[] each ? each[i] : (Long) amount;
        try {
          want[i] = sum.of(LocalDate.ofEpochDay(day[i]), by);
        } catch (DateTimeException | ArithmeticException e) {
          long[] before = to == null ? null : to.toEpochDay();
          var thrown = assertThrows(RuntimeException.class, () -> sum.run(in, amount, b, to), what);
          assertSame(e.getClass(), thrown.getClass(), what);
          String start = "row " + i + ", epoch day " + day[i] + ", "
              + sum.method.replaceAll("[A-Z].*", " ") + by + " " + sum.amountName() + ": ";
          assertTrue(thrown.getMessage().startsWith(start), thrown.getMessage());
          assertArrayEquals(before, to == null ? null : to.epochDayArray(), what);
          return;
        }
      }
    }
    LocalDateVector got = sum.run(in, amount, b, to);
    if (to != null) {
      assertSame(to, got, what);
    }
    for (int i = 0; i < length; i++) {
      boolean valid = want[i] != null;
      assertEquals(valid, on(got.validArray(), i), what + ", row " + i);
      if (valid) {
        assertEquals(
            want[i], LocalDate.ofEpochDay(got.epochDayArray()[i]), what + ", row " + i);
      }
    }
  }

  private static LocalDateVector copy(LocalDateVector in) {
    return LocalDateVector.wrap(
        in.toEpochDay(), in.validArray() == null ? null : in.validArray().clone());
  }

  @Test
  @DisplayName("the sums of dates match LocalDate across lengths and bitmaps, in place too")
  void everyLength() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int length : LENGTHS) {
      for (long[] a : bitmaps(random, length)) {
        for (long[] b : bitmaps(random, length)) {
          for (CalendarSum sum : CalendarSum.values()) {
            long[] day = random.longs(length, -(1L << 24), 1L << 24).toArray();
            long[] amounts = random.longs(length, -5000, 5000).toArray();
            for (int i = 0; i < length; i++) {
              // Any two longs in a row that is not valid.
              day[i] = on(a, i) ? day[i] : random.nextLong();
              amounts[i] = on(b, i) ? amounts[i] : random.nextLong();
            }
            var in = LocalDateVector.wrap(day, a);
            var results = new ArrayList<LocalDateVector>();
            results.add(null);
            results.add(new LocalDateVector(length));
            results.add(LocalDateVector.wrap(new long[length], new long[Rows.words(length)]));
            for (LocalDateVector to : results) {
              check(sum, in, 7L, null, to);
              check(sum, in, amounts, b, to);
            }
            // Into itself, over copies, since it changes them.
            var self = copy(in);
            check(sum, self, -7L, null, self);
            self = copy(in);
            check(sum, self, amounts, b, self);
          }
        }
      }
    }
  }

  /** Amounts that end on both ends, one past them, and overflow a long, from near either end. */
  @Test
  @DisplayName("the first row whose sum LocalDate refuses throws and is named")
  void firstRowThatThrows() {
    int length = 21;
    for (CalendarSum sum : CalendarSum.values()) {
      for (long day : new long[] {MIN, MIN + 1, MIN + 400, 0, MAX - 400, MAX}) {
        var amounts = new ArrayList<Long>();
        for (long end : new long[] {MIN, MAX}) {
          long amount = sum.between(day, end);
          for (long by = amount - 2; by <= amount + 2; by++) {
            amounts.add(by);
          }
        }
        amounts.add(Long.MAX_VALUE);
        amounts.add(Long.MIN_VALUE);
        for (long amount : amounts) {
          for (int at : new int[] {0, 5, 20}) {
            long[] days = new long[length];
            long[] each = new long[length];
            // A second row that throws, after the first.
            days[at] = days[length - 1] = day;
            each[at] = each[length - 1] = amount;
            var in = LocalDateVector.wrap(days);
            check(sum, in, each, null, null);
            check(sum, in, each, null, new LocalDateVector(length));
            check(sum, in, amount, null, new LocalDateVector(length));
          }
        }
      }
    }
  }

  @Test
  @DisplayName("with no valid row no amount makes a sum of dates throw")
  void noValidRow() {
    for (CalendarSum sum : CalendarSum.values()) {
      var in = LocalDateVector.wrap(new long[] {MAX}, new long[1]);
      for (long amount : new long[] {Long.MIN_VALUE, -1, Long.MAX_VALUE}) {
        check(sum, in, amount, null, null);
        check(sum, in, new long[] {amount}, null, null);
      }
    }
  }

  @Test
  @DisplayName("results, amounts and bitmaps of another length are refused by each sum of dates")
  void lengthsMustAgree() {
    var in = new LocalDateVector(65);
    var other = new LocalDateVector(64);
    Class<IllegalArgumentException> e = IllegalArgumentException.class;
    for (CalendarSum sum : CalendarSum.values()) {
      refused("result has 64 rows, not 65", e, () -> sum.run(in, 1L, null, other));
      refused("result has 64 rows, not 65", e, () -> sum.run(in, new long[65], null, other));
      refused("the amount has 64 rows, not 65", e, () -> sum.run(in, new long[64], null, null));
      refused("a bitmap of 1 longs for 65 rows, which need 2", e,
          () -> sum.run(in, new long[65], new long[1], null));
    }
  }
}

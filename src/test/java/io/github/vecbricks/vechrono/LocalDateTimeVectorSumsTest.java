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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.SplittableRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** {@link LocalDateTimeVector#plusDays} and its like against {@code LocalDateTime}, row by row. */
class LocalDateTimeVectorSumsTest {

  private static final long MIN = LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC);
  private static final long MAX = LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC);

  static Map<String, Executable> faultCatchers() {
    var catchers = new LinkedHashMap<String, Executable>();
    catchers.put("local.sumRoomSwapped", () -> PlantedFaultTest.assertCaught(
        "local.sumRoomSwapped", () -> new LocalDateTimeVectorSumsTest().firstRowThatThrows()));
    catchers.put("local.weekShort", () -> PlantedFaultTest.assertCaught(
        "local.weekShort", () -> new LocalDateTimeVectorSumsTest().everyLength()));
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
  private static void check(CalendarSum sum, LocalDateTimeVector in, Object amount, long[] b,
      LocalDateTimeVector to) {
    int length = in.length();
    long[] a = in.validArray() == null ? null : in.validArray().clone();
    long[] second = in.secondArray().clone();
    String what = sum + ", " + length + " rows";
    var want = new LocalDateTime[length];
    for (int i = 0; i < length; i++) {
      if (on(a, i) && on(b, i)) {
        long by = amount instanceof long[] each ? each[i] : (Long) amount;
        var local = LocalDateTime.ofEpochSecond(second[i], (int) in.nanoArray()[i], ZoneOffset.UTC);
        try {
          want[i] = sum.definition.of(local, by);
        } catch (DateTimeException | ArithmeticException e) {
          long[] before = to == null ? null : to.secondArray().clone();
          var thrown = assertThrows(RuntimeException.class, () -> sum.run(in, amount, b, to), what);
          assertSame(e.getClass(), thrown.getClass(), what);
          String start = "row " + i + ", " + second[i] + " s and ";
          assertTrue(thrown.getMessage().startsWith(start), thrown.getMessage());
          assertTrue(thrown.getMessage().contains(
              " ns, " + sum.method.replaceAll("[A-Z].*", " ") + by + " " + sum.amountName()),
              thrown.getMessage());
          assertArrayEquals(before, to == null ? null : to.secondArray(), what);
          return;
        }
      }
    }
    LocalDateTimeVector got = sum.run(in, amount, b, to);
    if (to != null) {
      assertSame(to, got, what);
    }
    for (int i = 0; i < length; i++) {
      boolean valid = want[i] != null;
      assertEquals(valid, on(got.validArray(), i), what + ", row " + i);
      if (valid) {
        assertEquals(want[i], LocalDateTime.ofEpochSecond(
            got.secondArray()[i], (int) got.nanoArray()[i], ZoneOffset.UTC), what + ", row " + i);
      }
    }
  }

  private static LocalDateTimeVector copy(LocalDateTimeVector in) {
    return LocalDateTimeVector.wrap(in.secondArray().clone(), in.nanoArray().clone(),
        in.validArray() == null ? null : in.validArray().clone());
  }

  @Test
  @DisplayName("the calendar sums match LocalDateTime across lengths and bitmaps, in place too")
  void everyLength() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int length : LENGTHS) {
      for (long[] a : bitmaps(random, length)) {
        for (long[] b : bitmaps(random, length)) {
          for (CalendarSum sum : CalendarSum.values()) {
            long[] s = random.longs(length, -(1L << 40), 1L << 40).toArray();
            long[] amounts = random.longs(length, -5000, 5000).toArray();
            for (int i = 0; i < length; i++) {
              // Any two longs in a row that is not valid.
              s[i] = on(a, i) ? s[i] : random.nextLong();
              amounts[i] = on(b, i) ? amounts[i] : random.nextLong();
            }
            long[] n = random.longs(length, 0, 1_000_000_000).toArray();
            var in = LocalDateTimeVector.wrap(s, n, a);
            var results = new ArrayList<LocalDateTimeVector>();
            results.add(null);
            results.add(new LocalDateTimeVector(length));
            results.add(LocalDateTimeVector.wrap(
                new long[length], new long[length], new long[Rows.words(length)]));
            for (LocalDateTimeVector to : results) {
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
  @DisplayName("the first row whose calendar sum LocalDateTime refuses throws and is named")
  void firstRowThatThrows() {
    int length = 21;
    for (CalendarSum sum : CalendarSum.values()) {
      for (long s : new long[] {MIN, MIN + 1, MIN + 400 * 86_400L, 0, MAX - 400 * 86_400L, MAX}) {
        var amounts = new ArrayList<Long>();
        for (long end : new long[] {MIN, MAX}) {
          long amount = sum.between(Shape.SECONDS, s, end);
          for (long by = amount - 2; by <= amount + 2; by++) {
            amounts.add(by);
          }
        }
        amounts.add(Long.MAX_VALUE);
        amounts.add(Long.MIN_VALUE);
        for (long amount : amounts) {
          for (int at : new int[] {0, 5, 20}) {
            long[] second = new long[length];
            long[] each = new long[length];
            // A second row that throws, after the first.
            second[at] = second[length - 1] = s;
            each[at] = each[length - 1] = amount;
            var in = LocalDateTimeVector.wrap(second, new long[length]);
            check(sum, in, each, null, null);
            check(sum, in, each, null, new LocalDateTimeVector(length));
            check(sum, in, amount, null, new LocalDateTimeVector(length));
          }
        }
      }
    }
  }

  @Test
  @DisplayName("with no valid row no amount makes a calendar sum throw")
  void noValidRow() {
    for (CalendarSum sum : CalendarSum.values()) {
      var in = LocalDateTimeVector.wrap(new long[] {MAX}, new long[1], new long[1]);
      for (long amount : new long[] {Long.MIN_VALUE, -1, Long.MAX_VALUE}) {
        check(sum, in, amount, null, null);
        check(sum, in, new long[] {amount}, null, null);
      }
    }
  }

  @Test
  @DisplayName("results, amounts and bitmaps of another length are refused by each calendar sum")
  void lengthsMustAgree() {
    var in = new LocalDateTimeVector(65);
    var other = new LocalDateTimeVector(64);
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

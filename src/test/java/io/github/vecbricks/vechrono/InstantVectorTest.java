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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.function.Function;
import java.util.function.IntFunction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** {@link InstantVector} against {@code Instant}, row by row, at the host's preferred width. */
class InstantVectorTest {

  static final long MIN = Instant.MIN.getEpochSecond();
  static final long MAX = Instant.MAX.getEpochSecond();
  static final long SECOND = 1_000_000_000;

  /** Beside a whole vector of each width, and beside a whole word of a bitmap. */
  static final int[] LENGTHS = {0, 1, 2, 3, 4, 5, 7, 8, 9, 15, 16, 17, 63, 64, 65, 130};

  static Map<String, Executable> faultCatchers() {
    var catchers = new LinkedHashMap<String, Executable>();
    Map.<String, Executable>of(
        "rows.invalidInRange", () -> new InstantVectorTest().rowsThatAreNotValidDoNotThrow(),
        "rows.tailBitsKept", () -> new InstantVectorTest().bitsPastTheLastRowAreCleared(),
        "rows.unchecked", () -> new InstantVectorTest().wrapRefusesWhatNoInstantHolds())
        .forEach((fault, check) ->
            catchers.put(fault, () -> PlantedFaultTest.assertCaught(fault, check)));
    return catchers;
  }

  /** A method: the call with a result to write to, or null for a new one, and the scalar row. */
  record Method(String name, Function<InstantVector, InstantVector> call,
      IntFunction<String> values, IntFunction<Instant> scalar) {}

  static boolean on(long[] valid, int row) {
    return valid == null || (valid[row / 64] >> row % 64 & 1) != 0;
  }

  /** Holds a call to the scalar rows: the first exception among the valid ones, or every row. */
  static void check(
      Method method, int length, long[] a, long[] b, InstantVector to) {
    String what = method.name + ", " + length + " rows";
    var want = new Instant[length];
    for (int i = 0; i < length; i++) {
      if (on(a, i) && on(b, i)) {
        try {
          want[i] = method.scalar.apply(i);
        } catch (DateTimeException | ArithmeticException e) {
          long[] before = to == null ? null : to.getEpochSecond();
          var thrown = assertThrows(RuntimeException.class, () -> method.call.apply(to), what);
          assertSame(e.getClass(), thrown.getClass(), what);
          String why = e instanceof ArithmeticException ? "long overflow" : e.getMessage();
          assertEquals("row " + i + ", " + method.values.apply(i) + ": " + why, thrown.getMessage(),
              what);
          assertSame(e.getClass(), thrown.getCause().getClass(), what);
          if (to != null) {
            assertArrayEquals(before, to.secondArray(), what + ", after it threw");
          }
          return;
        }
      }
    }
    // The bitmaps may be the result's own.
    long[] expected = new long[(length + 63) / 64];
    for (int i = 0; i < length; i++) {
      expected[i / 64] |= want[i] == null ? 0 : 1L << i % 64;
    }
    InstantVector got = method.call.apply(to);
    if (to != null) {
      assertSame(to, got, what);
    }
    assertEquals(length, got.length(), what);
    if (a != null || b != null) {
      assertArrayEquals(expected, got.validArray(), what);
    }
    for (int i = 0; i < length; i++) {
      assertEquals(want[i] != null, on(got.validArray(), i), what + ", row " + i);
      if (want[i] != null) {
        assertEquals(want[i].getEpochSecond(), got.secondArray()[i], what + ", row " + i);
        assertEquals(want[i].getNano(), got.nanoArray()[i], what + ", row " + i);
      }
    }
  }

  /** No bitmap, random ones with bits past the last row, one with no row and one with all. */
  static List<long[]> bitmaps(SplittableRandom random, int length) {
    int words = (length + 63) / 64;
    var maps = new ArrayList<long[]>();
    maps.add(null);
    maps.add(random.longs(words).toArray());
    maps.add(new long[words]);
    maps.add(random.longs(words).map(x -> -1).toArray());
    return maps;
  }

  /** Any two longs in the rows that {@code valid} leaves out. */
  static InstantVector over(long[] s, long[] n, long[] valid) {
    for (int i = 0; i < s.length; i++) {
      if (!on(valid, i)) {
        s[i] = i % 2 == 0 ? Long.MIN_VALUE + i : Long.MAX_VALUE - i;
        n[i] = -s[i];
      }
    }
    return InstantVector.wrap(s, n, valid);
  }

  @Test
  @DisplayName("ofEpochSecond matches Instant for any adjustment, across lengths and bitmaps")
  void ofEpochSecondTakesAnyAdjustment() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int length : LENGTHS) {
      for (long[] valid : bitmaps(random, length)) {
        long[] s = random.longs(length, MIN / 2, MAX / 2).toArray();
        long[] n = random.longs(length).map(x -> x >> random.nextInt(64)).toArray();
        var method = new Method("ofEpochSecond",
            to -> valid == null
                ? to == null ? InstantVector.ofEpochSecond(s, n)
                    : InstantVector.ofEpochSecond(s, n, to)
                : to == null ? InstantVector.ofEpochSecond(s, n, valid)
                    : InstantVector.ofEpochSecond(s, n, valid, to),
            i -> s[i] + " s and " + n[i] + " ns", i -> Instant.ofEpochSecond(s[i], n[i]));
        check(method, length, valid, null, null);
        check(method, length, valid, null,
            InstantVector.wrap(new long[length], new long[length]));
      }
    }
  }

  /** Seconds near and past both ends, with adjustments that stay, leave by one, and overflow. */
  @Test
  @DisplayName("the first valid row that Instant refuses throws, and its exception names the row")
  void firstRowThatThrows() {
    long[] ends = {MIN - 1, MIN, MIN + 1, MIN + 9_223_372_037L, MAX - 9_223_372_037L, MAX - 1, MAX,
        MAX + 1, Long.MIN_VALUE, Long.MAX_VALUE};
    long[] adjustments = {0, 1, -1, SECOND - 1, SECOND, -SECOND, Long.MAX_VALUE, Long.MIN_VALUE};
    int length = 21;
    for (int at : new int[] {0, 5, 17, 20}) {
      for (long end : ends) {
        for (long adjustment : adjustments) {
          long[] s = new long[length];
          long[] n = new long[length];
          // A second row that may throw, after the first.
          s[at] = end;
          n[at] = adjustment;
          s[length - 1] = Long.MAX_VALUE;
          n[length - 1] = Long.MAX_VALUE;
          for (long[] valid : new long[][] {null, {~(1L << length - 1)}, {~(1L << at)}}) {
            var method = new Method("ofEpochSecond",
                to -> InstantVector.ofEpochSecond(s, n, valid, to),
                i -> s[i] + " s and " + n[i] + " ns", i -> Instant.ofEpochSecond(s[i], n[i]));
            check(method, length, valid, null,
                InstantVector.wrap(new long[length], new long[length]));
          }
        }
      }
    }
  }

  /** The range leaves such rows out, so that they do not start the scalar check. */
  @Test
  @DisplayName("rows that are not valid are left out of the range and of the scalar check")
  void rowsThatAreNotValidDoNotThrow() {
    long[] s = new long[70];
    s[0] = MAX;
    s[69] = MIN;
    long[] valid = {-1L << 1, ~(1L << 5)};
    long[] calls = {0};
    Rows.check(70, valid, null, i -> "", i -> calls[0]++);
    assertEquals(68, calls[0]);
    var w = Rows.workspace();
    Rows.range(s, valid, null, w);
    assertEquals(0, w.least);
    assertEquals(0, w.greatest);
  }

  @Test
  @DisplayName("bits past the last row are cleared in the result, and not in the input")
  void bitsPastTheLastRowAreCleared() {
    long[] valid = {-1};
    var made = InstantVector.ofEpochSecond(new long[5], new long[5], valid);
    assertArrayEquals(new long[] {0b11111}, made.validArray());
    assertArrayEquals(new long[] {-1}, valid, "the input's bitmap is not touched");
    // Also in the longs that the rows do not need.
    var longer = InstantVector.wrap(new long[64], new long[64], new long[] {0, -1, -1});
    InstantVector.ofEpochSecond(new long[64], new long[64], longer);
    assertArrayEquals(new long[] {-1, 0, 0}, longer.validArray());
  }

  /** A result has a bitmap of its own, and one that is there gets every row back. */
  @Test
  @DisplayName("a result has a bitmap of its own, which gets every row when the input has none")
  void bitmapsAreNotShared() {
    long[] valid = {5, 7};
    var made = InstantVector.ofEpochSecond(new long[3], new long[3], valid);
    made.validArray()[0] = 0;
    assertArrayEquals(new long[] {5, 7}, valid);
    InstantVector.ofEpochSecond(new long[3], new long[3], made);
    assertArrayEquals(new long[] {7}, made.validArray());
    assertNull(InstantVector.ofEpochSecond(new long[3], new long[3]).validArray());
  }

  @Test
  @DisplayName("wrap shares the arrays, and the getters copy them")
  void wrapSharesAndTheGettersCopy() {
    long[] s = {1, 2, 3};
    long[] n = {4, 5, 6};
    var in = InstantVector.wrap(s, n);
    assertSame(s, in.secondArray());
    assertSame(n, in.nanoArray());
    assertNull(in.validArray());
    in.getEpochSecond()[0] = 9;
    in.getNano()[0] = 9;
    assertArrayEquals(new long[] {1, 2, 3}, s);
    assertArrayEquals(new long[] {4, 5, 6}, n);
    long[] to = new long[3];
    assertSame(to, in.getEpochSecond(to));
    assertArrayEquals(s, to);
    assertArrayEquals(n, in.getNano(to));
  }

  @Test
  @DisplayName("wrap refuses a valid row that no Instant holds")
  void wrapRefusesWhatNoInstantHolds() {
    long[] ok = new long[20];
    for (long bad : new long[] {MIN - 1, MAX + 1, Long.MIN_VALUE, Long.MAX_VALUE}) {
      long[] s = new long[20];
      s[18] = bad;
      refused("row 18, " + bad + " s and 0 ns: ", DateTimeException.class,
          () -> InstantVector.wrap(s, ok));
      InstantVector.wrap(s, ok, new long[] {~(1L << 18)});
    }
    for (long bad : new long[] {-1, SECOND, Long.MIN_VALUE, Long.MAX_VALUE}) {
      long[] n = new long[20];
      n[3] = bad;
      refused("row 3, 0 s and " + bad + " ns: ", DateTimeException.class,
          () -> InstantVector.wrap(ok, n));
      InstantVector.wrap(ok, n, new long[] {~(1L << 3)});
    }
    InstantVector.wrap(new long[] {MIN, MAX}, new long[] {0, SECOND - 1});
  }

  @Test
  @DisplayName("arrays, results and bitmaps of another length are refused")
  void lengthsMustAgree() {
    var in = InstantVector.wrap(new long[65], new long[65]);
    Class<IllegalArgumentException> e = IllegalArgumentException.class;
    refused("nano has 1 rows, not 2", e, () -> InstantVector.wrap(new long[2], new long[1]));
    refused("nanoAdjustment has 1", e,
        () -> InstantVector.ofEpochSecond(new long[2], new long[1]));
    refused("result has 65", e,
        () -> InstantVector.ofEpochSecond(new long[2], new long[2], in));
    refused("result has 64", e, () -> in.getEpochSecond(new long[64]));
    refused("result has 64", e, () -> in.getNano(new long[64]));
    String bitmap = "a bitmap of 1 longs for 65 rows, which need 2";
    refused(bitmap, e, () -> InstantVector.wrap(new long[65], new long[65], new long[1]));
    refused(bitmap, e, () -> InstantVector.ofEpochSecond(new long[65], new long[65], new long[1]));
  }

  static void refused(
      String start, Class<? extends Exception> thrown, Executable call) {
    String message = assertThrows(thrown, call).getMessage();
    assertTrue(message.startsWith(start), message);
  }
}

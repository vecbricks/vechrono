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
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.SplittableRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** {@link LocalDateTimeVector} against {@code LocalDateTime}, row by row. */
class LocalDateTimeVectorTest {

  private static final long MIN = LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC);
  private static final long MAX = LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC);
  private static final int MOST = 18 * 3600;

  static Map<String, Executable> faultCatchers() {
    var catchers = new LinkedHashMap<String, Executable>();
    Map.<String, Executable>of(
        "local.offsetAdded", () -> new LocalDateTimeVectorTest().everyLength(),
        "local.endsUnchecked", () -> new LocalDateTimeVectorTest().firstRowThatThrows(),
        "local.timeUnchecked", () -> new LocalDateTimeOfTest().firstRowThatThrows(),
        "local.hour24", () -> new LocalDateTimeOfTest().firstRowThatThrows(),
        "local.minuteAsHour", () -> new LocalDateTimeOfTest().everyLength())
        .forEach((fault, check) ->
            catchers.put(fault, () -> PlantedFaultTest.assertCaught(fault, check)));
    return catchers;
  }

  /** The value of a row, or what {@code java.time} throws on it. */
  private static LocalDateTime scalar(long second, long nano, long offset) {
    ZoneOffset zoneOffset = ZoneOffset.ofTotalSeconds(Math.toIntExact(offset));
    return LocalDateTime.ofEpochSecond(second, Math.toIntExact(nano), zoneOffset);
  }

  /** Makes local times with an offset a row, or one for all, and holds each row to the scalar. */
  private static void check(
      long[] second, long[] nano, long[] offset, long[] valid, LocalDateTimeVector to) {
    var one = Arrays.stream(offset).distinct().count() == 1 && Math.abs(offset[0]) <= MOST
        ? ZoneOffset.ofTotalSeconds((int) offset[0]) : null;
    int length = second.length;
    var want = new LocalDateTime[length];
    for (int i = 0; i < length; i++) {
      if (on(valid, i)) {
        try {
          want[i] = scalar(second[i], nano[i], offset[i]);
        } catch (DateTimeException e) {
          // What a row would write differs from all of these.
          long[] before = new long[length];
          Arrays.fill(before, 9);
          var kept = LocalDateTimeVector.wrap(before.clone(), before.clone(), new long[] {2});
          String message = "row " + i + ", " + second[i] + " s and " + nano[i] + " ns, offset "
              + offset[i] + " s: " + e.getMessage();
          refusedWith(message,
              () -> LocalDateTimeVector.ofEpochSecond(second, nano, offset, valid, kept));
          if (one != null) {
            refusedWith(message,
                () -> LocalDateTimeVector.ofEpochSecond(second, nano, one, valid, kept));
          }
          assertArrayEquals(before, kept.secondArray());
          assertArrayEquals(before, kept.nanoArray());
          assertArrayEquals(new long[] {2}, kept.validArray());
          return;
        }
      }
    }
    holds(want, LocalDateTimeVector.ofEpochSecond(second, nano, offset, valid));
    if (valid == null) {
      holds(want, LocalDateTimeVector.ofEpochSecond(second, nano, offset));
      holds(want, LocalDateTimeVector.ofEpochSecond(second, nano, offset, to));
    }
    if (one != null) {
      holds(want, LocalDateTimeVector.ofEpochSecond(second, nano, one, valid));
      if (valid == null) {
        holds(want, LocalDateTimeVector.ofEpochSecond(second, nano, one));
        holds(want, LocalDateTimeVector.ofEpochSecond(second, nano, one, to));
      }
      assertSame(to, LocalDateTimeVector.ofEpochSecond(second, nano, one, valid, to));
      holds(want, to);
      back(second, want, to.toEpochSecond(one));
      back(second, want, to.toEpochSecond(one, new long[length]));
    }
    assertSame(to, LocalDateTimeVector.ofEpochSecond(second, nano, offset, valid, to));
    holds(want, to);
    if (valid == null) {
      back(second, want, to.toEpochSecond(offset));
    }
    back(second, want, to.toEpochSecond(offset, valid, new long[length]));
    // Into its own words.
    back(second, want, to.toEpochSecond(offset, valid, to.secondArray()));
  }

  private static void refusedWith(String message, Executable call) {
    assertEquals(message, assertThrows(DateTimeException.class, call).getMessage());
  }

  private static void holds(LocalDateTime[] want, LocalDateTimeVector got) {
    assertEquals(want.length, got.length());
    for (int i = 0; i < want.length; i++) {
      assertEquals(want[i] != null, on(got.validArray(), i), "row " + i);
      if (want[i] != null) {
        assertEquals(want[i], LocalDateTime.ofEpochSecond(
            got.secondArray()[i], (int) got.getNano()[i], ZoneOffset.UTC), "row " + i);
      }
    }
  }

  /** With the offset it was made with, a row gives its second back. */
  private static void back(long[] second, LocalDateTime[] want, long[] got) {
    for (int i = 0; i < want.length; i++) {
      if (want[i] != null) {
        assertEquals(second[i], got[i], "row " + i);
      }
    }
  }

  private static LocalDateTimeVector made(int length) {
    return LocalDateTimeVector.wrap(new long[length], new long[length]);
  }

  /** Rows that are not valid hold any longs, the offsets too. */
  @Test
  @DisplayName("ofEpochSecond and toEpochSecond match java.time across lengths and bitmaps")
  void everyLength() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int length : LENGTHS) {
      for (long[] valid : bitmaps(random, length)) {
        long[] s = random.longs(length, MIN / 2, MAX / 2).toArray();
        long[] n = random.longs(length, 0, 1_000_000_000).toArray();
        long[] offset = random.longs(length, -MOST, MOST + 1).toArray();
        long[] same = new long[length];
        Arrays.fill(same, -12_345);
        for (int i = 0; i < length; i++) {
          if (!on(valid, i)) {
            s[i] = random.nextLong();
            n[i] = random.nextLong();
            offset[i] = random.nextLong();
          }
        }
        check(s, n, offset, valid, made(length));
        check(s, n, same, valid, made(length));
      }
    }
  }

  /** Seconds beside both ends, nanoseconds and offsets beside both of theirs, and any longs. */
  @Test
  @DisplayName("the first valid row that java.time refuses throws, and nothing is written")
  void firstRowThatThrows() {
    int length = 11;
    for (int at : new int[] {0, 5, 10}) {
      for (long end : new long[] {MIN, MAX, 0, Long.MIN_VALUE, Long.MAX_VALUE}) {
        for (long beside : new long[] {-MOST - 1, -MOST, -1, 0, 1, MOST, MOST + 1}) {
          for (long offset : new long[] {-MOST, -1, 0, 1, MOST}) {
            for (long nano : new long[] {0, 999_999_999, -1, 1_000_000_000}) {
              long[] s = new long[length];
              long[] n = new long[length];
              long[] o = new long[length];
              // A second row that may throw, after the first.
              for (int i : new int[] {at, length - 1}) {
                s[i] = end + beside;
                n[i] = nano;
                o[i] = offset;
              }
              check(s, n, o, null, made(length));
              check(s, n, o, new long[] {~(1L << at)}, made(length));
              Arrays.fill(o, offset);
              check(s, n, o, null, made(length));
            }
          }
        }
      }
    }
  }

  @Test
  @DisplayName("an offset or a nanosecond out of range is refused, past an int too, in a valid row")
  void offsetsAndNanosecondsPastAnInt() {
    Class<DateTimeException> e = DateTimeException.class;
    for (long bad : new long[] {MOST + 1, -MOST - 1, 1L << 32, Long.MIN_VALUE, Long.MAX_VALUE}) {
      long[] offset = {0, bad};
      refused("row 1, 0 s and 0 ns, offset " + bad + " s: ", e,
          () -> LocalDateTimeVector.ofEpochSecond(new long[2], new long[2], offset));
      refused("row 1, offset " + bad + " s: ", e, () -> made(2).toEpochSecond(offset));
      made(2).toEpochSecond(offset, new long[] {1}, new long[2]);
      LocalDateTimeVector.wrap(new long[2], new long[2], new long[] {1}).toEpochSecond(offset);
    }
    for (long bad : new long[] {-1, 1_000_000_000, 1L << 32, Long.MIN_VALUE}) {
      long[] nano = {0, bad};
      refused("row 1, 0 s and " + bad + " ns", e,
          () -> LocalDateTimeVector.wrap(new long[2], nano));
      refused("row 1, 0 s and " + bad + " ns", e,
          () -> LocalDateTimeVector.ofEpochSecond(new long[2], nano, ZoneOffset.UTC));
      LocalDateTimeVector.wrap(new long[2], nano, new long[] {1});
    }
  }

  @Test
  @DisplayName("wrap shares the arrays, and getNano and ofEpochSecond copy theirs")
  void wrapSharesAndGetNanoCopies() {
    long[] s = {MIN, MAX};
    long[] n = {0, 999_999_999};
    long[] valid = {3};
    var in = LocalDateTimeVector.wrap(s, n, valid);
    assertSame(s, in.secondArray());
    assertSame(n, in.nanoArray());
    assertSame(valid, in.validArray());
    in.getNano()[0] = 9;
    assertArrayEquals(new long[] {0, 999_999_999}, n);
    assertArrayEquals(n, in.getNano(new long[2]));
    refused("row 0, " + (MIN - 1), DateTimeException.class,
        () -> LocalDateTimeVector.wrap(new long[] {MIN - 1}, new long[1]));
    var made = LocalDateTimeVector.ofEpochSecond(s, n, ZoneOffset.UTC, valid);
    assertNotSame(s, made.secondArray());
    assertNotSame(n, made.nanoArray());
    made.validArray()[0] = 0;
    assertArrayEquals(new long[] {3}, valid);
    assertNull(LocalDateTimeVector.ofEpochSecond(s, n, ZoneOffset.UTC).validArray());
  }

  @Test
  @DisplayName("getHour, getMinute and getSecond fill and return the caller's array")
  void clockGettersReturnTheCallersArray() {
    for (int length : new int[] {0, 1, 65}) {
      long[] result = new long[length];
      assertSame(result, made(length).getHour(result));
      assertSame(result, made(length).getMinute(result));
      assertSame(result, made(length).getSecond(result));
    }
  }

  @Test
  @DisplayName("the date getters fill and return the caller's array")
  void dateGettersReturnTheCallersArray() {
    for (int length : new int[] {0, 1, 65}) {
      long[] result = new long[length];
      assertSame(result, made(length).getYear(result));
      assertSame(result, made(length).getMonthValue(result));
      assertSame(result, made(length).getDayOfMonth(result));
      assertSame(result, made(length).getDayOfYear(result));
    }
  }

  @Test
  @DisplayName("arrays, results and bitmaps of another length are refused")
  void lengthsMustAgree() {
    Class<IllegalArgumentException> e = IllegalArgumentException.class;
    ZoneOffset utc = ZoneOffset.UTC;
    long[] two = new long[2];
    long[] one = new long[1];
    long[] many = new long[65];
    refused("nano has 1 rows, not 2", e, () -> LocalDateTimeVector.wrap(two, one));
    refused("nanoOfSecond has 1", e, () -> LocalDateTimeVector.ofEpochSecond(two, one, utc));
    refused("offset has 1", e, () -> LocalDateTimeVector.ofEpochSecond(two, two, one));
    refused("result has 1", e, () -> LocalDateTimeVector.ofEpochSecond(two, two, utc, made(1)));
    refused("result has 1", e, () -> LocalDateTimeVector.ofEpochSecond(two, two, two, made(1)));
    refused("offset has 1", e, () -> made(2).toEpochSecond(one));
    refused("result has 1", e, () -> made(2).toEpochSecond(utc, one));
    refused("result has 1", e, () -> made(2).toEpochSecond(two, null, one));
    refused("result has 1", e, () -> made(2).getNano(one));
    refused("result has 1", e, () -> made(2).getYear(one));
    refused("result has 1", e, () -> made(2).getMonthValue(one));
    refused("result has 1", e, () -> made(2).getDayOfMonth(one));
    refused("result has 1", e, () -> made(2).getDayOfYear(one));
    refused("result has 65", e, () -> made(64).getYear(many));
    refused("result has 65", e, () -> made(64).getMonthValue(many));
    refused("result has 65", e, () -> made(64).getDayOfMonth(many));
    refused("result has 65", e, () -> made(64).getDayOfYear(many));
    refused("result has 1", e, () -> made(2).getHour(one));
    refused("result has 1", e, () -> made(2).getMinute(one));
    refused("result has 1", e, () -> made(2).getSecond(one));
    refused("result has 65", e, () -> made(64).getHour(many));
    refused("result has 65", e, () -> made(64).getMinute(many));
    refused("result has 65", e, () -> made(64).getSecond(many));
    refused("a bitmap of 1", e, () -> LocalDateTimeVector.wrap(many, many, one));
    refused("a bitmap of 1", e, () -> LocalDateTimeVector.ofEpochSecond(many, many, utc, one));
    refused("a bitmap of 1", e, () -> LocalDateTimeVector.ofEpochSecond(many, many, many, one));
    refused("a bitmap of 1", e, () -> made(65).toEpochSecond(many, one, many));
  }
}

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

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** {@link LocalDateVector} from days held as ints and back, against {@code LocalDate}. */
class LocalDateIntTest {

  private static LocalDateVector used(int length) {
    long[] nines = new long[length];
    Arrays.fill(nines, 9);
    return LocalDateVector.wrap(nines, new long[Rows.words(length)]);
  }

  /** A row that is not valid holds any long on the way back, one past every int among them. */
  @Test
  @DisplayName("days held as ints become java.time's dates and come back, across lengths")
  void everyLength() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int length : LENGTHS) {
      for (long[] valid : bitmaps(random, length)) {
        int[] day = new int[length];
        long[] wide = new long[length];
        for (int i = 0; i < length; i++) {
          day[i] = i == 0 ? Integer.MIN_VALUE : i == 1 ? Integer.MAX_VALUE
              : random.nextInt() >> random.nextInt(32);
          wide[i] = on(valid, i) ? day[i] : random.nextLong();
        }
        LocalDateVector to = used(length);
        assertSame(to, LocalDateVector.ofEpochDay(day, valid, to));
        var all = new ArrayList<>(List.of(to, LocalDateVector.ofEpochDay(day, valid)));
        if (valid == null) {
          LocalDateVector plain = used(length);
          assertSame(plain, LocalDateVector.ofEpochDay(day, plain));
          all.add(plain);
          all.add(LocalDateVector.ofEpochDay(day));
          assertNull(all.getLast().validArray());
        }
        all.add(valid == null ? LocalDateVector.wrap(wide) : LocalDateVector.wrap(wide, valid));
        for (LocalDateVector got : all) {
          assertEquals(length, got.length());
          int[] back = new int[length];
          assertSame(back, got.toEpochDayInt(back));
          int[] made = got.toEpochDayInt();
          for (int i = 0; i < length; i++) {
            assertEquals(on(valid, i), on(got.validArray(), i), "row " + i);
            if (on(valid, i)) {
              LocalDate date = LocalDate.ofEpochDay(day[i]);
              assertEquals(date.toEpochDay(), got.epochDayArray()[i], "row " + i);
              assertEquals(Math.toIntExact(date.toEpochDay()), back[i], "row " + i);
              assertEquals(back[i], made[i], "row " + i);
            }
          }
        }
      }
    }
  }

  /** The last row fits no int either, and a call that throws writes nothing. */
  @Test
  @DisplayName("toEpochDayInt throws for the first valid row whose day no int holds")
  void firstDayThatNoIntHolds() {
    for (long bad : new long[] {Integer.MIN_VALUE - 1L, Integer.MAX_VALUE + 1L, 1L << 32,
        LocalDate.MIN.toEpochDay(), LocalDate.MAX.toEpochDay()}) {
      assertThrows(ArithmeticException.class,
          () -> Math.toIntExact(LocalDate.ofEpochDay(bad).toEpochDay()));
      int length = 2 * Rows.LANES + 1;
      for (int at = 0; at < length; at++) {
        long[] day = new long[length];
        day[0] = Integer.MIN_VALUE;
        day[1] = Integer.MAX_VALUE;
        day[length - 1] = LocalDate.MAX.toEpochDay();
        day[at] = bad;
        String message = "row " + at + ", epoch day " + bad + ": integer overflow";
        int[] to = new int[length];
        for (LocalDateVector dates : List.of(
            LocalDateVector.wrap(day), LocalDateVector.wrap(day, new long[] {-1}))) {
          for (Executable call : List.<Executable>of(
              dates::toEpochDayInt, () -> dates.toEpochDayInt(to))) {
            // The thread keeps the last range, so the call is to find its own, not that of wrap.
            LocalDateVector.wrap(new long[length]);
            assertEquals(message, assertThrows(ArithmeticException.class, call).getMessage());
          }
        }
        assertArrayEquals(new int[length], to);
        long[] others = {~(1L << at | 1L << length - 1)};
        int[] got = LocalDateVector.wrap(day, others).toEpochDayInt();
        for (int i = 0; i < length; i++) {
          if (on(others, i)) {
            assertEquals(day[i], got[i]);
          }
        }
      }
    }
  }

  @Test
  @DisplayName("results of another length and a bitmap that is too short are refused")
  void lengthsMustAgree() {
    Class<IllegalArgumentException> e = IllegalArgumentException.class;
    int[] many = new int[65];
    refused("result has 1", e, () -> LocalDateVector.ofEpochDay(many, used(1)));
    refused("a bitmap of 1", e, () -> LocalDateVector.ofEpochDay(many, new long[1]));
    // Before the days are looked at, which no int holds.
    var two = LocalDateVector.wrap(new long[] {1L << 32, 1L << 32});
    refused("result has 1", e, () -> two.toEpochDayInt(new int[1]));
    refused("result has 65", e, () -> two.toEpochDayInt(many));
  }

  @Test
  @DisplayName("the rows of LocalDateOfBenchmark for ints give the same values")
  void theBenchmarksRowsGiveTheSameValues() {
    var benchmark = new LocalDateOfBenchmark();
    for (int size : new int[] {64, 4096}) {
      var s = new LocalDateOfBenchmark.Ints();
      s.size = size;
      s.setUp();
      int[] day = s.flat.clone();
      assertArrayEquals(day, Arrays.stream(benchmark.javaTimeOfEpochDayInts(s))
          .mapToInt(date -> (int) date.toEpochDay()).toArray());
      assertArrayEquals(day, benchmark.javaTimeToEpochDayInt(s));
      // The two ways write into the same results, so each starts from other values.
      for (int way = 0; way < 2; way++) {
        LocalDateVector[] made = way == 0 ? benchmark.vechronoOfEpochDayInts(s)
            : benchmark.lanesOfEpochDayInts(s);
        assertArrayEquals(day, Arrays.stream(made)
            .flatMapToInt(d -> Arrays.stream(d.toEpochDayInt())).toArray());
        for (LocalDateVector dates : made) {
          Arrays.fill(dates.epochDayArray(), 9);
        }
        int[][] back = way == 0 ? benchmark.vechronoToEpochDayInt(s)
            : benchmark.lanesToEpochDayInt(s);
        assertArrayEquals(day, Arrays.stream(back).flatMapToInt(Arrays::stream).toArray());
        for (int[] part : back) {
          Arrays.fill(part, 9);
        }
      }
    }
  }
}

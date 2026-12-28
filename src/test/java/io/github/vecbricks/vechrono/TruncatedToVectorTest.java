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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.function.IntFunction;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** {@code truncatedTo} of {@link InstantVector} and {@link LocalDateTimeVector}. */
class TruncatedToVectorTest {

  /** Not a whole number of vectors at any width. */
  private static final int ROWS = 299;

  static Map<String, Executable> faultCatchers() {
    var catchers = new LinkedHashMap<String, Executable>();
    catchers.put("truncatedTo.minutesKept", () -> PlantedFaultTest.assertCaught(
        "truncatedTo.minutesKept", () -> rowsBody()));
    return catchers;
  }

  /** Seconds of every size within a type's range, the ends of which are the first two rows. */
  private static long[] seconds(SplittableRandom random, long least, long greatest) {
    long[] seconds = new long[ROWS];
    Arrays.setAll(seconds, i -> (random.nextBoolean() ? least : greatest) >> random.nextInt(56));
    Arrays.setAll(seconds, i -> random.nextLong(
        Math.min(seconds[i], -1), Math.max(seconds[i], 1)));
    seconds[0] = least;
    seconds[1] = greatest;
    return seconds;
  }

  /** Every third row is not valid, and holds what no value of the type does. */
  private static long[] bitmap(long[] second, long[] nano) {
    long[] valid = new long[Rows.words(ROWS)];
    for (int i = 0; i < ROWS; i++) {
      if (i % 3 != 2) {
        valid[i >>> 6] |= 1L << i;
      } else {
        second[i] = i % 2 == 0 ? Long.MIN_VALUE : Long.MAX_VALUE;
        nano[i] = Long.MIN_VALUE + i;
      }
    }
    return valid;
  }

  /** The two words of each valid row of a result against {@code java.time}'s. */
  private static void same(long[] valid, long[] second, long[] nano,
      IntFunction<long[]> want, int length, String what) {
    for (int i = 0; i < length; i++) {
      if (Rows.isValid(valid, i)) {
        assertArrayEquals(want.apply(i), new long[] {second[i], nano[i]}, what + ", row " + i);
      }
    }
  }

  private static void rowsBody() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (boolean bitmap : new boolean[] {false, true}) {
      long[] second = seconds(random, Instant.MIN.getEpochSecond(), Instant.MAX.getEpochSecond());
      long[] local = seconds(random, LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC),
          LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC));
      long[] nano = random.longs(ROWS, 0, 1_000_000_000).toArray();
      long[] localNano = nano.clone();
      long[] valid = bitmap ? bitmap(second, nano) : null;
      long[] localValid = bitmap ? bitmap(local, localNano) : null;
      var instants = InstantVector.wrap(second, nano, valid);
      var locals = LocalDateTimeVector.wrap(local, localNano, localValid);
      for (ChronoUnit unit : Truncated.UNITS) {
        var instant = instants.truncatedTo(unit);
        same(valid, instant.secondArray(), instant.nanoArray(), i -> {
          Instant want = Instant.ofEpochSecond(second[i], nano[i]).truncatedTo(unit);
          return new long[] {want.getEpochSecond(), want.getNano()};
        }, ROWS, "Instant to " + unit);
        assertArrayEquals(valid, instant.validArray());
        var time = locals.truncatedTo(unit);
        same(localValid, time.secondArray(), time.nanoArray(), i -> {
          LocalDateTime want = LocalDateTime
              .ofEpochSecond(local[i], (int) localNano[i], ZoneOffset.UTC).truncatedTo(unit);
          return new long[] {want.toEpochSecond(ZoneOffset.UTC), want.getNano()};
        }, ROWS, "LocalDateTime to " + unit);
        assertArrayEquals(localValid, time.validArray());
      }
    }
  }

  @Test
  @DisplayName("each row of instants and local times is truncated as java.time truncates it")
  void everyRow() {
    rowsBody();
  }

  /** Hours, half days and days have a loop of their own, which shifts before it divides. */
  @Test
  @DisplayName("rows beside multiples of an hour and of more, to the ends, are truncated")
  void besideLongUnits() {
    for (ChronoUnit unit : new ChronoUnit[] {
        ChronoUnit.HOURS, ChronoUnit.HALF_DAYS, ChronoUnit.DAYS}) {
      long step = unit.getDuration().toSeconds();
      // The least second is a multiple of each of these units, the greatest is one less than one.
      long low = Instant.MIN.getEpochSecond();
      long high = Instant.MAX.getEpochSecond();
      long[] second = LongStream.of(low + step, -step, 0, step, high + 1 - step)
          .flatMap(multiple -> LongStream.of(multiple - 1, multiple, multiple + 1))
          .flatMap(s -> LongStream.of(s, Math.clamp(s - step, low, high)))
          .flatMap(s -> LongStream.of(s, low, high))
          .toArray();
      var got = InstantVector.wrap(second, new long[second.length]).truncatedTo(unit);
      same(null, got.secondArray(), got.nanoArray(), i -> new long[] {
          Instant.ofEpochSecond(second[i]).truncatedTo(unit).getEpochSecond(), 0
      }, second.length, "Instant to " + unit);
    }
  }

  @Test
  @DisplayName("truncatedTo returns the result it was given, which may be the receiver")
  void intoAResult() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (ChronoUnit unit : Truncated.UNITS) {
      long[] second = seconds(random, -1L << 40, 1L << 40);
      long[] nano = random.longs(ROWS, 0, 1_000_000_000).toArray();
      var instants = InstantVector.wrap(second.clone(), nano.clone());
      var locals = LocalDateTimeVector.wrap(second.clone(), nano.clone());
      InstantVector wantInstants = instants.truncatedTo(unit);
      var instant = new InstantVector(ROWS);
      assertSame(instant, instants.truncatedTo(unit, instant));
      assertArrayEquals(wantInstants.secondArray(), instant.secondArray());
      assertArrayEquals(wantInstants.nanoArray(), instant.nanoArray());
      assertSame(instants, instants.truncatedTo(unit, instants));
      assertArrayEquals(wantInstants.secondArray(), instants.secondArray());
      assertArrayEquals(wantInstants.nanoArray(), instants.nanoArray());
      LocalDateTimeVector wantLocals = locals.truncatedTo(unit);
      var local = new LocalDateTimeVector(ROWS);
      assertSame(local, locals.truncatedTo(unit, local));
      assertArrayEquals(wantLocals.secondArray(), local.secondArray());
      assertArrayEquals(wantLocals.nanoArray(), local.nanoArray());
      assertSame(locals, locals.truncatedTo(unit, locals));
      assertArrayEquals(wantLocals.secondArray(), locals.secondArray());
      assertArrayEquals(wantLocals.nanoArray(), locals.nanoArray());
    }
  }

  @Test
  @DisplayName("truncatedTo refuses a result of another length")
  void anotherLength() {
    var instants = new InstantVector(ROWS);
    var locals = new LocalDateTimeVector(ROWS);
    for (int length : new int[] {0, ROWS - 1, ROWS + 1}) {
      assertThrows(IllegalArgumentException.class,
          () -> instants.truncatedTo(ChronoUnit.HOURS, new InstantVector(length)));
      assertThrows(IllegalArgumentException.class,
          () -> locals.truncatedTo(ChronoUnit.HOURS, new LocalDateTimeVector(length)));
    }
  }

  @Test
  @DisplayName("truncatedTo refuses a unit with java.time's exception type, and only for a row")
  void refusedUnits() {
    var instants = new InstantVector(ROWS);
    var locals = new LocalDateTimeVector(ROWS);
    var noRows = InstantVector.wrap(new long[ROWS], new long[ROWS], new long[Rows.words(ROWS)]);
    var noLocals =
        LocalDateTimeVector.wrap(new long[ROWS], new long[ROWS], new long[Rows.words(ROWS)]);
    for (ChronoUnit unit : ChronoUnit.values()) {
      refusedAs(() -> Instant.EPOCH.truncatedTo(unit), () -> instants.truncatedTo(unit));
      refusedAs(() -> LocalDateTime.of(1970, 1, 1, 0, 0).truncatedTo(unit),
          () -> locals.truncatedTo(unit));
      // No valid row: nothing for java.time to refuse.
      noRows.truncatedTo(unit);
      noLocals.truncatedTo(unit);
      new InstantVector(0).truncatedTo(unit);
      new LocalDateTimeVector(0).truncatedTo(unit);
    }
    String message = assertThrows(
        RuntimeException.class, () -> instants.truncatedTo(ChronoUnit.WEEKS)).getMessage();
    assertEquals("row 0, Weeks: ", message.substring(0, 14));
    assertEquals("unit",
        assertThrows(NullPointerException.class, () -> instants.truncatedTo(null)).getMessage());
    assertEquals("unit",
        assertThrows(NullPointerException.class, () -> locals.truncatedTo(null)).getMessage());
  }

  /** {@code call} throws the class that {@code javaTime} throws, or neither throws. */
  static void refusedAs(Runnable javaTime, Runnable call) {
    RuntimeException refusal = null;
    try {
      javaTime.run();
    } catch (RuntimeException e) {
      refusal = e;
    }
    if (refusal == null) {
      call.run();
    } else {
      assertEquals(refusal.getClass(),
          assertThrows(RuntimeException.class, call::run).getClass());
    }
  }
}

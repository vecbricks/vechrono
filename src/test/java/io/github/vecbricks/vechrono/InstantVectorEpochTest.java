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
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigInteger;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.SplittableRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** {@link InstantVector}'s methods of epoch milliseconds and microseconds, against Instant. */
@DisplayName("InstantVectorEpochTest: InstantVector and epoch milliseconds and microseconds")
class InstantVectorEpochTest {

  private static final long SECOND = 1_000_000_000;

  /** A unit, with the methods of the array type and what java.time says of one row. */
  private enum Unit {
    MILLI(1000), MICRO(1_000_000);

    final long perSecond;

    Unit(long perSecond) {
      this.perSecond = perSecond;
    }

    InstantVector of(long[] counts, long[] valid, InstantVector to) {
      if (this == MILLI) {
        if (valid == null) {
          return to == null ? InstantVector.ofEpochMilli(counts)
              : InstantVector.ofEpochMilli(counts, to);
        }
        return to == null ? InstantVector.ofEpochMilli(counts, valid)
            : InstantVector.ofEpochMilli(counts, valid, to);
      }
      if (valid == null) {
        return to == null ? InstantVector.ofEpochMicros(counts)
            : InstantVector.ofEpochMicros(counts, to);
      }
      return to == null ? InstantVector.ofEpochMicros(counts, valid)
          : InstantVector.ofEpochMicros(counts, valid, to);
    }

    long[] to(InstantVector in, long[] result) {
      if (this == MILLI) {
        return result == null ? in.toEpochMilli() : in.toEpochMilli(result);
      }
      return result == null ? in.toEpochMicros() : in.toEpochMicros(result);
    }

    Instant instant(long count) {
      return this == MILLI ? Instant.ofEpochMilli(count)
          : Instant.EPOCH.plus(count, ChronoUnit.MICROS);
    }

    /**
     * Rounded down; ArithmeticException where it is no long. For milliseconds it is {@code
     * Instant}'s own. For microseconds it is exact arithmetic, since {@code java.time} has no
     * method with this rule.
     */
    long count(long second, long nano) {
      if (this == MILLI) {
        return Instant.ofEpochSecond(second, nano).toEpochMilli();
      }
      return BigInteger.valueOf(second).multiply(BigInteger.valueOf(perSecond))
          .add(BigInteger.valueOf(nano / (SECOND / perSecond))).longValueExact();
    }
  }

  static Map<String, Executable> faultCatchers() {
    var catchers = new LinkedHashMap<String, Executable>();
    catchers.put("epochUnits.endUnchecked", () -> PlantedFaultTest.assertCaught(
        "epochUnits.endUnchecked", () -> new InstantVectorEpochTest().theEndsOfALong()));
    return catchers;
  }

  @Test
  @DisplayName("ofEpochMilli and ofEpochMicros match Instant, across lengths and bitmaps")
  void countsBecomeInstants() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (Unit unit : Unit.values()) {
      for (int length : LENGTHS) {
        for (long[] valid : bitmaps(random, length)) {
          long[] counts = random.longs(length).map(x -> x >> random.nextInt(64)).toArray();
          if (length > 1) {
            counts[0] = Long.MIN_VALUE;
            counts[length - 1] = Long.MAX_VALUE;
          }
          var given = InstantVector.wrap(new long[length], new long[length]);
          for (InstantVector to : Arrays.asList(null, given)) {
            InstantVector got = unit.of(counts, valid, to);
            if (to != null) {
              assertSame(to, got);
            }
            for (int i = 0; i < length; i++) {
              assertEquals(on(valid, i), on(got.validArray(), i), unit + ", row " + i);
              if (on(valid, i)) {
                Instant want = unit.instant(counts[i]);
                assertEquals(want.getEpochSecond(), got.secondArray()[i], unit + ", row " + i);
                assertEquals(want.getNano(), got.nanoArray()[i], unit + ", row " + i);
              }
            }
          }
        }
      }
    }
  }

  @Test
  @DisplayName("toEpochMilli and toEpochMicros round down, across lengths and bitmaps")
  void instantsBecomeCounts() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (Unit unit : Unit.values()) {
      long most = Long.MAX_VALUE / unit.perSecond - 1;
      for (int length : LENGTHS) {
        for (long[] valid : bitmaps(random, length)) {
          long[] s = random.longs(length, -most, most).map(x -> x >> random.nextInt(40))
              .toArray();
          long[] n = random.longs(length, 0, SECOND).toArray();
          var in = InstantVectorTest.over(s, n, valid);
          for (long[] to : Arrays.asList(null, new long[length])) {
            long[] got = unit.to(in, to);
            if (to != null) {
              assertSame(to, got);
            }
            assertEquals(length, got.length);
            for (int i = 0; i < length; i++) {
              if (on(valid, i)) {
                assertEquals(unit.count(s[i], n[i]), got[i], unit + ", row " + i);
              }
            }
          }
        }
      }
    }
  }

  /** Where {@code MICROS.between} answers for whole microseconds, it is the same count. */
  @Test
  @DisplayName("toEpochMicros rounds down, and agrees with MICROS.between on whole microseconds")
  void microsBesideJavaTime() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    int length = 4099;
    long most = Long.MAX_VALUE / 1_000_000 - 1;
    long[] s = random.longs(length, -most, most).map(x -> x >> random.nextInt(40)).toArray();
    // Every other row is of whole microseconds.
    long[] n = random.longs(length, 0, SECOND).toArray();
    for (int i = 0; i < length; i += 2) {
      n[i] -= n[i] % 1000;
    }
    long[] got = InstantVector.wrap(s, n).toEpochMicros();
    for (int i = 0; i < length; i++) {
      assertEquals(Unit.MICRO.count(s[i], n[i]), got[i], "row " + i);
      if (i % 2 == 0) {
        Instant instant = Instant.ofEpochSecond(s[i], n[i]);
        assertEquals(ChronoUnit.MICROS.between(Instant.EPOCH, instant), got[i], "row " + i);
      }
    }
  }

  /** What the Javadoc of {@code toEpochMicros} says of {@code MICROS.between}. */
  @Test
  @DisplayName("MICROS.between rounds toward zero and throws for some counts that are longs")
  void whereMicrosBetweenDiffers() {
    Instant instant = Instant.ofEpochSecond(0, -1999);
    assertEquals(-1, ChronoUnit.MICROS.between(Instant.EPOCH, instant));
    assertArrayEquals(new long[] {-2},
        InstantVector.wrap(new long[] {-1}, new long[] {SECOND - 1999}).toEpochMicros());
    for (long count : new long[] {Long.MIN_VALUE, -9_223_372_036_854_774_838L}) {
      Instant end = Instant.EPOCH.plus(count, ChronoUnit.MICROS);
      assertThrows(ArithmeticException.class,
          () -> ChronoUnit.MICROS.between(Instant.EPOCH, end));
      assertArrayEquals(new long[] {count},
          InstantVector.ofEpochMicros(new long[] {count}).toEpochMicros());
    }
  }

  @Test
  @DisplayName("a count at either end of a long comes back from the instant made of it")
  void roundTripsAtTheEnds() {
    long[] counts = {Long.MIN_VALUE, Long.MIN_VALUE + 1, -9_223_372_036_854_774_838L, -1, 0, 1,
        Long.MAX_VALUE - 1, Long.MAX_VALUE};
    assertArrayEquals(counts, InstantVector.ofEpochMilli(counts).toEpochMilli());
    assertArrayEquals(counts, InstantVector.ofEpochMicros(counts).toEpochMicros());
  }

  /**
   * The seconds at and beside the two that hold the ends of a long, with nanoseconds on both sides
   * of the one at which the count stops to fit, each at places in a whole vector and after.
   */
  @Test
  @DisplayName("a count at an end of a long is given, and one past it throws and writes nothing")
  void theEndsOfALong() {
    // Blocks of 64 rows are passed over at once, so the rows stand in several.
    int length = 200;
    for (Unit unit : Unit.values()) {
      long least = Math.floorDiv(Long.MIN_VALUE, unit.perSecond);
      long greatest = Math.floorDiv(Long.MAX_VALUE, unit.perSecond);
      long step = SECOND / unit.perSecond;
      long lowest = Math.floorMod(Long.MIN_VALUE, unit.perSecond) * step;
      long highest = Math.floorMod(Long.MAX_VALUE, unit.perSecond) * step + step - 1;
      long[] nanos = {0, lowest - 1, lowest, highest, highest + 1, SECOND - 1};
      for (long second : new long[] {least - 1, least, least + 1, greatest - 1, greatest,
          greatest + 1}) {
        for (long nano : nanos) {
          for (int at : new int[] {0, 7, 63, 64, 199}) {
            long[] s = new long[length];
            long[] n = new long[length];
            s[at] = second;
            n[at] = nano;
            check(unit, s, n, at);
          }
        }
      }
    }
  }

  /** A batch with many rows at both ends, as one with a value that stands for no end of time. */
  @Test
  @DisplayName("rows at both ends of a long are given, and the first one past an end is named")
  void manyRowsAtTheEnds() {
    int most = Integer.MAX_VALUE;
    assertEquals(64, InstantVector.blockEnd(0, most));
    assertEquals(most, InstantVector.blockEnd(most - 63, most));
    for (Unit unit : Unit.values()) {
      for (int length : LENGTHS) {
        long[] counts = new long[length];
        long[] ends = {Long.MAX_VALUE, Long.MIN_VALUE, 0, Long.MAX_VALUE - 1, Long.MIN_VALUE + 1};
        Arrays.setAll(counts, i -> ends[i % ends.length]);
        var in = unit.of(counts, null, null);
        assertArrayEquals(counts, unit.to(in, null), unit + ", " + length + " rows");
        // One nanosecond-unit past the greatest count, in the last row that holds it.
        for (int at = length - 1; at >= 0; at--) {
          if (counts[at] == Long.MAX_VALUE) {
            in.nanoArray()[at] += SECOND / unit.perSecond;
            var thrown = assertThrows(ArithmeticException.class, () -> unit.to(in, null));
            assertEquals("row " + at + ", " + in.secondArray()[at] + " s and "
                + in.nanoArray()[at] + " ns: long overflow", thrown.getMessage());
            break;
          }
        }
      }
    }
  }

  private static void check(Unit unit, long[] s, long[] n, int at) {
    var in = InstantVector.wrap(s, n);
    String what = unit + ", " + s[at] + " s and " + n[at] + " ns in row " + at;
    long[] result = new long[s.length];
    Arrays.fill(result, 7);
    long want;
    try {
      want = unit.count(s[at], n[at]);
    } catch (ArithmeticException e) {
      var thrown = assertThrows(ArithmeticException.class, () -> unit.to(in, result), what);
      assertEquals("row " + at + ", " + s[at] + " s and " + n[at] + " ns: long overflow",
          thrown.getMessage());
      assertArrayEquals(new long[] {7, 7, 7}, Arrays.copyOfRange(result, 1, 4), what);
      assertThrows(ArithmeticException.class, () -> unit.to(in, null), what);
      // The same words in a row that is not valid make nothing throw.
      long[] valid = {-1, -1, -1, -1};
      valid[at / 64] &= ~(1L << at);
      assertEquals(0, unit.to(InstantVector.wrap(s, n, valid), result)[at == 0 ? 1 : 0], what);
      return;
    }
    assertEquals(want, unit.to(in, result)[at], what);
  }

  /**
   * Instants in steps across both ends, of whole microseconds and not: the arrays give each count
   * that is a long and throw for each that is not. {@code MICROS.between} is compared where it
   * answers for whole microseconds.
   */
  @Test
  @DisplayName("at the ends of a long, each count that fits is given and each other one throws")
  void stepsAcrossTheEnds() {
    for (Unit unit : Unit.values()) {
      for (long end : new long[] {Long.MIN_VALUE, Long.MAX_VALUE}) {
        for (long beside = -2_000_000_000; beside <= 2_000_000_000; beside += 999_500) {
          Instant instant = Instant.ofEpochSecond(Math.floorDiv(end, unit.perSecond),
              Math.floorMod(end, unit.perSecond) * (SECOND / unit.perSecond) + beside);
          var in = InstantVector.wrap(
              new long[] {instant.getEpochSecond()}, new long[] {instant.getNano()});
          String what = unit + " at " + instant;
          long want;
          try {
            want = unit.count(instant.getEpochSecond(), instant.getNano());
          } catch (ArithmeticException e) {
            assertThrows(ArithmeticException.class, () -> unit.to(in, null), what);
            continue;
          }
          assertEquals(want, unit.to(in, null)[0], what);
          if (unit == Unit.MICRO && instant.getNano() % 1000 == 0) {
            try {
              assertEquals(ChronoUnit.MICROS.between(Instant.EPOCH, instant), want, what);
            } catch (ArithmeticException e) {
              // It refuses some counts that are longs: whereMicrosBetweenDiffers holds that.
            }
          }
        }
      }
    }
  }

  @Test
  @DisplayName("rows that are not valid hold any longs, and nothing throws")
  void rowsThatAreNotValidDoNotThrow() {
    long[] s = new long[70];
    long[] n = new long[70];
    long[] valid = {0x5555_5555_5555_5555L, 0x15};
    for (Unit unit : Unit.values()) {
      var in = InstantVectorTest.over(s, n, valid);
      long[] got = unit.to(in, null);
      for (int i = 0; i < 70; i++) {
        if (on(valid, i)) {
          assertEquals(0, got[i], unit + ", row " + i);
        }
      }
    }
  }

  @Test
  @DisplayName("results and bitmaps of another length are refused by each method of the counts")
  void lengthsMustAgree() {
    var in = InstantVector.wrap(new long[65], new long[65]);
    Class<IllegalArgumentException> e = IllegalArgumentException.class;
    for (Unit unit : Unit.values()) {
      InstantVectorTest.refused("result has 65", e, () -> unit.of(new long[2], null, in));
      InstantVectorTest.refused("result has 65", e,
          () -> unit.of(new long[2], new long[1], in));
      InstantVectorTest.refused("a bitmap of 1 longs for 65 rows, which need 2", e,
          () -> unit.of(new long[65], new long[1], null));
      InstantVectorTest.refused("result has 64", e, () -> unit.to(in, new long[64]));
      InstantVectorTest.refused("result has 66", e, () -> unit.to(in, new long[66]));
    }
  }
}

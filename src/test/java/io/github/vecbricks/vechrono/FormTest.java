/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static io.github.vecbricks.vechrono.InstantVectorTest.MAX;
import static io.github.vecbricks.vechrono.InstantVectorTest.MIN;
import static io.github.vecbricks.vechrono.InstantVectorTest.SECOND;
import static io.github.vecbricks.vechrono.InstantVectorTest.bitmaps;
import static io.github.vecbricks.vechrono.InstantVectorTest.over;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.vecbricks.vechrono.InstantVectorTest.Method;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.UnsupportedTemporalTypeException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Each {@link Form} of {@code plusNanos} and of {@code truncatedTo} against {@code java.time}, on
 * every CPU, also where the public methods take another form.
 */
@DisplayName("FormTest: the forms of a loop")
class FormTest {

  /** Every length up to four vectors and beside it, and beside a word of a bitmap. */
  private static final int[] LENGTHS = LongStream.concat(
      LongStream.rangeClosed(0, 4 * Rows.LANES + 1), LongStream.of(63, 64, 65, 129))
      .mapToInt(length -> (int) length).toArray();

  static Map<String, Executable> faultCatchers() {
    var catchers = new LinkedHashMap<String, Executable>();
    Map.<String, Executable>of(
        "plusNanos.plainTruncates", () -> new FormTest().sumsBesideASecond(Form.PLAIN),
        "plusNanos.lowBitsLost", () -> new FormTest().sumsBesideASecond(Form.NARROW),
        "truncatedTo.plainTruncates", () -> new FormTest().besideMultiples(Form.PLAIN),
        "truncatedTo.narrowHalfLost", () -> new FormTest().besideMultiples(Form.NARROW))
        .forEach((fault, check) ->
            catchers.put(fault, () -> PlantedFaultTest.assertCaught(fault, check)));
    return catchers;
  }

  // ---------------------------------------------------------------------------------------------
  // plusNanos

  /** The call by {@code form}, held to {@code Instant.plusNanos} by {@link InstantVectorTest}. */
  private static void sums(
      Form form, long[] s, long[] n, long[] delta, long[] a, long[] b, InstantVector to) {
    var in = InstantVector.wrap(s, n, a);
    // The result may be over the arrays of the input.
    long[] second = s.clone();
    long[] nano = n.clone();
    var method = new Method("plusNanos by " + form,
        into -> in.plusNanos(delta, b, into == null ? new InstantVector(s.length) : into, form),
        i -> second[i] + " s and " + nano[i] + " ns, plus " + delta[i] + " ns",
        i -> Instant.ofEpochSecond(second[i], nano[i]).plusNanos(delta[i]));
    InstantVectorTest.check(
        method, s.length, a == null ? null : a.clone(), b == null ? null : b.clone(), to);
  }

  @ParameterizedTest
  @DisplayName("each form of plusNanos adds as Instant does at every length, with rows left out")
  @EnumSource(Form.class)
  void sumsAtEveryLength(Form form) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int length : LENGTHS) {
      for (long[] a : bitmaps(random, length)) {
        for (long[] b : bitmaps(random, length)) {
          long[] s = random.longs(length, -(1L << 40), 1L << 40).toArray();
          long[] n = random.longs(length, 0, SECOND).toArray();
          over(s, n, a);
          long[] delta = random.longs(length).map(x -> x >> random.nextInt(64)).toArray();
          sums(form, s, n, delta, a, b, null);
          sums(form, s, n, delta, a, b,
              over(new long[length], new long[length], new long[(length + 63) / 64]));
          // Into arrays of the receiver.
          long[] ownSecond = s.clone();
          long[] ownNano = n.clone();
          sums(form, ownSecond, ownNano, delta, a, b,
              InstantVector.wrap(ownSecond, ownNano, a == null ? null : a.clone()));
        }
      }
    }
  }

  /** Sums on, one below and one above a whole second, with deltas to both ends of a long. */
  @ParameterizedTest
  @DisplayName("each form of plusNanos carries exactly where the sum reaches a whole second")
  @EnumSource(Form.class)
  void sumsBesideASecond(Form form) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    long most = Long.MAX_VALUE / SECOND;
    long[] delta = LongStream.concat(
        LongStream.concat(LongStream.of(-most, 1 - most, -2, -1, 0, 1, 2, most - 1),
                random.longs(2000, -most, most))
            .flatMap(q -> LongStream.of(-513, -512, -511, -1, 0, 1, 511, 512, 513, SECOND / 2)
                .map(beside -> q * SECOND + beside)),
        LongStream.of(Long.MIN_VALUE, Long.MIN_VALUE + 1, Long.MAX_VALUE - 1, Long.MAX_VALUE))
        .flatMap(x -> LongStream.generate(() -> x).limit(7)).toArray();
    long[] nano = new long[delta.length];
    for (int i = 0; i < nano.length; i++) {
      long toNext = Math.floorMod(-delta[i], SECOND);
      nano[i] = switch (i % 7) {
        case 0 -> 0;
        case 1 -> 511;
        case 2 -> 512;
        case 3 -> SECOND - 1;
        case 4 -> toNext;
        case 5 -> Math.floorMod(toNext - 1, SECOND);
        default -> random.nextLong(SECOND);
      };
    }
    sums(form, new long[nano.length], nano, delta, null, null, null);
  }

  @ParameterizedTest
  @DisplayName("each form of plusNanos throws for the row that Instant refuses, and writes nothing")
  @EnumSource(Form.class)
  void sumsAtTheEnds(Form form) {
    long[] deltas = {0, 1, -1, SECOND - 1, SECOND, 1 - SECOND, -SECOND, Long.MAX_VALUE,
        Long.MIN_VALUE};
    int length = 2 * Rows.LANES + 1;
    for (int at = 0; at < length; at++) {
      for (long s : new long[] {MIN, MIN + 1, MIN + 9_223_372_037L, MAX - 9_223_372_037L, MAX - 1,
          MAX}) {
        for (long n : new long[] {0, 1, SECOND - 1}) {
          for (long delta : deltas) {
            long[] second = new long[length];
            long[] nano = new long[length];
            long[] each = new long[length];
            second[at] = s;
            nano[at] = n;
            each[at] = delta;
            sums(form, second, nano, each, null, null, null);
            sums(form, second, nano, each, null, null, new InstantVector(length));
            // The same row left out: nothing to throw for.
            sums(form, second, nano, each, null, new long[] {~(1L << at)}, null);
          }
        }
      }
    }
  }

  // ---------------------------------------------------------------------------------------------
  // truncatedTo

  private static List<ChronoUnit> unitsOf(Form form) {
    return Arrays.stream(Truncated.UNITS).filter(form::truncatesTo).toList();
  }

  /** The call by {@code form} into {@code to}, held to {@code LocalDateTime.truncatedTo}. */
  private static void truncates(Form form, ChronoUnit unit, long[] s, long[] n, long[] valid,
      LocalDateTimeVector to) {
    var want = new long[s.length][];
    for (int i = 0; i < s.length; i++) {
      if (Rows.isValid(valid, i)) {
        LocalDateTime row =
            LocalDateTime.ofEpochSecond(s[i], (int) n[i], ZoneOffset.UTC).truncatedTo(unit);
        want[i] = new long[] {row.toEpochSecond(ZoneOffset.UTC), row.getNano()};
      }
    }
    String what = form + " to " + unit + " of " + s.length + " rows";
    assertSame(to, LocalDateTimeVector.wrap(s, n, valid).truncatedTo(unit, to, form), what);
    for (int i = 0; i < s.length; i++) {
      assertEquals(want[i] != null, Rows.isValid(to.validArray(), i), what + ", row " + i);
      if (want[i] != null) {
        assertArrayEquals(want[i], new long[] {to.secondArray()[i], to.nanoArray()[i]},
            what + ", row " + i);
      }
    }
  }

  @ParameterizedTest
  @DisplayName("each form truncates to its units as LocalDateTime at every length, rows left out")
  @EnumSource(Form.class)
  void truncatesAtEveryLength(Form form) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int length : LENGTHS) {
      for (long[] valid : bitmaps(random, length)) {
        for (ChronoUnit unit : unitsOf(form)) {
          long[] s = random.longs(length, MIN / 2, MAX / 2)
              .map(x -> x >> random.nextInt(56)).toArray();
          long[] n = random.longs(length, 0, SECOND).toArray();
          over(s, n, valid);
          truncates(form, unit, s, n, valid, new LocalDateTimeVector(length));
          // Into arrays of the receiver.
          truncates(form, unit, s, n, valid,
              LocalDateTimeVector.wrap(s, n, valid == null ? null : valid.clone()));
        }
      }
    }
  }

  /** Beside multiples of the unit from one end of {@code LocalDateTime} to the other. */
  @ParameterizedTest
  @DisplayName("each form truncates rows beside multiples of each unit, to both ends")
  @EnumSource(Form.class)
  void besideMultiples(Form form) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    long low = LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC);
    long high = LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC);
    for (ChronoUnit unit : unitsOf(form)) {
      long step = Math.max(1, unit.getDuration().toSeconds());
      long nanos = Math.min(SECOND, unit.getDuration().toNanos());
      long[] s = LongStream.concat(LongStream.of(low, high, low + step, high - step, 0, -step),
              random.longs(1000, low, high))
          .map(x -> Math.floorDiv(x, step) * step)
          .flatMap(x -> LongStream.of(x - 1, x, x + 1, x + step / 2, x + step - 1))
          .map(x -> Math.clamp(x, low, high)).toArray();
      long[] n = new long[s.length];
      Arrays.setAll(n, i -> Math.clamp(
          random.nextLong(SECOND / nanos) * nanos + i % 3 - 1, 0, SECOND - 1));
      truncates(form, unit, s, n, null, new LocalDateTimeVector(s.length));
    }
  }

  @ParameterizedTest
  @DisplayName("each form refuses a unit over a day for a valid row, and for none without one")
  @EnumSource(Form.class)
  void refusedUnits(Form form) {
    for (int length : new int[] {1, Rows.LANES, 2 * Rows.LANES + 1}) {
      var in = new LocalDateTimeVector(length);
      var none = LocalDateTimeVector.wrap(new long[length], new long[length], new long[1]);
      var to = new LocalDateTimeVector(length);
      for (ChronoUnit unit : List.of(ChronoUnit.WEEKS, ChronoUnit.FOREVER)) {
        String message = assertThrows(UnsupportedTemporalTypeException.class,
            () -> in.truncatedTo(unit, to, form)).getMessage();
        assertTrue(message.startsWith("row 0, " + unit + ": "), message);
        assertSame(to, none.truncatedTo(unit, to, form));
      }
    }
  }

  @Test
  @DisplayName("a form that has no loop for a unit is refused, and nothing is written")
  void formsThatAUnitDoesNotHave() {
    int refused = 0;
    for (Form form : Form.values()) {
      for (ChronoUnit unit : Truncated.UNITS) {
        if (!form.truncatesTo(unit)) {
          long[] to = {5};
          assertThrows(IllegalArgumentException.class,
              () -> TruncatedTo.words(unit, new long[1], new long[1], to, to, form));
          assertEquals(5, to[0]);
          refused++;
        }
      }
    }
    // NARROW has 3 of the 8 units, and PLAIN 2.
    assertEquals(11, refused);
  }

  // ---------------------------------------------------------------------------------------------
  // The choice

  @Test
  @DisplayName("each method takes the form of the table in Form, by lanes and architecture")
  void theChoice() {
    // x86 with 2, 4 and 8 lanes, and another architecture with 2, 4 and 8.
    choice("NARROW NARROW NARROW PLAIN WIDE WIDE", Form::plusNanos);
    for (ChronoUnit unit : Truncated.UNITS) {
      choice(switch (unit) {
        case HOURS, HALF_DAYS, DAYS -> "NARROW NARROW WIDE WIDE WIDE WIDE";
        case MINUTES -> "PLAIN WIDE WIDE PLAIN WIDE WIDE";
        case MILLIS -> "WIDE WIDE WIDE PLAIN WIDE WIDE";
        default -> "WIDE WIDE WIDE WIDE WIDE WIDE";
      }, (lanes, x86) -> {
        Form form = Form.truncatedTo(unit, lanes, x86);
        assertTrue(form.truncatesTo(unit), form + " to " + unit);
        return form;
      });
      assertSame(Form.truncatedTo(unit, Rows.LANES, ToLocal.X86), Form.truncatedTo(unit));
    }
    assertSame(Form.plusNanos(Rows.LANES, ToLocal.X86), Form.PLUS_NANOS);
  }

  private interface Choice {
    Form of(int lanes, boolean x86);
  }

  private static void choice(String want, Choice choice) {
    var got = new ArrayList<String>();
    for (boolean x86 : new boolean[] {true, false}) {
      for (int lanes : new int[] {2, 4, 8}) {
        got.add(choice.of(lanes, x86).name());
      }
    }
    assertEquals(want, String.join(" ", got));
  }

  // ---------------------------------------------------------------------------------------------
  // The benchmark

  @Test
  @DisplayName("the benchmark's rows of each form give what its plain loops and java.time give")
  void theBenchmarksRowsGiveTheSame() {
    var benchmark = new TwoLanesBenchmark();
    var forms = new ArrayList<TwoLanesBenchmark.Forms>();
    for (Form form : Form.values()) {
      var of = new TwoLanesBenchmark.Forms();
      of.form = form.name();
      of.setUp();
      forms.add(of);
    }
    for (int size : new int[] {64, 1024, 4096}) {
      var sums = new JavaTimeBenchmark.Sums();
      sums.size = size;
      sums.setUp();
      Instant[] want = new JavaTimeBenchmark().javaTimePlusNanos(sums);
      long[] second = Arrays.stream(want).mapToLong(Instant::getEpochSecond).toArray();
      long[] nano = Arrays.stream(want).mapToLong(Instant::getNano).toArray();
      assertArrayEquals(second, benchmark.scalarLongsPlusNanosOneDivision(sums));
      assertArrayEquals(nano, sums.toNano);
      for (var form : forms) {
        InstantVector[] got = benchmark.vechronoPlusNanosBy(sums, form);
        assertArrayEquals(second,
            Arrays.stream(got).flatMapToLong(c -> Arrays.stream(c.secondArray())).toArray());
        assertArrayEquals(nano,
            Arrays.stream(got).flatMapToLong(c -> Arrays.stream(c.nanoArray())).toArray());
      }
      truncatingRows(benchmark, size);
    }
  }

  private static void truncatingRows(TwoLanesBenchmark benchmark, int size) {
    var times = new TruncatedToBenchmark.Times();
    times.size = size;
    times.setUp();
    for (ChronoUnit unit : List.of(ChronoUnit.DAYS, ChronoUnit.MINUTES, ChronoUnit.MILLIS)) {
      long[] second = switch (unit) {
        case DAYS -> new TruncatedToBenchmark().javaTimeToDay(times);
        case MINUTES -> benchmark.scalarLongsToMinute(times);
        default -> benchmark.scalarLongsToMilli(times);
      };
      LocalDateTime[] want = Arrays.stream(times.locals)
          .map(local -> local.truncatedTo(unit)).toArray(LocalDateTime[]::new);
      long[] nano = Arrays.stream(want).mapToLong(LocalDateTime::getNano).toArray();
      assertArrayEquals(
          Arrays.stream(want).mapToLong(to -> to.toEpochSecond(ZoneOffset.UTC)).toArray(), second);
      assertArrayEquals(nano, times.toNano);
      for (Form form : Form.values()) {
        if (!form.truncatesTo(unit)) {
          continue;
        }
        var by = new TwoLanesBenchmark.Units();
        by.to = unit.name() + "-" + form;
        by.setUp();
        LocalDateTimeVector[] got = benchmark.vechronoTruncatedToBy(times, by);
        assertArrayEquals(second,
            Arrays.stream(got).flatMapToLong(c -> Arrays.stream(c.secondArray())).toArray());
        assertArrayEquals(nano,
            Arrays.stream(got).flatMapToLong(c -> Arrays.stream(c.nanoArray())).toArray());
      }
    }
  }
}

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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.Year;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.SplittableRandom;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** {@link LocalDateVector#of} against {@code LocalDate.of}, and its forms at each width. */
class LocalDateOfTest {

  private static final long MIN = LocalDate.MIN.toEpochDay();
  private static final long MAX = LocalDate.MAX.toEpochDay();

  /** A year, a month and a day that are no date. The last ones are dates in the low 32 bits. */
  private static final long[][] NO_DATES = {
      {2007, 2, 29}, {2007, 2, 30}, {2008, 2, 30}, {1900, 2, 29}, {-100, 2, 29}, {0, 2, 30},
      {2007, 4, 31}, {2007, 6, 31}, {2007, 9, 31}, {2007, 11, 31}, {2007, 1, 0}, {2007, 1, -1},
      {2007, 1, 32}, {2007, 12, 32}, {2007, 0, 1}, {2007, -1, 1}, {2007, 13, 1},
      {1_000_000_000, 1, 1}, {-1_000_000_000, 1, 1}, {Integer.MIN_VALUE, 1, 1},
      {Integer.MAX_VALUE, 1, 1}, {1_000_000_000, 13, 32}, {2007, 13, 32},
      {Long.MIN_VALUE, 1, 1}, {Long.MAX_VALUE, 1, 1}, {2007, Long.MIN_VALUE, 1},
      {2007, Long.MAX_VALUE, 1}, {2007, 1, Long.MIN_VALUE}, {2007, 1, Long.MAX_VALUE},
      {1L << 32 | 2007, 1, 1}, {2007, 1L << 32 | 1, 1}, {2007, 1, 1L << 32 | 1}};

  /** {@code LocalDate.of}, whose ints are longs that its fields refuse where no int holds them. */
  static LocalDate date(long year, long month, long dayOfMonth) {
    return LocalDate.of(ChronoField.YEAR.checkValidIntValue(year),
        ChronoField.MONTH_OF_YEAR.checkValidIntValue(month),
        ChronoField.DAY_OF_MONTH.checkValidIntValue(dayOfMonth));
  }

  /** Three arrays, of the years, the months and the days of the month. */
  private static long[][] fields(List<long[]> rows) {
    long[][] fields = new long[3][rows.size()];
    for (int i = 0; i < rows.size(); i++) {
      for (int f = 0; f < 3; f++) {
        fields[f][i] = rows.get(i)[f];
      }
    }
    return fields;
  }

  /** Both forms on rows with a whole number of vectors, each after other rows than the last. */
  private static void forms(VectorSpecies<Long> species, List<long[]> rows) {
    while (rows.size() % species.length() != 0) {
      rows.add(new long[] {1970, 1, 1});
    }
    long[][] in = fields(rows);
    long[] day = new long[rows.size()];
    long[] refused = new long[rows.size()];
    for (int i = 0; i < day.length; i += species.length()) {
      LongVector year = LongVector.fromArray(species, in[0], i);
      LongVector month = LongVector.fromArray(species, in[1], i);
      LongVector dayOfMonth = LongVector.fromArray(species, in[2], i);
      DateOf.epochDay(year, month, dayOfMonth).intoArray(day, i);
      DateOf.refused(year, month, dayOfMonth).intoArray(refused, i);
    }
    for (int i = 0; i < day.length; i++) {
      String row = Arrays.toString(rows.get(i));
      LocalDate date = null;
      try {
        date = date(in[0][i], in[1][i], in[2][i]);
      } catch (DateTimeException e) {
        // No date.
      }
      assertEquals(date == null, refused[i] < 0, row);
      if (date != null) {
        assertEquals(date.toEpochDay(), day[i], row);
      }
    }
  }

  @ParameterizedTest
  @DisplayName("the forms match java.time on each month and day 0 to 32 of 400 years and both ends")
  @EnumSource(VectorWidth.class)
  void formsAtEachWidth(VectorWidth width) {
    VectorSpecies<Long> species = width.species();
    for (int first : new int[] {1800, -400, Year.MIN_VALUE - 1, Year.MAX_VALUE - 398}) {
      var rows = new ArrayList<long[]>();
      for (int year = first; year < first + 400; year++) {
        for (int month = 0; month <= 13; month++) {
          for (int day = 0; day <= 32; day++) {
            rows.add(new long[] {year, month, day});
          }
        }
      }
      forms(species, rows);
    }
    forms(species, new ArrayList<>(Arrays.asList(NO_DATES)));
  }

  private static LocalDateVector used(int length) {
    long[] nines = new long[length];
    Arrays.fill(nines, 9);
    return LocalDateVector.wrap(nines, new long[Rows.words(length)]);
  }

  /** Rows that are not valid hold any longs. */
  @Test
  @DisplayName("of matches java.time across lengths, bitmaps and LocalDate's range")
  void everyLength() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int length : LENGTHS) {
      for (long[] valid : bitmaps(random, length)) {
        long[][] in = new long[3][length];
        long[] want = new long[length];
        for (int i = 0; i < length; i++) {
          if (on(valid, i)) {
            LocalDate date = LocalDate.ofEpochDay(i == 0 ? MIN : i == 1 ? MAX
                : random.nextLong(MIN, MAX + 1) >> random.nextInt(39));
            want[i] = date.toEpochDay();
            in[0][i] = date.getYear();
            in[1][i] = date.getMonthValue();
            in[2][i] = date.getDayOfMonth();
          } else {
            in[0][i] = random.nextLong();
            in[1][i] = random.nextInt(-1, 15);
            in[2][i] = random.nextLong();
          }
        }
        LocalDateVector to = used(length);
        assertSame(to, LocalDateVector.of(in[0], in[1], in[2], valid, to));
        var all = new ArrayList<>(List.of(
            to, LocalDateVector.of(in[0], in[1], in[2], valid)));
        if (valid == null) {
          LocalDateVector plain = used(length);
          assertSame(plain, LocalDateVector.of(in[0], in[1], in[2], plain));
          all.add(plain);
          all.add(LocalDateVector.of(in[0], in[1], in[2]));
          assertNull(all.getLast().validArray());
        }
        for (LocalDateVector got : all) {
          assertEquals(length, got.length());
          for (int i = 0; i < length; i++) {
            assertEquals(on(valid, i), on(got.validArray(), i), "row " + i);
            if (on(valid, i)) {
              assertEquals(want[i], got.epochDayArray()[i], "row " + i);
            }
          }
        }
      }
    }
  }

  /**
   * The bad row is once the only one, so that in a whole vector the check on lanes has to find it,
   * and once the last row is no date either. A call that throws writes nothing.
   */
  @Test
  @DisplayName("of throws java.time's exception for the first valid row that is no date")
  void firstRowThatThrows() {
    for (long[] bad : NO_DATES) {
      String why = assertThrows(
          DateTimeException.class, () -> date(bad[0], bad[1], bad[2])).getMessage();
      if (Arrays.stream(bad).allMatch(x -> x == (int) x)) {
        assertEquals(assertThrows(DateTimeException.class,
            () -> LocalDate.of((int) bad[0], (int) bad[1], (int) bad[2])).getMessage(), why);
      }
      int length = 2 * Rows.LANES + 1;
      for (int k = 0; k < 2 * length; k++) {
        int at = k / 2;
        long[] last = k % 2 == 0 ? new long[] {2000, 2, 29} : new long[] {2007, 13, 1};
        var rows = new ArrayList<long[]>();
        for (int i = 0; i < length; i++) {
          rows.add(i == at ? bad : i == length - 1 ? last
              : new long[] {2000, 2, 29});
        }
        long[][] in = fields(rows);
        String message = "row " + at + ", year " + bad[0] + ", month " + bad[1]
            + ", day of month " + bad[2] + ": " + why;
        LocalDateVector to = used(length);
        for (Executable call : List.<Executable>of(
            () -> LocalDateVector.of(in[0], in[1], in[2]),
            () -> LocalDateVector.of(in[0], in[1], in[2], to),
            () -> LocalDateVector.of(in[0], in[1], in[2], new long[] {-1}),
            () -> LocalDateVector.of(in[0], in[1], in[2], new long[] {-1}, to))) {
          assertEquals(message, assertThrows(DateTimeException.class, call).getMessage());
        }
        assertArrayEquals(used(length).epochDayArray(), to.epochDayArray());
        assertArrayEquals(used(length).validArray(), to.validArray());
        long[] others = {~(1L << at | 1L << length - 1)};
        long[] got = LocalDateVector.of(in[0], in[1], in[2], others).epochDayArray();
        for (int i = 0; i < length; i++) {
          if (on(others, i)) {
            assertEquals(LocalDate.of(2000, 2, 29).toEpochDay(), got[i]);
          }
        }
      }
    }
  }

  @Test
  @DisplayName("of throws for one vector of rows that are all no dates")
  void everyLaneThrows() {
    long[][] in = fields(Collections.nCopies(Rows.LANES, new long[] {1900, 2, 29}));
    String message = assertThrows(DateTimeException.class,
        () -> LocalDateVector.of(in[0], in[1], in[2])).getMessage();
    assertTrue(message.startsWith("row 0, year 1900, month 2, day of month 29: "), message);
  }

  @Test
  @DisplayName("of refuses arrays and results of another length, and a bitmap that is too short")
  void lengthsMustAgree() {
    Class<IllegalArgumentException> e = IllegalArgumentException.class;
    long[] one = {1};
    long[] many = new long[65];
    // The lengths are looked at before the rows, which are no dates.
    refused("month has 1", e, () -> LocalDateVector.of(many, one, many));
    refused("dayOfMonth has 1", e, () -> LocalDateVector.of(many, many, one));
    refused("month has 65", e, () -> LocalDateVector.of(one, many, one));
    refused("dayOfMonth has 65", e, () -> LocalDateVector.of(one, one, many));
    refused("result has 1", e, () -> LocalDateVector.of(many, many, many, used(1)));
    refused("a bitmap of 1", e, () -> LocalDateVector.of(many, many, many, one));
  }

  @Test
  @DisplayName("the rows of LocalDateOfBenchmark give the same values")
  void theBenchmarksRowsGiveTheSameValues() {
    var benchmark = new LocalDateOfBenchmark();
    for (int size : new int[] {64, 4096}) {
      var s = new LocalDateOfBenchmark.Fields();
      s.size = size;
      s.setUp();
      assertArrayEquals(s.day, benchmark.scalarLongsOf(s));
      assertArrayEquals(s.day, Arrays.stream(benchmark.javaTimeOf(s))
          .mapToLong(LocalDate::toEpochDay).toArray());
      assertArrayEquals(s.day, Arrays.stream(benchmark.vechronoOf(s))
          .flatMapToLong(d -> Arrays.stream(d.epochDayArray())).toArray());
    }
  }
}

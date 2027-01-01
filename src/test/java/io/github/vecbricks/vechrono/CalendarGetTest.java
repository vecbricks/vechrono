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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.IsoFields;
import java.time.temporal.JulianFields;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalField;
import java.time.temporal.TemporalUnit;
import java.time.temporal.UnsupportedTemporalTypeException;
import java.time.temporal.ValueRange;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link LocalDateTimeVector#get(TemporalField)} against {@code LocalDateTime.get}, and what a
 * field of the caller's own throws through {@link LocalDateVector#get(TemporalField)} too.
 */
class CalendarGetTest {

  private static final long FIRST = LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC);
  private static final long LAST = LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC);
  /** More rows than two vectors of 512 bits, and not a whole number of vectors. */
  private static final int ROWS = 131;

  private static List<TemporalField> fields() {
    var fields = new ArrayList<TemporalField>(Arrays.asList(ChronoField.values()));
    fields.addAll(List.of(IsoFields.DAY_OF_QUARTER, IsoFields.QUARTER_OF_YEAR,
        IsoFields.WEEK_OF_WEEK_BASED_YEAR, IsoFields.WEEK_BASED_YEAR, JulianFields.JULIAN_DAY,
        WeekFields.ISO.dayOfWeek(), WeekFields.SUNDAY_START.weekOfYear()));
    return fields;
  }

  /** Rows of which every third is not valid and holds any long in each word. */
  private record Rows3(long[] second, long[] nano, long[] valid) {

    static Rows3 random(int length) {
      var random = new SplittableRandom(ZoneFixtures.SEED);
      long[] second = new long[length];
      long[] nano = new long[length];
      long[] valid = new long[Rows.words(length)];
      for (int i = 0; i < length; i++) {
        boolean on = i % 3 != 0;
        second[i] = on ? random.nextLong(FIRST, LAST + 1) >> random.nextInt(32)
            : random.nextLong();
        nano[i] = on ? random.nextInt(1_000_000_000) : random.nextLong();
        valid[i >>> 6] |= on ? 1L << i : 0;
      }
      // Both ends of the range are among the valid rows.
      second[1] = FIRST;
      second[2] = LAST;
      return new Rows3(second, nano, valid);
    }

    LocalDateTimeVector vector() {
      return LocalDateTimeVector.wrap(second, nano, valid);
    }

    LocalDateTime local(int row) {
      return LocalDateTime.ofEpochSecond(second[row], (int) nano[row], ZoneOffset.UTC);
    }
  }

  @Test
  @DisplayName("get gives java.time's value or exception class for each field and valid row")
  void everyField() {
    Rows3 rows = Rows3.random(ROWS);
    for (TemporalField field : fields()) {
      int row = 1;
      DateTimeException expected = null;
      try {
        rows.local(row).get(field);
      } catch (DateTimeException e) {
        expected = e;
      }
      if (expected == null) {
        long[] result = new long[ROWS];
        assertSame(result, rows.vector().get(field, result), field.toString());
        long[] made = rows.vector().get(field);
        for (int i = 0; i < ROWS; i++) {
          if (Rows.isValid(rows.valid(), i)) {
            assertEquals(rows.local(i).get(field), result[i], field + " of " + rows.local(i));
            assertEquals(result[i], made[i], field + " of " + rows.local(i));
          }
        }
      } else {
        var thrown = assertThrows(expected.getClass(), () -> rows.vector().get(field));
        assertEquals(expected.getClass(), thrown.getClass(), field.toString());
        assertTrue(thrown.getMessage().startsWith("row 1, ")
            && thrown.getMessage().endsWith(expected.getMessage()), thrown.getMessage());
      }
    }
  }

  @Test
  @DisplayName("get throws for the first valid row that java.time would throw for")
  void theFirstValidRowThatThrows() {
    // Rows 0 and 3 are not valid, and the field throws on the year of each but rows 1 and 2.
    long[] second = {LAST, 0, 0, LAST, LocalDateTime.of(3000, 1, 1, 0, 0)
        .toEpochSecond(ZoneOffset.UTC), LAST};
    long[] nano = new long[second.length];
    var local = LocalDateTimeVector.wrap(second, nano, new long[] {0b110110});
    throwsAtRow4(local::get);
  }

  @Test
  @DisplayName("get of dates throws for the first valid row that java.time would throw for")
  void theFirstValidDateThatThrows() {
    // As above: rows 0 and 3 are not valid, and the field throws on each but rows 1 and 2.
    long[] day = {LocalDate.MAX.toEpochDay(), 0, 0, LocalDate.MAX.toEpochDay(),
        LocalDate.of(3000, 1, 1).toEpochDay(), LocalDate.MAX.toEpochDay()};
    throwsAtRow4(LocalDateVector.wrap(day, new long[] {0b110110})::get);
  }

  /** Holds {@code get} to a field of the caller's own that throws first at row 4. */
  private static void throwsAtRow4(Function<TemporalField, long[]> get) {
    var own = new DateTimeException("own") {};
    List<RuntimeException> kinds = List.of(new DateTimeException("plain"),
        new UnsupportedTemporalTypeException("unsupported"), new ArithmeticException("long"), own,
        new IllegalStateException("state"));
    for (RuntimeException kind : kinds) {
      var field = new YearBelow(2000, year -> {
        throw kind;
      });
      var thrown = assertThrows(kind.getClass(), () -> get.apply(field));
      assertEquals(kind.getClass(), thrown.getClass());
      boolean named = kind.getClass() == DateTimeException.class
          || kind.getClass() == UnsupportedTemporalTypeException.class;
      if (named) {
        assertTrue(thrown.getMessage().startsWith("row 4, "), thrown.getMessage());
      } else {
        assertSame(kind, thrown);
      }
    }
    // A value past an int is refused by get itself.
    var large = new YearBelow(2000, year -> 1L << 40);
    var thrown = assertThrows(DateTimeException.class, () -> get.apply(large));
    assertTrue(thrown.getMessage().startsWith("row 4, "), thrown.getMessage());
  }

  @Test
  @DisplayName("get asks nothing of an array with no valid row and throws nothing")
  void noValidRow() {
    var local = LocalDateTimeVector.wrap(
        new long[] {Long.MIN_VALUE, Long.MAX_VALUE}, new long[] {-1, -1}, new long[1]);
    long[] result = {7, 7};
    assertSame(result, local.get(ChronoField.EPOCH_DAY, result));
    assertArrayEquals(new long[] {7, 7}, result);
    local.get(ChronoField.DAY_OF_WEEK);
    var empty = LocalDateTimeVector.wrap(new long[0], new long[0]);
    assertEquals(0, empty.get(ChronoField.OFFSET_SECONDS).length);
  }

  @Test
  @DisplayName("get refuses a null field whatever the rows, and a result of another length")
  void refusals() {
    var empty = LocalDateTimeVector.wrap(new long[0], new long[0]);
    assertThrows(NullPointerException.class, () -> empty.get(null));
    var two = LocalDateTimeVector.wrap(new long[2], new long[2]);
    for (TemporalField field : fields()) {
      for (int length : new int[] {1, 3}) {
        var thrown = assertThrows(IllegalArgumentException.class,
            () -> two.get(field, new long[length]), field.toString());
        assertTrue(thrown.getMessage().startsWith("result has " + length), thrown.getMessage());
      }
    }
  }

  /** A field of a caller's: the year below a limit, and what {@code past} gives from it on. */
  private record YearBelow(int limit, Function<Integer, Long> past) implements TemporalField {

    @Override
    public long getFrom(TemporalAccessor temporal) {
      int year = temporal.get(ChronoField.YEAR);
      return year < limit ? year : past.apply(year);
    }

    @Override
    public TemporalUnit getBaseUnit() {
      return ChronoUnit.YEARS;
    }

    @Override
    public TemporalUnit getRangeUnit() {
      return ChronoUnit.FOREVER;
    }

    @Override
    public ValueRange range() {
      return ChronoField.YEAR.range();
    }

    @Override
    public boolean isDateBased() {
      return true;
    }

    @Override
    public boolean isTimeBased() {
      return false;
    }

    @Override
    public boolean isSupportedBy(TemporalAccessor temporal) {
      return true;
    }

    @Override
    public ValueRange rangeRefinedBy(TemporalAccessor temporal) {
      return range();
    }

    @Override
    public <R extends Temporal> R adjustInto(R temporal, long value) {
      throw new UnsupportedTemporalTypeException("read only");
    }
  }
}

/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.Month;
import java.time.Year;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalField;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorOperators;

/**
 * An array of {@code LocalDate}s: for each row the days since 1970-01-01, {@code
 * LocalDate.toEpochDay()}, and a bitmap of the rows that are valid. A method does to each valid row
 * what the {@code LocalDate} method of its name does. See the package page for
 * {@linkplain io.github.vecbricks.vechrono##values nulls},
 * {@linkplain io.github.vecbricks.vechrono##results results} and
 * {@linkplain io.github.vecbricks.vechrono##errors errors}.
 *
 * <p><b>Use it</b> for many dates that you hold as counts of days, or as years, months and days:
 * for their fields, to add days, weeks, months or years to them, to count the units from one to
 * another, or to take them to local times and back.
 *
 * <p>The days are longs, since an int does not hold every {@code LocalDate}: its days end in the
 * year 5,881,580. {@link #ofEpochDay(int[])} takes days that you hold as ints, as Spark and Arrow
 * do, and {@link #toEpochDayInt()} gives them back.
 *
 * <p>The start of each day in a zone is {@code atStartOfDay().atZone(zone)}. {@code
 * LocalDate.atStartOfDay(zone)} gives another time where a gap starts before midnight and ends
 * after it.
 *
 * {@snippet :
 * long[] epochDay = {0L, 19_675L};  // 1970-01-01 and 2023-11-14
 * LocalDateVector dates = LocalDateVector.ofEpochDay(epochDay);
 * long[] month = dates.getMonthValue();
 * long[] midnight = dates.atStartOfDay().toEpochSecond(ZoneOffset.UTC);
 * }
 */
public final class LocalDateVector {

  private static final boolean ENDS_UNCHECKED = Faults.is("date.endsUnchecked");
  private static final boolean FIELDS_UNCHECKED = Faults.is("dateOf.unchecked");
  private static final boolean INT_WRAPPED = Faults.is("date.intWrapped");
  private static final boolean NANO_KEPT = Faults.is("date.nanoKept");
  private static final boolean ROOM_SWAPPED = Faults.is("date.sumRoomSwapped");

  private static final boolean UNIT_UNCHECKED = Faults.is("date.unitUnchecked");
  /** The day of 0001-01-01, the first of the later of the two eras of {@code ERAS}. */
  private static final long YEAR_1 =
      LocalDate.of(Faults.is("date.eraEarly") ? 0 : 1, 1, 1).toEpochDay();

  private static final long MIN_DAY = LocalDate.MIN.toEpochDay();
  private static final long MAX_DAY = LocalDate.MAX.toEpochDay();
  private static final long SECONDS_PER_DAY = 86_400;
  private static final long DAYS_PER_WEEK = Faults.is("date.weekShort") ? 6 : 7;
  /** The most days of one month, and of one year. */
  private static final long DAYS_PER_MONTH = 31;
  private static final long DAYS_PER_YEAR = 366;

  private final long[] epochDay;

  /** Null until the object has a row that is not valid, unless it was made over a bitmap. */
  private long[] valid;

  private LocalDateVector(long[] epochDay, long[] valid) {
    this.epochDay = epochDay;
    this.valid = valid;
  }

  LocalDateVector(int length) {
    this(new long[length], null);
  }

  // ---------------------------------------------------------------------------------------------
  // Making one

  /** {@code LocalDate.ofEpochDay(epochDay)} for each row. */
  public static LocalDateVector ofEpochDay(long[] epochDay) {
    return ofEpochDay(epochDay, (long[]) null);
  }

  /** As {@link #ofEpochDay(long[])}, into {@code result}. */
  public static LocalDateVector ofEpochDay(long[] epochDay, LocalDateVector result) {
    return ofEpochDay(epochDay, null, result);
  }

  /** As {@link #ofEpochDay(long[])}, where {@code valid} is the bitmap of the array. */
  public static LocalDateVector ofEpochDay(long[] epochDay, long[] valid) {
    return ofEpochDay(epochDay, valid, new LocalDateVector(epochDay.length));
  }

  /** As {@link #ofEpochDay(long[], long[])}, into {@code result}. */
  public static LocalDateVector ofEpochDay(
      long[] epochDay, long[] valid, LocalDateVector result) {
    Rows.requireValid(valid, epochDay.length);
    Rows.requireLength("result", result.length(), epochDay.length);
    check(epochDay, valid);
    Rows.copy(epochDay, result.epochDay);
    result.setValid(valid);
    return result;
  }

  /** As {@link #ofEpochDay(long[])}, of days held as ints, each of which is a date. */
  public static LocalDateVector ofEpochDay(int[] epochDay) {
    return ofEpochDay(epochDay, (long[]) null);
  }

  /** As {@link #ofEpochDay(int[])}, into {@code result}. */
  public static LocalDateVector ofEpochDay(int[] epochDay, LocalDateVector result) {
    return ofEpochDay(epochDay, null, result);
  }

  /** As {@link #ofEpochDay(int[])}, where {@code valid} is the bitmap of the array. */
  public static LocalDateVector ofEpochDay(int[] epochDay, long[] valid) {
    return ofEpochDay(epochDay, valid, new LocalDateVector(epochDay.length));
  }

  /** As {@link #ofEpochDay(int[], long[])}, into {@code result}. */
  public static LocalDateVector ofEpochDay(int[] epochDay, long[] valid, LocalDateVector result) {
    Rows.requireValid(valid, epochDay.length);
    Rows.requireLength("result", result.length(), epochDay.length);
    Loops.widen(epochDay, result.epochDay);
    result.setValid(valid);
    return result;
  }

  /**
   * {@code LocalDate.of(year, month, dayOfMonth)} for each row.
   *
   * @throws java.time.DateTimeException as {@code LocalDate.of}, for the first valid row that holds
   *     no date. A long that no int holds is a value past the end of its field
   */
  public static LocalDateVector of(long[] year, long[] month, long[] dayOfMonth) {
    return of(year, month, dayOfMonth, (long[]) null);
  }

  /** As {@link #of(long[], long[], long[])}, into {@code result}. */
  public static LocalDateVector of(
      long[] year, long[] month, long[] dayOfMonth, LocalDateVector result) {
    return of(year, month, dayOfMonth, null, result);
  }

  /**
   * As {@link #of(long[], long[], long[])}, where {@code valid} is the bitmap of the three arrays.
   */
  public static LocalDateVector of(
      long[] year, long[] month, long[] dayOfMonth, long[] valid) {
    return of(year, month, dayOfMonth, valid, new LocalDateVector(year.length));
  }

  /** As {@link #of(long[], long[], long[], long[])}, into {@code result}. */
  public static LocalDateVector of(
      long[] year, long[] month, long[] dayOfMonth, long[] valid, LocalDateVector result) {
    Rows.requireLength("month", month.length, year.length);
    Rows.requireLength("dayOfMonth", dayOfMonth.length, year.length);
    Rows.requireValid(valid, year.length);
    Rows.requireLength("result", result.length(), year.length);
    if (!FIELDS_UNCHECKED
        && refuses(year, month, dayOfMonth, valid, Rows.workspace().buffers[0])) {
      Rows.check(year.length, valid, null, i -> "year " + year[i] + ", month " + month[i]
          + ", day of month " + dayOfMonth[i], i -> requireDate(year[i], month[i], dayOfMonth[i]));
    }
    epochDays(year, month, dayOfMonth, result.epochDay);
    result.setValid(valid);
    return result;
  }

  /** Throws what {@code LocalDate.of} throws, and for a long that no int holds as for any other. */
  static void requireDate(long year, long month, long dayOfMonth) {
    LocalDate.of(ChronoField.YEAR.checkValidIntValue(year),
        ChronoField.MONTH_OF_YEAR.checkValidIntValue(month),
        ChronoField.DAY_OF_MONTH.checkValidIntValue(dayOfMonth));
  }

  /** Writes the epoch day of each row that is a date, and any long for another. */
  static void epochDays(long[] year, long[] month, long[] dayOfMonth, long[] result) {
    Rows.Workspace w = Rows.workspace();
    w.start(year, month, dayOfMonth, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.of(w.words[0], w.words[1], w.words[2], w.words[3], w.end);
    }
  }

  /** Whether {@code LocalDate.of} refuses a valid row; {@code lanes} is for one vector. */
  static boolean refuses(
      long[] year, long[] month, long[] dayOfMonth, long[] valid, long[] lanes) {
    int whole = Rows.SPECIES.loopBound(year.length);
    Loops.refused(year, month, dayOfMonth, valid, whole, lanes);
    boolean refused = false;
    for (long lane : lanes) {
      refused |= lane < 0;
    }
    for (int i = whole; i < year.length; i++) {
      refused |= Rows.isValid(valid, i) && isNoDate(year[i], month[i], dayOfMonth[i]);
    }
    return refused;
  }

  private static boolean isNoDate(long year, long month, long dayOfMonth) {
    return year < Year.MIN_VALUE || year > Year.MAX_VALUE || month < 1 || month > 12
        || dayOfMonth < 1 || dayOfMonth > Month.of((int) month).length(Year.isLeap(year));
  }

  /**
   * An object over the array itself, with no copy: what is written to one is seen in the other.
   * {@code java.time} has no such method: row {@code i} stands for {@code
   * LocalDate.ofEpochDay(epochDay[i])}.
   *
   * @throws java.time.DateTimeException if a day is past {@code LocalDate.MIN} or {@code
   *     LocalDate.MAX}. Whoever writes to the array later keeps to that: past it, the results are
   *     unspecified
   */
  public static LocalDateVector wrap(long[] epochDay) {
    return wrap(epochDay, null);
  }

  /** As {@link #wrap(long[])}, where {@code valid} is the bitmap of the array. */
  public static LocalDateVector wrap(long[] epochDay, long[] valid) {
    Rows.requireValid(valid, epochDay.length);
    check(epochDay, valid);
    return new LocalDateVector(epochDay, valid);
  }

  /** Throws what {@code LocalDate.ofEpochDay} throws for the first valid row it refuses. */
  private static void check(long[] epochDay, long[] valid) {
    Rows.Workspace w = Rows.workspace();
    Rows.range(epochDay, valid, null, w);
    if (!ENDS_UNCHECKED && (w.least < MIN_DAY || w.greatest > MAX_DAY)) {
      Rows.check(epochDay.length, valid, null, i -> "epoch day " + epochDay[i],
          i -> LocalDate.ofEpochDay(epochDay[i]));
    }
  }

  // ---------------------------------------------------------------------------------------------
  // The rows

  /** The number of rows, the length of the array. */
  public int length() {
    return epochDay.length;
  }

  /** {@code LocalDate.toEpochDay()} of each row, in a new array. */
  public long[] toEpochDay() {
    return epochDay.clone();
  }

  /** As {@link #toEpochDay()}, into {@code result}. */
  public long[] toEpochDay(long[] result) {
    return Rows.copy(epochDay, result);
  }

  /**
   * {@code Math.toIntExact(LocalDate.toEpochDay())} of each row, in a new array, where a row that
   * is not valid has an unspecified value.
   *
   * @throws ArithmeticException for the first valid row whose day no int holds: one before
   *     -5877641-06-23 or after 5881580-07-11
   */
  public int[] toEpochDayInt() {
    return toEpochDayInt(new int[length()]);
  }

  /** As {@link #toEpochDayInt()}, into {@code result}, which is not written to if it throws. */
  public int[] toEpochDayInt(int[] result) {
    Rows.requireLength("result", result.length, length());
    Rows.Workspace w = Rows.workspace();
    Rows.range(epochDay, valid, null, w);
    if (!INT_WRAPPED && (w.least < Integer.MIN_VALUE || w.greatest > Integer.MAX_VALUE)) {
      for (int i = 0; i < result.length; i++) {
        if (Rows.isValid(valid, i) && epochDay[i] != (int) epochDay[i]) {
          throw new ArithmeticException(
              "row " + i + ", epoch day " + epochDay[i] + ": integer overflow");
        }
      }
    }
    Loops.narrow(epochDay, result);
    return result;
  }

  /** {@code LocalDate.getYear()} of each row, in a new array. */
  public long[] getYear() {
    return getYear(new long[length()]);
  }

  /** As {@link #getYear()}, into {@code result}. */
  public long[] getYear(long[] result) {
    Rows.requireLength("result", result.length, length());
    Rows.Workspace w = Rows.workspace();
    w.start(epochDay, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.year(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** {@code LocalDate.getMonthValue()} of each row, in a new array. */
  public long[] getMonthValue() {
    return getMonthValue(new long[length()]);
  }

  /** As {@link #getMonthValue()}, into {@code result}. */
  public long[] getMonthValue(long[] result) {
    Rows.requireLength("result", result.length, length());
    Rows.Workspace w = Rows.workspace();
    w.start(epochDay, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.month(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** {@code LocalDate.getDayOfMonth()} of each row, in a new array. */
  public long[] getDayOfMonth() {
    return getDayOfMonth(new long[length()]);
  }

  /** As {@link #getDayOfMonth()}, into {@code result}. */
  public long[] getDayOfMonth(long[] result) {
    Rows.requireLength("result", result.length, length());
    Rows.Workspace w = Rows.workspace();
    w.start(epochDay, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.dayOfMonth(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** {@code LocalDate.getDayOfYear()} of each row, in a new array. */
  public long[] getDayOfYear() {
    return getDayOfYear(new long[length()]);
  }

  /** As {@link #getDayOfYear()}, into {@code result}. */
  public long[] getDayOfYear(long[] result) {
    Rows.requireLength("result", result.length, length());
    Rows.Workspace w = Rows.workspace();
    w.start(epochDay, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.dayOfYear(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** {@code LocalDate.lengthOfMonth()} of each row, in a new array. */
  public long[] lengthOfMonth() {
    return lengthOfMonth(new long[length()]);
  }

  /** As {@link #lengthOfMonth()}, into {@code result}. */
  public long[] lengthOfMonth(long[] result) {
    Rows.requireLength("result", result.length, length());
    Rows.Workspace w = Rows.workspace();
    w.start(epochDay, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.lengthOfMonth(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /**
   * {@code LocalDate.get(field)} of each row, in a new array, where a row that is not valid has an
   * unspecified value.
   *
   * <p>The fields that have a getter here and {@code DAY_OF_WEEK}, {@code QUARTER_OF_YEAR}, {@code
   * WEEK_OF_WEEK_BASED_YEAR} and {@code WEEK_BASED_YEAR} are computed on vectors, without an
   * exception. Any other field is asked of {@code java.time}, a valid row at a time from the first,
   * which makes a {@code LocalDate} for each.
   *
   * <p>A null field is refused whatever the rows are. Otherwise, with no valid row nothing is asked
   * and nothing thrown.
   *
   * @throws java.time.temporal.UnsupportedTemporalTypeException if a valid row's {@code get}
   *     throws it, as for a field of the time, and for {@code EPOCH_DAY}, which is too large for an
   *     int. Its message names the first such row
   * @throws java.time.DateTimeException likewise. What else a field of the caller's throws is
   *     thrown as it is
   */
  public long[] get(TemporalField field) {
    return get(field, new long[length()]);
  }

  /**
   * As {@link #get(TemporalField)}, into {@code result}. A call that throws may have written the
   * rows before the one that it names.
   */
  public long[] get(TemporalField field, long[] result) {
    Objects.requireNonNull(field, "field");
    Rows.requireLength("result", result.length, length());
    if (field == ChronoField.YEAR) {
      return getYear(result);
    }
    if (field == ChronoField.MONTH_OF_YEAR) {
      return getMonthValue(result);
    }
    if (field == ChronoField.DAY_OF_MONTH) {
      return getDayOfMonth(result);
    }
    if (field == ChronoField.DAY_OF_YEAR) {
      return getDayOfYear(result);
    }
    if (field == ChronoField.DAY_OF_WEEK) {
      return dayOfWeek(result);
    }
    if (field == IsoFields.QUARTER_OF_YEAR) {
      return quarterOfYear(result);
    }
    if (field == IsoFields.WEEK_OF_WEEK_BASED_YEAR) {
      return weekOfWeekBasedYear(result);
    }
    if (field == IsoFields.WEEK_BASED_YEAR) {
      return weekBasedYear(result);
    }
    return getEach(field, result);
  }

  private long[] dayOfWeek(long[] result) {
    Rows.Workspace w = Rows.workspace();
    w.start(epochDay, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.dayOfWeek(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  private long[] quarterOfYear(long[] result) {
    Rows.Workspace w = Rows.workspace();
    w.start(epochDay, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.quarterOfYear(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  private long[] weekOfWeekBasedYear(long[] result) {
    Rows.Workspace w = Rows.workspace();
    w.start(epochDay, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.weekOfWeekBasedYear(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  private long[] weekBasedYear(long[] result) {
    Rows.Workspace w = Rows.workspace();
    w.start(epochDay, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.weekBasedYear(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** The fields that no vector form computes. */
  private long[] getEach(TemporalField field, long[] result) {
    for (int i = 0; i < result.length; i++) {
      if (Rows.isValid(valid, i)) {
        try {
          result[i] = LocalDate.ofEpochDay(epochDay[i]).get(field);
        } catch (DateTimeException e) {
          throw LocalDateTimeVector.named(e, "row " + i + ", epoch day " + epochDay[i] + ": ");
        }
      }
    }
    return result;
  }

  /** Makes the valid rows those of {@code from}. */
  void setValid(long[] from) {
    valid = Rows.and(from, null, valid, length());
  }

  /** The array of the {@code toEpochDay()} of each row itself, not a copy. */
  public long[] epochDayArray() {
    return epochDay;
  }

  /** The bitmap itself, not a copy, or null when the object has none and every row is valid. */
  public long[] validArray() {
    return valid;
  }

  // ---------------------------------------------------------------------------------------------
  // The calendar sums

  /** {@code LocalDate.plusDays(days)} of each row. */
  public LocalDateVector plusDays(long days) {
    return plusDays(days, new LocalDateVector(length()));
  }

  /** As {@link #plusDays(long)}, into {@code result}. */
  public LocalDateVector plusDays(long days, LocalDateVector result) {
    if (leaves(days, 1, false, result)) {
      check(null, i -> "plus " + days + " days", i -> date(i).plusDays(days));
    }
    return addDays(days, result);
  }

  /** {@code LocalDate.plusDays(days[row])} of each row. */
  public LocalDateVector plusDays(long[] days) {
    return plusDays(days, null, new LocalDateVector(length()));
  }

  /** As {@link #plusDays(long[])}, into {@code result}. */
  public LocalDateVector plusDays(long[] days, LocalDateVector result) {
    return plusDays(days, null, result);
  }

  /** As {@link #plusDays(long[])}, where {@code valid} is the bitmap of {@code days}. */
  public LocalDateVector plusDays(long[] days, long[] valid) {
    return plusDays(days, valid, new LocalDateVector(length()));
  }

  /** As {@link #plusDays(long[], long[])}, into {@code result}. */
  public LocalDateVector plusDays(long[] days, long[] valid, LocalDateVector result) {
    if (leaves(days, valid, 1, false, result)) {
      check(valid, i -> "plus " + days[i] + " days", i -> date(i).plusDays(days[i]));
    }
    Loops.plusDays(epochDay, days, result.epochDay);
    return finish(valid, result);
  }

  /** {@code LocalDate.plusWeeks(weeks)} of each row. */
  public LocalDateVector plusWeeks(long weeks) {
    return plusWeeks(weeks, new LocalDateVector(length()));
  }

  /** As {@link #plusWeeks(long)}, into {@code result}. */
  public LocalDateVector plusWeeks(long weeks, LocalDateVector result) {
    if (leaves(weeks, DAYS_PER_WEEK, false, result)) {
      check(null, i -> "plus " + weeks + " weeks", i -> date(i).plusWeeks(weeks));
    }
    return addDays(DAYS_PER_WEEK * weeks, result);
  }

  /** {@code LocalDate.plusWeeks(weeks[row])} of each row. */
  public LocalDateVector plusWeeks(long[] weeks) {
    return plusWeeks(weeks, null, new LocalDateVector(length()));
  }

  /** As {@link #plusWeeks(long[])}, into {@code result}. */
  public LocalDateVector plusWeeks(long[] weeks, LocalDateVector result) {
    return plusWeeks(weeks, null, result);
  }

  /** As {@link #plusWeeks(long[])}, where {@code valid} is the bitmap of {@code weeks}. */
  public LocalDateVector plusWeeks(long[] weeks, long[] valid) {
    return plusWeeks(weeks, valid, new LocalDateVector(length()));
  }

  /** As {@link #plusWeeks(long[], long[])}, into {@code result}. */
  public LocalDateVector plusWeeks(long[] weeks, long[] valid, LocalDateVector result) {
    if (leaves(weeks, valid, DAYS_PER_WEEK, false, result)) {
      check(valid, i -> "plus " + weeks[i] + " weeks", i -> date(i).plusWeeks(weeks[i]));
    }
    Loops.plusWeeks(epochDay, weeks, DAYS_PER_WEEK, result.epochDay);
    return finish(valid, result);
  }

  /**
   * {@code LocalDate.plusMonths(months)} of each row. A day that the month it comes to does not
   * have becomes the last day of that month.
   */
  public LocalDateVector plusMonths(long months) {
    return plusMonths(months, new LocalDateVector(length()));
  }

  /** As {@link #plusMonths(long)}, into {@code result}. */
  public LocalDateVector plusMonths(long months, LocalDateVector result) {
    if (leaves(months, DAYS_PER_MONTH, false, result)) {
      check(null, i -> "plus " + months + " months", i -> date(i).plusMonths(months));
    }
    return addMonths(months, result);
  }

  /** {@code LocalDate.plusMonths(months[row])} of each row. */
  public LocalDateVector plusMonths(long[] months) {
    return plusMonths(months, null, new LocalDateVector(length()));
  }

  /** As {@link #plusMonths(long[])}, into {@code result}. */
  public LocalDateVector plusMonths(long[] months, LocalDateVector result) {
    return plusMonths(months, null, result);
  }

  /** As {@link #plusMonths(long[])}, where {@code valid} is the bitmap of {@code months}. */
  public LocalDateVector plusMonths(long[] months, long[] valid) {
    return plusMonths(months, valid, new LocalDateVector(length()));
  }

  /** As {@link #plusMonths(long[], long[])}, into {@code result}. */
  public LocalDateVector plusMonths(long[] months, long[] valid, LocalDateVector result) {
    if (leaves(months, valid, DAYS_PER_MONTH, false, result)) {
      check(valid, i -> "plus " + months[i] + " months", i -> date(i).plusMonths(months[i]));
    }
    Rows.Workspace w = Rows.workspace();
    w.start(epochDay, null, months, result.epochDay, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.plusMonths(w.words[0], w.words[2], w.words[3], w.end);
    }
    return finish(valid, result);
  }

  /**
   * {@code LocalDate.plusYears(years)} of each row. 29 February becomes 28 February in a year
   * without it.
   */
  public LocalDateVector plusYears(long years) {
    return plusYears(years, new LocalDateVector(length()));
  }

  /** As {@link #plusYears(long)}, into {@code result}. */
  public LocalDateVector plusYears(long years, LocalDateVector result) {
    if (leaves(years, DAYS_PER_YEAR, false, result)) {
      check(null, i -> "plus " + years + " years", i -> date(i).plusYears(years));
    }
    return addYears(years, result);
  }

  /** {@code LocalDate.plusYears(years[row])} of each row. */
  public LocalDateVector plusYears(long[] years) {
    return plusYears(years, null, new LocalDateVector(length()));
  }

  /** As {@link #plusYears(long[])}, into {@code result}. */
  public LocalDateVector plusYears(long[] years, LocalDateVector result) {
    return plusYears(years, null, result);
  }

  /** As {@link #plusYears(long[])}, where {@code valid} is the bitmap of {@code years}. */
  public LocalDateVector plusYears(long[] years, long[] valid) {
    return plusYears(years, valid, new LocalDateVector(length()));
  }

  /** As {@link #plusYears(long[], long[])}, into {@code result}. */
  public LocalDateVector plusYears(long[] years, long[] valid, LocalDateVector result) {
    if (leaves(years, valid, DAYS_PER_YEAR, false, result)) {
      check(valid, i -> "plus " + years[i] + " years", i -> date(i).plusYears(years[i]));
    }
    Rows.Workspace w = Rows.workspace();
    w.start(epochDay, null, years, result.epochDay, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.plusYears(w.words[0], w.words[2], w.words[3], w.end);
    }
    return finish(valid, result);
  }

  /** {@code LocalDate.minusDays(days)} of each row. */
  public LocalDateVector minusDays(long days) {
    return minusDays(days, new LocalDateVector(length()));
  }

  /** As {@link #minusDays(long)}, into {@code result}. */
  public LocalDateVector minusDays(long days, LocalDateVector result) {
    if (leaves(days, 1, true, result)) {
      check(null, i -> "minus " + days + " days", i -> date(i).minusDays(days));
    }
    return addDays(-days, result);
  }

  /** {@code LocalDate.minusDays(days[row])} of each row. */
  public LocalDateVector minusDays(long[] days) {
    return minusDays(days, null, new LocalDateVector(length()));
  }

  /** As {@link #minusDays(long[])}, into {@code result}. */
  public LocalDateVector minusDays(long[] days, LocalDateVector result) {
    return minusDays(days, null, result);
  }

  /** As {@link #minusDays(long[])}, where {@code valid} is the bitmap of {@code days}. */
  public LocalDateVector minusDays(long[] days, long[] valid) {
    return minusDays(days, valid, new LocalDateVector(length()));
  }

  /** As {@link #minusDays(long[], long[])}, into {@code result}. */
  public LocalDateVector minusDays(long[] days, long[] valid, LocalDateVector result) {
    if (leaves(days, valid, 1, true, result)) {
      check(valid, i -> "minus " + days[i] + " days", i -> date(i).minusDays(days[i]));
    }
    Loops.minusDays(epochDay, days, result.epochDay);
    return finish(valid, result);
  }

  /** {@code LocalDate.minusWeeks(weeks)} of each row. */
  public LocalDateVector minusWeeks(long weeks) {
    return minusWeeks(weeks, new LocalDateVector(length()));
  }

  /** As {@link #minusWeeks(long)}, into {@code result}. */
  public LocalDateVector minusWeeks(long weeks, LocalDateVector result) {
    if (leaves(weeks, DAYS_PER_WEEK, true, result)) {
      check(null, i -> "minus " + weeks + " weeks", i -> date(i).minusWeeks(weeks));
    }
    return addDays(-DAYS_PER_WEEK * weeks, result);
  }

  /** {@code LocalDate.minusWeeks(weeks[row])} of each row. */
  public LocalDateVector minusWeeks(long[] weeks) {
    return minusWeeks(weeks, null, new LocalDateVector(length()));
  }

  /** As {@link #minusWeeks(long[])}, into {@code result}. */
  public LocalDateVector minusWeeks(long[] weeks, LocalDateVector result) {
    return minusWeeks(weeks, null, result);
  }

  /** As {@link #minusWeeks(long[])}, where {@code valid} is the bitmap of {@code weeks}. */
  public LocalDateVector minusWeeks(long[] weeks, long[] valid) {
    return minusWeeks(weeks, valid, new LocalDateVector(length()));
  }

  /** As {@link #minusWeeks(long[], long[])}, into {@code result}. */
  public LocalDateVector minusWeeks(long[] weeks, long[] valid, LocalDateVector result) {
    if (leaves(weeks, valid, DAYS_PER_WEEK, true, result)) {
      check(valid, i -> "minus " + weeks[i] + " weeks", i -> date(i).minusWeeks(weeks[i]));
    }
    Loops.plusWeeks(epochDay, weeks, -DAYS_PER_WEEK, result.epochDay);
    return finish(valid, result);
  }

  /** {@code LocalDate.minusMonths(months)} of each row. */
  public LocalDateVector minusMonths(long months) {
    return minusMonths(months, new LocalDateVector(length()));
  }

  /** As {@link #minusMonths(long)}, into {@code result}. */
  public LocalDateVector minusMonths(long months, LocalDateVector result) {
    if (leaves(months, DAYS_PER_MONTH, true, result)) {
      check(null, i -> "minus " + months + " months", i -> date(i).minusMonths(months));
    }
    return addMonths(-months, result);
  }

  /** {@code LocalDate.minusMonths(months[row])} of each row. */
  public LocalDateVector minusMonths(long[] months) {
    return minusMonths(months, null, new LocalDateVector(length()));
  }

  /** As {@link #minusMonths(long[])}, into {@code result}. */
  public LocalDateVector minusMonths(long[] months, LocalDateVector result) {
    return minusMonths(months, null, result);
  }

  /** As {@link #minusMonths(long[])}, where {@code valid} is the bitmap of {@code months}. */
  public LocalDateVector minusMonths(long[] months, long[] valid) {
    return minusMonths(months, valid, new LocalDateVector(length()));
  }

  /** As {@link #minusMonths(long[], long[])}, into {@code result}. */
  public LocalDateVector minusMonths(long[] months, long[] valid, LocalDateVector result) {
    if (leaves(months, valid, DAYS_PER_MONTH, true, result)) {
      check(valid, i -> "minus " + months[i] + " months", i -> date(i).minusMonths(months[i]));
    }
    Rows.Workspace w = Rows.workspace();
    w.start(epochDay, null, months, result.epochDay, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.minusMonths(w.words[0], w.words[2], w.words[3], w.end);
    }
    return finish(valid, result);
  }

  /** {@code LocalDate.minusYears(years)} of each row. */
  public LocalDateVector minusYears(long years) {
    return minusYears(years, new LocalDateVector(length()));
  }

  /** As {@link #minusYears(long)}, into {@code result}. */
  public LocalDateVector minusYears(long years, LocalDateVector result) {
    if (leaves(years, DAYS_PER_YEAR, true, result)) {
      check(null, i -> "minus " + years + " years", i -> date(i).minusYears(years));
    }
    return addYears(-years, result);
  }

  /** {@code LocalDate.minusYears(years[row])} of each row. */
  public LocalDateVector minusYears(long[] years) {
    return minusYears(years, null, new LocalDateVector(length()));
  }

  /** As {@link #minusYears(long[])}, into {@code result}. */
  public LocalDateVector minusYears(long[] years, LocalDateVector result) {
    return minusYears(years, null, result);
  }

  /** As {@link #minusYears(long[])}, where {@code valid} is the bitmap of {@code years}. */
  public LocalDateVector minusYears(long[] years, long[] valid) {
    return minusYears(years, valid, new LocalDateVector(length()));
  }

  /** As {@link #minusYears(long[], long[])}, into {@code result}. */
  public LocalDateVector minusYears(long[] years, long[] valid, LocalDateVector result) {
    if (leaves(years, valid, DAYS_PER_YEAR, true, result)) {
      check(valid, i -> "minus " + years[i] + " years", i -> date(i).minusYears(years[i]));
    }
    Rows.Workspace w = Rows.workspace();
    w.start(epochDay, null, years, result.epochDay, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.minusYears(w.words[0], w.words[2], w.words[3], w.end);
    }
    return finish(valid, result);
  }

  // The sums of one amount that is known to leave no valid row outside.

  private LocalDateVector addDays(long days, LocalDateVector result) {
    Loops.plusDays(epochDay, days, result.epochDay);
    return finish(null, result);
  }

  private LocalDateVector addMonths(long months, LocalDateVector result) {
    Rows.Workspace w = Rows.workspace();
    w.start(epochDay, null, null, result.epochDay, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.plusMonths(w.words[0], months, w.words[3], w.end);
    }
    return finish(null, result);
  }

  private LocalDateVector addYears(long years, LocalDateVector result) {
    Rows.Workspace w = Rows.workspace();
    w.start(epochDay, null, null, result.epochDay, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.plusYears(w.words[0], years, w.words[3], w.end);
    }
    return finish(null, result);
  }

  /**
   * Whether an amount, for which {@code unit} is the most days of one, may take a valid row past an
   * end. So amounts far below that are checked a row at a time only beside the ends.
   */
  private boolean leaves(long amount, long unit, boolean minus, LocalDateVector result) {
    Rows.requireLength("result", result.length(), length());
    Rows.Workspace w = Rows.workspace();
    Rows.range(epochDay, valid, null, w);
    return leaves(w.least, w.greatest, amount, amount, unit, minus);
  }

  /** As the other, for an amount for each row, of which {@code amountValid} is the bitmap. */
  private boolean leaves(long[] amount, long[] amountValid, long unit, boolean minus,
      LocalDateVector result) {
    Rows.requireLength("the amount", amount.length, length());
    Rows.requireValid(amountValid, length());
    Rows.requireLength("result", result.length(), length());
    Rows.Workspace w = Rows.workspace();
    Rows.range(epochDay, valid, amountValid, w);
    long least = w.least;
    long greatest = w.greatest;
    Rows.range(amount, valid, amountValid, w);
    return leaves(least, greatest, w.least, w.greatest, unit, minus);
  }

  /**
   * Nothing here overflows: no amount is negated or multiplied, and a valid day is in range. An
   * amount that overflows in a loop below is of a row that is not valid.
   */
  private static boolean leaves(long least, long greatest, long leastAmount, long greatestAmount,
      long unit, boolean minus) {
    if (least > greatest) {
      return false; // no row is valid
    }
    long below = (least - MIN_DAY) / unit;
    long above = (MAX_DAY - greatest) / unit;
    return minus && !ROOM_SWAPPED ? greatestAmount > below || leastAmount < -above
        : greatestAmount > above || leastAmount < -below;
  }

  private void check(long[] amountValid, IntFunction<String> sum, IntConsumer scalar) {
    Rows.check(length(), valid, amountValid,
        i -> "epoch day " + epochDay[i] + ", " + sum.apply(i), scalar);
  }

  private LocalDate date(int row) {
    return LocalDate.ofEpochDay(epochDay[row]);
  }

  /** The rows that a sum has: those of this object and of the amounts. */
  private LocalDateVector finish(long[] amountValid, LocalDateVector result) {
    result.valid = Rows.and(valid, amountValid, result.valid, length());
    return result;
  }

  // ---------------------------------------------------------------------------------------------
  // The units until an end

  /**
   * {@code LocalDate.until(end, unit)} of each row and the same row of {@code end}, in a new array:
   * the whole units between the two, below zero where the end is before. The unit is one of {@code
   * ChronoUnit}'s, {@code DAYS} to {@code ERAS}. A row that is not valid in both has an unspecified
   * value.
   *
   * @throws java.time.temporal.UnsupportedTemporalTypeException for a unit of the time and for
   *     {@code FOREVER}, if a row is valid in both
   */
  public long[] until(LocalDateVector end, ChronoUnit unit) {
    return until(end, unit, new long[length()]);
  }

  /**
   * As {@link #until(LocalDateVector, ChronoUnit)}, into {@code result}, which is not written to if
   * it throws.
   */
  public long[] until(LocalDateVector end, ChronoUnit unit, long[] result) {
    Objects.requireNonNull(unit, "unit");
    Rows.requireLength("end", end.length(), length());
    Rows.requireLength("result", result.length, length());
    if (!unit.isDateBased() && !UNIT_UNCHECKED) {
      refuse(end, unit);
      return result;
    }
    switch (unit) {
      case DAYS, WEEKS -> Loops.daysUntil(epochDay, end.epochDay, result);
      case ERAS -> Loops.erasUntil(epochDay, end.epochDay, result);
      default -> monthsUntil(end, result);
    }
    // And then, in the result, the units that are quotients of these.
    switch (unit) {
      case WEEKS -> CalendarUntil.quotients(result, 7);
      case YEARS -> CalendarUntil.quotients(result, 12);
      case DECADES -> CalendarUntil.quotients(result, 120);
      case CENTURIES -> CalendarUntil.quotients(result, 1200);
      case MILLENNIA -> CalendarUntil.quotients(result, 12_000);
      default -> { }
    }
    return result;
  }

  private void monthsUntil(LocalDateVector end, long[] result) {
    Rows.Workspace w = Rows.workspace();
    w.start(epochDay, null, end.epochDay, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.monthsUntil(w.words[0], w.words[2], w.words[3], w.end);
    }
  }

  /** Throws what {@code java.time} does for the unit, at the first row that both have. */
  private void refuse(LocalDateVector end, ChronoUnit unit) {
    for (int i = 0; i < length(); i++) {
      if (Rows.isValid(valid, i) && Rows.isValid(end.valid, i)) {
        try {
          date(i).until(end.date(i), unit);
        } catch (DateTimeException e) {
          throw LocalDateTimeVector.named(e, "row " + i + ", " + unit + ": ");
        }
      }
    }
  }

  // ---------------------------------------------------------------------------------------------
  // To local times

  /** {@code LocalDate.atStartOfDay()} of each row: the local time at midnight. */
  public LocalDateTimeVector atStartOfDay() {
    return atStartOfDay(new LocalDateTimeVector(length()));
  }

  /** As {@link #atStartOfDay()}, into {@code result}. */
  public LocalDateTimeVector atStartOfDay(LocalDateTimeVector result) {
    Rows.requireLength("result", result.length(), length());
    long[] second = result.secondArray();
    for (int i = 0; i < second.length; i++) {
      second[i] = epochDay[i] * SECONDS_PER_DAY;
    }
    if (!NANO_KEPT) {
      Arrays.fill(result.nanoArray(), 0);
    }
    result.setValid(valid);
    return result;
  }

  // ---------------------------------------------------------------------------------------------
  // The loops

  /** A method for each field, so that no loop chooses a field a vector. */
  @SuppressWarnings("serial")
  private static final class Loops extends NotInlined {

    // The next two are plain loops, which C2 may make vectors of and which can put nothing on the
    // heap. LocalDateOfBenchmark has the same with the Vector API beside them.

    static void widen(int[] epochDay, long[] result) {
      for (int i = 0; i < epochDay.length; i++) {
        result[i] = epochDay[i];
      }
    }

    static void narrow(long[] epochDay, int[] result) {
      for (int i = 0; i < epochDay.length; i++) {
        result[i] = (int) epochDay[i];
      }
    }

    /** Leaves a negative lane where a valid row of that lane is no date. */
    static void refused(long[] year, long[] month, long[] dayOfMonth, long[] valid, int whole,
        long[] lanes) {
      LongVector refused = LongVector.zero(Rows.SPECIES);
      LongVector toSign = LongVector.fromArray(Rows.SPECIES, Rows.TO_SIGN, 0);
      for (int i = 0; i < whole; i += Rows.LANES) {
        // The bit of each row is the sign of its lane, which is all that is read in the end.
        LongVector on = LongVector
            .broadcast(Rows.SPECIES, valid == null ? -1 : valid[i >>> 6] >>> i)
            .lanewise(VectorOperators.LSHL, toSign);
        refused = DateOf.refused(LongVector.fromArray(Rows.SPECIES, year, i),
            LongVector.fromArray(Rows.SPECIES, month, i),
            LongVector.fromArray(Rows.SPECIES, dayOfMonth, i)).and(on).or(refused);
      }
      refused.intoArray(lanes, 0);
    }

    static void of(long[] year, long[] month, long[] dayOfMonth, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        DateOf.epochDay(LongVector.fromArray(Rows.SPECIES, year, i),
            LongVector.fromArray(Rows.SPECIES, month, i),
            LongVector.fromArray(Rows.SPECIES, dayOfMonth, i)).intoArray(result, i);
      }
    }

    static void year(long[] epochDay, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        CalendarFields.year(LongVector.fromArray(Rows.SPECIES, epochDay, i)).intoArray(result, i);
      }
    }

    static void month(long[] epochDay, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        CalendarFields.month(LongVector.fromArray(Rows.SPECIES, epochDay, i)).intoArray(result, i);
      }
    }

    static void dayOfMonth(long[] epochDay, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        CalendarFields.dayOfMonth(LongVector.fromArray(Rows.SPECIES, epochDay, i))
            .intoArray(result, i);
      }
    }

    static void dayOfYear(long[] epochDay, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        CalendarFields.dayOfYear(LongVector.fromArray(Rows.SPECIES, epochDay, i))
            .intoArray(result, i);
      }
    }

    static void lengthOfMonth(long[] epochDay, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        CalendarFields.lengthOfMonth(LongVector.fromArray(Rows.SPECIES, epochDay, i))
            .intoArray(result, i);
      }
    }

    static void dayOfWeek(long[] epochDay, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        CalendarFields.dayOfWeek(LongVector.fromArray(Rows.SPECIES, epochDay, i))
            .intoArray(result, i);
      }
    }

    static void quarterOfYear(long[] epochDay, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        CalendarFields.quarterOfYear(LongVector.fromArray(Rows.SPECIES, epochDay, i))
            .intoArray(result, i);
      }
    }

    static void weekOfWeekBasedYear(long[] epochDay, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        CalendarFields.weekOfWeekBasedYear(LongVector.fromArray(Rows.SPECIES, epochDay, i))
            .intoArray(result, i);
      }
    }

    static void weekBasedYear(long[] epochDay, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        CalendarFields.weekBasedYear(LongVector.fromArray(Rows.SPECIES, epochDay, i))
            .intoArray(result, i);
      }
    }

    // The sums of days and weeks are plain loops too: one addition, and for weeks a product.

    static void plusDays(long[] epochDay, long days, long[] result) {
      for (int i = 0; i < epochDay.length; i++) {
        result[i] = epochDay[i] + days;
      }
    }

    static void plusDays(long[] epochDay, long[] days, long[] result) {
      for (int i = 0; i < epochDay.length; i++) {
        result[i] = epochDay[i] + days[i];
      }
    }

    static void minusDays(long[] epochDay, long[] days, long[] result) {
      for (int i = 0; i < epochDay.length; i++) {
        result[i] = epochDay[i] - days[i];
      }
    }

    /** {@code daysPerWeek} is below 0 for a difference. */
    static void plusWeeks(long[] epochDay, long[] weeks, long daysPerWeek, long[] result) {
      for (int i = 0; i < epochDay.length; i++) {
        result[i] = epochDay[i] + daysPerWeek * weeks[i];
      }
    }

    static void plusMonths(long[] epochDay, long months, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        LongVector day = LongVector.fromArray(Rows.SPECIES, epochDay, i);
        day.add(CalendarSums.months(day, LongVector.broadcast(Rows.SPECIES, months)))
            .intoArray(result, i);
      }
    }

    static void plusMonths(long[] epochDay, long[] months, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        LongVector day = LongVector.fromArray(Rows.SPECIES, epochDay, i);
        day.add(CalendarSums.months(day, LongVector.fromArray(Rows.SPECIES, months, i)))
            .intoArray(result, i);
      }
    }

    static void minusMonths(long[] epochDay, long[] months, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        LongVector day = LongVector.fromArray(Rows.SPECIES, epochDay, i);
        day.add(CalendarSums.months(day, LongVector.fromArray(Rows.SPECIES, months, i).neg()))
            .intoArray(result, i);
      }
    }

    static void plusYears(long[] epochDay, long years, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        LongVector day = LongVector.fromArray(Rows.SPECIES, epochDay, i);
        day.add(CalendarSums.years(day, LongVector.broadcast(Rows.SPECIES, years)))
            .intoArray(result, i);
      }
    }

    static void plusYears(long[] epochDay, long[] years, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        LongVector day = LongVector.fromArray(Rows.SPECIES, epochDay, i);
        day.add(CalendarSums.years(day, LongVector.fromArray(Rows.SPECIES, years, i)))
            .intoArray(result, i);
      }
    }

    static void minusYears(long[] epochDay, long[] years, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        LongVector day = LongVector.fromArray(Rows.SPECIES, epochDay, i);
        day.add(CalendarSums.years(day, LongVector.fromArray(Rows.SPECIES, years, i).neg()))
            .intoArray(result, i);
      }
    }

    static void daysUntil(long[] epochDay, long[] end, long[] result) {
      for (int i = 0; i < epochDay.length; i++) {
        result[i] = end[i] - epochDay[i];
      }
    }

    /** The sign is -1 for a day before the year 1, else 0. */
    static void erasUntil(long[] epochDay, long[] end, long[] result) {
      for (int i = 0; i < epochDay.length; i++) {
        result[i] = (end[i] - YEAR_1 >> 63) - (epochDay[i] - YEAR_1 >> 63);
      }
    }

    /** A day is a whole count of itself, so nothing is left of it that {@code months} would see. */
    static void monthsUntil(long[] epochDay, long[] end, long[] result, int rows) {
      for (int i = 0; i < rows; i += Rows.LANES) {
        CalendarUntil.months(LongVector.fromArray(Rows.SPECIES, epochDay, i),
            LongVector.fromArray(Rows.SPECIES, end, i), 0, 0, 1.0, 1).intoArray(result, i);
      }
    }
  }
}

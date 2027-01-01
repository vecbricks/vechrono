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
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalField;
import java.util.Arrays;
import java.util.Objects;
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
 * for their fields, or to take them to local times and back.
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

  private static final long MIN_DAY = LocalDate.MIN.toEpochDay();
  private static final long MAX_DAY = LocalDate.MAX.toEpochDay();
  private static final long SECONDS_PER_DAY = 86_400;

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
  }
}

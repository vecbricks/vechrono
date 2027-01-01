/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.LocalDate;
import java.util.Arrays;

/**
 * An array of {@code LocalDate}s: for each row the days since 1970-01-01, {@code
 * LocalDate.toEpochDay()}, and a bitmap of the rows that are valid. A method does to each valid row
 * what the {@code LocalDate} method of its name does. See the package page for
 * {@linkplain io.github.vecbricks.vechrono##values nulls},
 * {@linkplain io.github.vecbricks.vechrono##results results} and
 * {@linkplain io.github.vecbricks.vechrono##errors errors}.
 *
 * <p><b>Use it</b> for many dates that you hold as counts of days, to take them to local times and
 * back. {@code atStartOfDay()} has their fields, such as {@code getYear}.
 *
 * <p>The days are longs, since an int does not hold every {@code LocalDate}: its days end in the
 * year 5,881,580. Copy days that you hold as ints, as Spark and Arrow do, into a {@code long[]}
 * first.
 *
 * <p>The start of each day in a zone is {@code atStartOfDay().atZone(zone)}. {@code
 * LocalDate.atStartOfDay(zone)} gives another time where a gap starts before midnight and ends
 * after it.
 *
 * {@snippet :
 * long[] epochDay = {0L, 19_675L};  // 1970-01-01 and 2023-11-14
 * LocalDateVector dates = LocalDateVector.ofEpochDay(epochDay);
 * long[] midnight = dates.atStartOfDay().toEpochSecond(ZoneOffset.UTC);
 * long[] back = dates.atStartOfDay().toLocalDate().toEpochDay();
 * }
 */
public final class LocalDateVector {

  private static final boolean ENDS_UNCHECKED = Faults.is("date.endsUnchecked");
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
}

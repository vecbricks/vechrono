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
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalField;
import java.time.temporal.UnsupportedTemporalTypeException;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.Objects;
import java.util.function.IntToLongFunction;
import jdk.incubator.vector.LongVector;

/**
 * An array of {@code LocalDateTime}s: for each row the seconds since the epoch of the local time as
 * if it were at UTC, {@code LocalDateTime.toEpochSecond(ZoneOffset.UTC)}, and the nanosecond of the
 * second, and a bitmap of the rows that are valid. A method does to each valid row what the
 * {@code LocalDateTime} method of its name does. An offset is a {@code ZoneOffset}, or an array of
 * seconds, each from 18 hours before UTC to 18 after. See the package page for
 * {@linkplain io.github.vecbricks.vechrono##values nulls},
 * {@linkplain io.github.vecbricks.vechrono##results results} and
 * {@linkplain io.github.vecbricks.vechrono##errors errors}.
 *
 * <p><b>Use it</b> for many local times, or instants to be shown in a zone, that you hold as longs:
 * for their fields, to truncate them, or to convert them.
 *
 * <p>For local times held as microseconds or milliseconds since 1970-01-01T00:00, {@link
 * InstantVector#ofEpochMicros(long[])} or {@code ofEpochMilli} splits them, and {@link #wrap} takes
 * its {@code secondArray()}, {@code nanoArray()} and {@code validArray()}. On the way back, {@code
 * atZone(zone).toInstant().toEpochMicros()} gives the instants, such as the start of each day after
 * {@code truncatedTo(ChronoUnit.DAYS)}. The local times themselves as microseconds are {@code
 * InstantVector.wrap(secondArray(), nanoArray(), validArray()).toEpochMicros()}.
 *
 * <p><b>Do not use it</b> to read fields of {@code LocalDateTime} objects that the program holds
 * already. Such an object keeps its year, month and day, and reading these three from it is faster
 * than {@code getYear}, {@code getMonthValue} and {@code getDayOfMonth} here. For the hour, minute
 * and second it depends on the CPU: with 512-bit vectors, and on the measured AVX-512 CPU at 256
 * bits, these getters are as fast or faster; with AVX2 the two are about equal, or the objects are
 * faster; with 128-bit vectors, and in short arrays, the objects are as fast or faster. The day of
 * the year and the week are computed by the object too, and there this class is faster. For {@link
 * #truncatedTo}, a plain loop over your own longs is faster to a minute with 128-bit vectors and with
 * AVX2, most of all in short arrays, and to every unit in short arrays with 128-bit vectors.
 *
 * <p id="speed-instants"><b>Speed of {@code ofInstant}</b> and of {@link InstantVector#atZone}, by
 * the offset changes between the least and the greatest instant of the array:
 * <ul>
 * <li>up to 8: each instant is compared with the changes in the range. This is fast, and fastest
 *     over a few changes.
 * <li>more, all from 1900 and before 2100 (UTC): a table of the zone, whose cost does not depend
 *     on the number of changes. It is slower than the comparisons over a year or less. With 128-bit
 *     vectors it can be faster than 8 comparisons.
 * <li>more, and some instants in those years and some outside: each one outside costs a search of
 *     its own and the others take the steps or the table. An array of under 32 rows is searched
 *     whole.
 * <li>more, and all outside those years: a search for each row. So does a zone with no table,
 *     which two changes within six days of each other can cause.
 * </ul>
 *
 * <p id="speed-local"><b>Speed of {@code atZone} and of {@link ZonedDateTimeVector#ofLocal}</b>,
 * by the offset changes between the least and the greatest local time of the array:
 * <ul>
 * <li>up to 8: each local time is compared with the changes in the range, as for {@code ofInstant}.
 * <li>more, all from 1900 and before 2100: a second table of the zone, whose cost does not depend
 *     on the number of changes. The first such call for a zone makes it, about 190 kB that stay as
 *     long as the zone is kept.
 * <li>more, and some local times in those years and some outside: each one outside costs a search
 *     of its own and the others take the table.
 * <li>more, and all outside those years: a search for each row. So does a zone with no such table,
 *     which two changes within six days of each other can cause.
 * </ul>
 *
 * <p>The measurements are on the <a
 * href="https://github.com/vecbricks/vechrono/blob/main/bench/results/README.md">results page</a>.
 *
 * {@snippet :
 * ZoneId zone = ZoneId.of("Europe/Paris");
 * long[] second = {0L, 1_700_000_000L};  // local times, as if at UTC
 * long[] nano = {0L, 500L};
 * LocalDateTimeVector local = LocalDateTimeVector.wrap(second, nano);
 * long[] year = local.getYear();
 * long[] epochSecond = local.atZone(zone).toEpochSecond();
 * }
 */
public final class LocalDateTimeVector {

  private static final boolean OFFSET_ADDED = Faults.is("local.offsetAdded");
  private static final boolean ENDS_UNCHECKED = Faults.is("local.endsUnchecked");

  private static final long MIN_SECOND = LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC);
  private static final long MAX_SECOND = LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC);
  /** The days of a year, and one for the offset. */
  static final long LAST_YEAR = 367 * 86_400L;
  private static final int MOST_OFFSET = ZoneOffset.MAX.getTotalSeconds();

  private final long[] second;
  private final long[] nano;

  /** Null until the object has a row that is not valid, unless it was made over a bitmap. */
  private long[] valid;

  private LocalDateTimeVector(long[] second, long[] nano, long[] valid) {
    this.second = second;
    this.nano = nano;
    this.valid = valid;
  }

  LocalDateTimeVector(int length) {
    this(new long[length], new long[length], null);
  }

  // ---------------------------------------------------------------------------------------------
  // Making one

  /** {@code LocalDateTime.ofEpochSecond(epochSecond, nanoOfSecond, offset)} for each row. */
  public static LocalDateTimeVector ofEpochSecond(
      long[] epochSecond, long[] nanoOfSecond, ZoneOffset offset) {
    return ofEpochSecond(epochSecond, nanoOfSecond, offset, (long[]) null);
  }

  /** As {@link #ofEpochSecond(long[], long[], ZoneOffset)}, into {@code result}. */
  public static LocalDateTimeVector ofEpochSecond(
      long[] epochSecond, long[] nanoOfSecond, ZoneOffset offset, LocalDateTimeVector result) {
    return ofEpochSecond(epochSecond, nanoOfSecond, offset, null, result);
  }

  /**
   * As {@link #ofEpochSecond(long[], long[], ZoneOffset)}, where {@code valid} is the bitmap of the
   * arrays.
   */
  public static LocalDateTimeVector ofEpochSecond(
      long[] epochSecond, long[] nanoOfSecond, ZoneOffset offset, long[] valid) {
    return ofEpochSecond(epochSecond, nanoOfSecond, offset, valid,
        new LocalDateTimeVector(epochSecond.length));
  }

  /**
   * As {@link #ofEpochSecond(long[], long[], ZoneOffset, long[])}, into {@code result}.
   */
  public static LocalDateTimeVector ofEpochSecond(long[] epochSecond, long[] nanoOfSecond,
      ZoneOffset offset, long[] valid, LocalDateTimeVector result) {
    int length = require(epochSecond, nanoOfSecond, valid, result);
    long seconds = offset.getTotalSeconds();
    if (refuses(epochSecond, nanoOfSecond, valid)) {
      check(epochSecond, nanoOfSecond, i -> seconds, valid);
    }
    for (int i = 0; i < length; i++) {
      result.second[i] = epochSecond[i] + seconds;
    }
    return result.finish(nanoOfSecond, valid);
  }

  /** {@code LocalDateTime.ofEpochSecond} for each row, with an offset of its own. */
  public static LocalDateTimeVector ofEpochSecond(
      long[] epochSecond, long[] nanoOfSecond, long[] offset) {
    return ofEpochSecond(epochSecond, nanoOfSecond, offset, (long[]) null);
  }

  /** As {@link #ofEpochSecond(long[], long[], long[])}, into {@code result}. */
  public static LocalDateTimeVector ofEpochSecond(
      long[] epochSecond, long[] nanoOfSecond, long[] offset, LocalDateTimeVector result) {
    return ofEpochSecond(epochSecond, nanoOfSecond, offset, null, result);
  }

  /**
   * As {@link #ofEpochSecond(long[], long[], long[])}, where {@code valid} is the bitmap of the
   * arrays.
   */
  public static LocalDateTimeVector ofEpochSecond(
      long[] epochSecond, long[] nanoOfSecond, long[] offset, long[] valid) {
    return ofEpochSecond(epochSecond, nanoOfSecond, offset, valid,
        new LocalDateTimeVector(epochSecond.length));
  }

  /**
   * As {@link #ofEpochSecond(long[], long[], long[], long[])}, into {@code result}.
   */
  public static LocalDateTimeVector ofEpochSecond(long[] epochSecond, long[] nanoOfSecond,
      long[] offset, long[] valid, LocalDateTimeVector result) {
    int length = require(epochSecond, nanoOfSecond, valid, result);
    Rows.requireLength("offset", offset.length, length);
    if (offsetOutside(offset, valid, null) || refuses(epochSecond, nanoOfSecond, valid)) {
      check(epochSecond, nanoOfSecond, i -> offset[i], valid);
    }
    for (int i = 0; i < length; i++) {
      result.second[i] = epochSecond[i] + offset[i];
    }
    return result.finish(nanoOfSecond, valid);
  }

  /**
   * {@code LocalDateTime.ofInstant(instant, zone)} for each row. A call is slower where the
   * instants of the array span more than 8 changes of the offset: see {@linkplain
   * LocalDateTimeVector##speed-instants speed}.
   */
  public static LocalDateTimeVector ofInstant(InstantVector instant, ZoneId zone) {
    return ofInstant(instant, zone, new LocalDateTimeVector(instant.length()));
  }

  /** As {@link #ofInstant(InstantVector, ZoneId)}, into {@code result}. */
  public static LocalDateTimeVector ofInstant(
      InstantVector instant, ZoneId zone, LocalDateTimeVector result) {
    return ofInstant(instant, zone.getRules(), result);
  }

  /** For the tests, since no {@code ZoneId} has rules of the caller's making. */
  static LocalDateTimeVector ofInstant(
      InstantVector instant, ZoneRules rules, LocalDateTimeVector result) {
    Rows.requireLength("result", result.length(), instant.length());
    toLocal(instant, rules, result.second, result.nano);
    result.setValid(instant.validArray());
    return result;
  }

  /**
   * Writes the words of {@code LocalDateTime.ofInstant} for each valid row of {@code instant}.
   *
   * @throws java.time.DateTimeException before it writes, if a valid row's local time is past
   *     {@code LocalDateTime.MIN} or {@code LocalDateTime.MAX}
   */
  static void toLocal(InstantVector instant, ZoneRules rules, long[] toSecond, long[] toNano) {
    long[] second = instant.secondArray();
    long[] nano = instant.nanoArray();
    long[] valid = instant.validArray();
    Rows.Workspace w = Rows.workspace();
    Rows.range(second, valid, null, w);
    if (w.least <= w.greatest) {
      if (within(w, LAST_YEAR)) {
        Rows.check(second.length, valid, null, i -> second[i] + " s and " + nano[i] + " ns",
            i -> LocalDateTime.ofEpochSecond(
                second[i], (int) nano[i], rules.getOffset(Instant.ofEpochSecond(second[i]))));
      }
      w.offsets.choose(rules, w.least, w.greatest);
      w.offsets.toLocal(second, nano, valid, toSecond, toNano, w);
    }
  }

  /**
   * An object over the arrays themselves, with no copy: what is written to one is seen in the
   * other. The seconds are those of the local time as if it were at UTC. {@code java.time} has no
   * such method: row {@code i} stands for {@code LocalDateTime.ofEpochSecond(second[i], (int)
   * nano[i], ZoneOffset.UTC)}.
   *
   * @throws java.time.DateTimeException if a nanosecond is not from 0 to 999,999,999, or the
   *     seconds are past {@code LocalDateTime.MIN} or {@code LocalDateTime.MAX}. Whoever writes to
   *     the arrays later keeps to that: past it, the results are unspecified
   */
  public static LocalDateTimeVector wrap(long[] second, long[] nano) {
    return wrap(second, nano, null);
  }

  /** As {@link #wrap(long[], long[])}, where {@code valid} is the bitmap of both. */
  public static LocalDateTimeVector wrap(long[] second, long[] nano, long[] valid) {
    Rows.requireLength("nano", nano.length, second.length);
    Rows.requireValid(valid, second.length);
    if (refuses(second, nano, valid)) {
      check(second, nano, i -> 0, valid);
    }
    return new LocalDateTimeVector(second, nano, valid);
  }

  // ---------------------------------------------------------------------------------------------
  // The rows

  /** The number of rows, the length of the arrays. */
  public int length() {
    return second.length;
  }

  /** {@code LocalDateTime.getYear()} of each row, in a new array. */
  public long[] getYear() {
    return getYear(new long[length()]);
  }

  /** As {@link #getYear()}, into {@code result}. */
  public long[] getYear(long[] result) {
    Rows.requireLength("result", result.length, length());
    Rows.Workspace w = Rows.workspace();
    w.start(second, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.year(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** {@code LocalDateTime.getMonthValue()} of each row, in a new array. */
  public long[] getMonthValue() {
    return getMonthValue(new long[length()]);
  }

  /** As {@link #getMonthValue()}, into {@code result}. */
  public long[] getMonthValue(long[] result) {
    Rows.requireLength("result", result.length, length());
    Rows.Workspace w = Rows.workspace();
    w.start(second, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.month(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** {@code LocalDateTime.getDayOfMonth()} of each row, in a new array. */
  public long[] getDayOfMonth() {
    return getDayOfMonth(new long[length()]);
  }

  /** As {@link #getDayOfMonth()}, into {@code result}. */
  public long[] getDayOfMonth(long[] result) {
    Rows.requireLength("result", result.length, length());
    Rows.Workspace w = Rows.workspace();
    w.start(second, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.dayOfMonth(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** {@code LocalDateTime.getDayOfYear()} of each row, in a new array. */
  public long[] getDayOfYear() {
    return getDayOfYear(new long[length()]);
  }

  /** As {@link #getDayOfYear()}, into {@code result}. */
  public long[] getDayOfYear(long[] result) {
    Rows.requireLength("result", result.length, length());
    Rows.Workspace w = Rows.workspace();
    w.start(second, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.dayOfYear(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** {@code LocalDateTime.getHour()} of each row, in a new array. */
  public long[] getHour() {
    return getHour(new long[length()]);
  }

  /** As {@link #getHour()}, into {@code result}. */
  public long[] getHour(long[] result) {
    Rows.requireLength("result", result.length, length());
    Rows.Workspace w = Rows.workspace();
    w.start(second, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.hour(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** {@code LocalDateTime.getMinute()} of each row, in a new array. */
  public long[] getMinute() {
    return getMinute(new long[length()]);
  }

  /** As {@link #getMinute()}, into {@code result}. */
  public long[] getMinute(long[] result) {
    Rows.requireLength("result", result.length, length());
    Rows.Workspace w = Rows.workspace();
    w.start(second, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.minute(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** {@code LocalDateTime.getSecond()} of each row, in a new array. */
  public long[] getSecond() {
    return getSecond(new long[length()]);
  }

  /** As {@link #getSecond()}, into {@code result}. */
  public long[] getSecond(long[] result) {
    Rows.requireLength("result", result.length, length());
    Rows.Workspace w = Rows.workspace();
    w.start(second, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.second(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** {@code LocalDateTime.getNano()} of each row, in a new array. */
  public long[] getNano() {
    return nano.clone();
  }

  /** As {@link #getNano()}, into {@code result}. */
  public long[] getNano(long[] result) {
    return Rows.copy(nano, result);
  }

  /**
   * {@code LocalDateTime.get(field)} of each row, in a new array, where a row that is not valid
   * has an unspecified value.
   *
   * <p>The fields that have a getter here and {@code DAY_OF_WEEK}, {@code QUARTER_OF_YEAR}, {@code
   * WEEK_OF_WEEK_BASED_YEAR} and {@code WEEK_BASED_YEAR} are computed on vectors, without an
   * exception. Any other field is asked of {@code java.time}, a valid row at a time from the first,
   * which makes a {@code LocalDateTime} for each.
   *
   * <p>A null field is refused whatever the rows are. Otherwise, with no valid row nothing is asked
   * and nothing thrown.
   *
   * @throws java.time.temporal.UnsupportedTemporalTypeException if a valid row's {@code get}
   *     throws it, as for {@code EPOCH_DAY}, which is too large for an int. Its message names the
   *     first such row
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
    if (field == ChronoField.HOUR_OF_DAY) {
      return getHour(result);
    }
    if (field == ChronoField.MINUTE_OF_HOUR) {
      return getMinute(result);
    }
    if (field == ChronoField.SECOND_OF_MINUTE) {
      return getSecond(result);
    }
    if (field == ChronoField.NANO_OF_SECOND) {
      return getNano(result);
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
    w.start(second, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.dayOfWeek(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  private long[] quarterOfYear(long[] result) {
    Rows.Workspace w = Rows.workspace();
    w.start(second, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.quarterOfYear(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  private long[] weekOfWeekBasedYear(long[] result) {
    Rows.Workspace w = Rows.workspace();
    w.start(second, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.weekOfWeekBasedYear(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  private long[] weekBasedYear(long[] result) {
    Rows.Workspace w = Rows.workspace();
    w.start(second, null, null, result, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.weekBasedYear(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** The fields that no vector form computes. */
  private long[] getEach(TemporalField field, long[] result) {
    for (int i = 0; i < result.length; i++) {
      if (Rows.isValid(valid, i)) {
        var local = LocalDateTime.ofEpochSecond(second[i], (int) nano[i], ZoneOffset.UTC);
        try {
          result[i] = local.get(field);
        } catch (DateTimeException e) {
          throw named(e, "row " + i + ", " + second[i] + " s and " + nano[i] + " ns: ");
        }
      }
    }
    return result;
  }

  /**
   * The exception with the row in front of its message. One of a class of the caller's own stays as
   * it is, since only its class is known to have this constructor.
   */
  static DateTimeException named(DateTimeException e, String row) {
    if (e.getClass() == UnsupportedTemporalTypeException.class) {
      var named = new UnsupportedTemporalTypeException(row + e.getMessage());
      named.initCause(e);
      return named;
    }
    return e.getClass() == DateTimeException.class
        ? new DateTimeException(row + e.getMessage(), e) : e;
  }

  /** Makes the valid rows those of {@code from}. */
  void setValid(long[] from) {
    valid = Rows.and(from, null, valid, length());
  }

  /**
   * The array of the {@code toEpochSecond(ZoneOffset.UTC)} of each row itself, not a copy.
   */
  public long[] secondArray() {
    return second;
  }

  /** The array of the {@code getNano()} of each row itself, not a copy. */
  public long[] nanoArray() {
    return nano;
  }

  /** The bitmap itself, not a copy, or null when the object has none and every row is valid. */
  public long[] validArray() {
    return valid;
  }

  // ---------------------------------------------------------------------------------------------
  // Truncating

  /**
   * {@code LocalDateTime.truncatedTo(unit)} of each row, for a unit from {@code NANOS} to
   * {@code DAYS}.
   *
   * @throws java.time.temporal.UnsupportedTemporalTypeException for another unit, if a row is valid
   */
  public LocalDateTimeVector truncatedTo(ChronoUnit unit) {
    return truncatedTo(unit, new LocalDateTimeVector(length()));
  }

  /** As {@link #truncatedTo(ChronoUnit)}, into {@code result}. */
  public LocalDateTimeVector truncatedTo(ChronoUnit unit, LocalDateTimeVector result) {
    Rows.requireLength("result", result.length(), length());
    Objects.requireNonNull(unit, "unit");
    return truncatedTo(unit, result, Form.truncatedTo(unit));
  }

  /** Into a result of the same length by one form, for the tests and the benchmarks too. */
  LocalDateTimeVector truncatedTo(ChronoUnit unit, LocalDateTimeVector result, Form form) {
    if (TruncatedTo.rows(unit, length(), valid)) {
      TruncatedTo.words(unit, second, nano, result.second, result.nano, form);
    }
    result.setValid(valid);
    return result;
  }

  // ---------------------------------------------------------------------------------------------
  // To dates

  /** {@code LocalDateTime.toLocalDate()} of each row. */
  public LocalDateVector toLocalDate() {
    return toLocalDate(new LocalDateVector(length()));
  }

  /** As {@link #toLocalDate()}, into {@code result}. */
  public LocalDateVector toLocalDate(LocalDateVector result) {
    Rows.requireLength("result", result.length(), length());
    Rows.Workspace w = Rows.workspace();
    w.start(second, null, null, result.epochDayArray(), null);
    for (boolean more = true; more; more = w.again()) {
      Loops.epochDay(w.words[0], w.words[3], w.end);
    }
    result.setValid(valid);
    return result;
  }

  // ---------------------------------------------------------------------------------------------
  // To the seconds since the epoch

  /** {@code LocalDateTime.toEpochSecond(offset)} of each row, in a new array. */
  public long[] toEpochSecond(ZoneOffset offset) {
    return toEpochSecond(offset, new long[length()]);
  }

  /** As {@link #toEpochSecond(ZoneOffset)}, into {@code result}. */
  public long[] toEpochSecond(ZoneOffset offset, long[] result) {
    Rows.requireLength("result", result.length, length());
    long seconds = OFFSET_ADDED ? -offset.getTotalSeconds() : offset.getTotalSeconds();
    for (int i = 0; i < result.length; i++) {
      result[i] = second[i] - seconds;
    }
    return result;
  }

  /** {@code LocalDateTime.toEpochSecond} of each row, with an offset of its own. */
  public long[] toEpochSecond(long[] offset) {
    return toEpochSecond(offset, null, new long[length()]);
  }

  /**
   * As {@link #toEpochSecond(long[])}, into {@code result}, where {@code valid} is the bitmap of
   * {@code offset}, or null when each is valid. There is no form with two arrays, since the second
   * could be read as either.
   */
  public long[] toEpochSecond(long[] offset, long[] valid, long[] result) {
    Rows.requireLength("offset", offset.length, length());
    Rows.requireValid(valid, length());
    Rows.requireLength("result", result.length, length());
    if (offsetOutside(offset, this.valid, valid)) {
      Rows.check(length(), this.valid, valid, i -> "offset " + offset[i] + " s",
          i -> offsetOf(offset[i]));
    }
    for (int i = 0; i < result.length; i++) {
      result[i] = second[i] - offset[i];
    }
    return result;
  }

  // ---------------------------------------------------------------------------------------------
  // In a zone

  /**
   * {@code LocalDateTime.atZone(zone)} of each row. In an overlap it takes the earlier offset, and
   * a local time in a gap moves later by the gap's length.
   *
   * <p>For when a call is slow, see {@linkplain LocalDateTimeVector##speed-local speed}.
   */
  public ZonedDateTimeVector atZone(ZoneId zone) {
    return atZone(zone, new ZonedDateTimeVector(length()));
  }

  /** As {@link #atZone(ZoneId)}, into {@code result}, which takes the zone too. */
  public ZonedDateTimeVector atZone(ZoneId zone, ZonedDateTimeVector result) {
    return result.set(this, zone, zone.getRules());
  }

  /**
   * Writes the words of {@code atZone(zone)} for each valid row, or those of {@code
   * ZonedDateTime.ofLocal} if {@code preferred}, the offsets it prefers, is not null.
   *
   * @throws java.time.DateTimeException before it writes, if a gap moves a valid row past {@code
   *     LocalDateTime.MAX}, {@code java.time} cannot work out the changes of the row's year, or no
   *     {@code ZoneOffset} holds the offset that the row prefers
   */
  void atZone(ZoneRules rules, long[] preferred, long[] toSecond, long[] toNano,
      long[] toOffset) {
    atZone(second, nano, valid, rules, preferred, toSecond, toNano, toOffset);
  }

  /**
   * As {@link #atZone(ZoneRules, long[], long[], long[], long[])}, for local times that are no
   * object's, which may be in the arrays of the result.
   */
  static void atZone(long[] second, long[] nano, long[] valid, ZoneRules rules, long[] preferred,
      long[] toSecond, long[] toNano, long[] toOffset) {
    Rows.Workspace w = Rows.workspace();
    Rows.range(second, valid, null, w);
    if (w.least <= w.greatest) {
      long least = w.least;
      long greatest = w.greatest;
      // ZoneRules works out every change of a row's year, and the last year's may be past the end.
      if (within(w, LAST_YEAR) || preferred != null && offsetOutside(preferred, valid, null)) {
        Rows.check(second.length, valid, null, i -> second[i] + " s and " + nano[i] + " ns"
            + (preferred == null ? "" : ", preferred offset " + preferred[i] + " s"), i -> {
          if (preferred != null) {
            offsetOf(preferred[i]);
          }
          var local = LocalDateTime.ofEpochSecond(second[i], (int) nano[i], ZoneOffset.UTC);
          ZoneOffsetTransition change = rules.getTransition(local);
          if (change != null && change.isGap()) {
            local.plusSeconds(change.getDuration().getSeconds());
          }
        });
      }
      w.instants.choose(w.offsets.zone(rules), rules, preferred != null, least, greatest);
      if (preferred == null) {
        w.instants.atZone(second, nano, valid, toSecond, toNano, toOffset, w);
      } else {
        w.instants.ofLocal(second, nano, preferred, valid, toSecond, toNano, toOffset, w);
      }
    }
  }

  // ---------------------------------------------------------------------------------------------
  // The checks

  private static int require(
      long[] epochSecond, long[] nanoOfSecond, long[] valid, LocalDateTimeVector result) {
    int length = epochSecond.length;
    Rows.requireLength("nanoOfSecond", nanoOfSecond.length, length);
    Rows.requireValid(valid, length);
    Rows.requireLength("result", result.length(), length);
    return length;
  }

  /** Whether an offset could take a valid row past an end, or its nanosecond is out of range. */
  private static boolean refuses(long[] second, long[] nano, long[] valid) {
    Rows.Workspace w = Rows.workspace();
    Rows.range(second, valid, null, w);
    boolean near = nearAnEnd(w);
    Rows.range(nano, valid, null, w);
    return near || w.least < 0 || w.greatest > 999_999_999;
  }

  /** Whether an offset could take a second of the range that was found past an end. */
  private static boolean nearAnEnd(Rows.Workspace w) {
    return within(w, MOST_OFFSET);
  }

  /** Whether the range that was found comes nearer to an end than {@code seconds}. */
  static boolean within(Rows.Workspace w, long seconds) {
    return !ENDS_UNCHECKED
        && (w.least < MIN_SECOND + seconds || w.greatest > MAX_SECOND - seconds);
  }

  private static boolean offsetOutside(long[] offset, long[] a, long[] b) {
    Rows.Workspace w = Rows.workspace();
    Rows.range(offset, a, b, w);
    return w.least < -MOST_OFFSET || w.greatest > MOST_OFFSET;
  }

  /** An offset is made before the call that takes it, so its exception comes first in a row. */
  private static ZoneOffset offsetOf(long seconds) {
    // Any int past the range is refused as the long would be.
    return ZoneOffset.ofTotalSeconds((int) Math.clamp(seconds, -MOST_OFFSET - 1, MOST_OFFSET + 1));
  }

  private static void check(
      long[] second, long[] nano, IntToLongFunction offset, long[] valid) {
    Rows.check(second.length, valid, null,
        i -> second[i] + " s and " + nano[i] + " ns, offset " + offset.applyAsLong(i) + " s",
        i -> {
          ZoneOffset zoneOffset = offsetOf(offset.applyAsLong(i));
          LocalDateTime.ofEpochSecond(
              second[i], ChronoField.NANO_OF_SECOND.checkValidIntValue(nano[i]), zoneOffset);
        });
  }

  private LocalDateTimeVector finish(long[] nanoOfSecond, long[] from) {
    Rows.copy(nanoOfSecond, nano);
    setValid(from);
    return this;
  }

  // ---------------------------------------------------------------------------------------------
  // The loops

  /** A method for each field, so that no loop chooses a field a vector. */
  @SuppressWarnings("serial")
  static final class Loops extends NotInlined {

    static void hour(long[] second, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.getHour(LongVector.fromArray(Rows.SPECIES, second, i)).intoArray(result, i);
      }
    }

    static void minute(long[] second, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.getMinute(LongVector.fromArray(Rows.SPECIES, second, i)).intoArray(result, i);
      }
    }

    static void second(long[] second, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.getSecond(LongVector.fromArray(Rows.SPECIES, second, i)).intoArray(result, i);
      }
    }

    static void epochDay(long[] second, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.epochDay(LongVector.fromArray(Rows.SPECIES, second, i)).intoArray(result, i);
      }
    }

    static void year(long[] second, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.getYear(LongVector.fromArray(Rows.SPECIES, second, i)).intoArray(result, i);
      }
    }

    static void month(long[] second, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.getMonthValue(LongVector.fromArray(Rows.SPECIES, second, i)).intoArray(result, i);
      }
    }

    static void dayOfMonth(long[] second, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.getDayOfMonth(LongVector.fromArray(Rows.SPECIES, second, i)).intoArray(result, i);
      }
    }

    static void dayOfYear(long[] second, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.getDayOfYear(LongVector.fromArray(Rows.SPECIES, second, i)).intoArray(result, i);
      }
    }

    static void dayOfWeek(long[] second, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.dayOfWeek(LongVector.fromArray(Rows.SPECIES, second, i)).intoArray(result, i);
      }
    }

    static void quarterOfYear(long[] second, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.quarterOfYear(LongVector.fromArray(Rows.SPECIES, second, i)).intoArray(result, i);
      }
    }

    static void weekOfWeekBasedYear(long[] second, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.weekOfWeekBasedYear(LongVector.fromArray(Rows.SPECIES, second, i))
            .intoArray(result, i);
      }
    }

    static void weekBasedYear(long[] second, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.weekBasedYear(LongVector.fromArray(Rows.SPECIES, second, i)).intoArray(result, i);
      }
    }
  }
}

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
import java.time.LocalTime;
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
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntToLongFunction;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorOperators;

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
 * for their fields, to truncate them, to convert them, to add days, weeks, months or years, or to
 * count the units from one to another.
 * {@link #of(long[], long[], long[], long[], long[], long[], long[]) of} makes them from years,
 * months, days and the clock's fields.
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
  private static final boolean ROOM_SWAPPED = Faults.is("local.sumRoomSwapped");
  private static final boolean COUNT_UNCHECKED = Faults.is("local.countUnchecked");
  private static final long DAYS_PER_WEEK = Faults.is("local.weekShort") ? 6 : 7;
  private static final boolean TIME_UNCHECKED = Faults.is("local.timeUnchecked");
  private static final int MOST_HOUR = Faults.is("local.hour24") ? 24 : 23;
  private static final int MINUTE = Faults.is("local.minuteAsHour") ? 3600 : 60;

  private static final long MIN_SECOND = LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC);
  private static final long MAX_SECOND = LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC);
  /** The days of a year, and one for the offset. */
  static final long LAST_YEAR = 367 * 86_400L;
  private static final int MOST_OFFSET = ZoneOffset.MAX.getTotalSeconds();

  /** The most that one of a calendar unit moves a local time. */
  private static final long SECONDS_PER_DAY = 86_400;
  private static final long SECONDS_PER_WEEK = 7 * SECONDS_PER_DAY;
  private static final long SECONDS_PER_MONTH = 31 * SECONDS_PER_DAY;
  private static final long SECONDS_PER_YEAR = 366 * SECONDS_PER_DAY;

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

  /**
   * {@code LocalDateTime.of(year, month, dayOfMonth, hour, minute, second, nanoOfSecond)} for each
   * row.
   *
   * @throws java.time.DateTimeException as {@code LocalDateTime.of}, for the first valid row that
   *     holds no date or no time. A long that no int holds is a value past the end of its field
   */
  public static LocalDateTimeVector of(long[] year, long[] month, long[] dayOfMonth, long[] hour,
      long[] minute, long[] second, long[] nanoOfSecond) {
    return of(year, month, dayOfMonth, hour, minute, second, nanoOfSecond, (long[]) null);
  }

  /**
   * As {@link #of(long[], long[], long[], long[], long[], long[], long[])}, into {@code result}.
   */
  public static LocalDateTimeVector of(long[] year, long[] month, long[] dayOfMonth, long[] hour,
      long[] minute, long[] second, long[] nanoOfSecond, LocalDateTimeVector result) {
    return of(year, month, dayOfMonth, hour, minute, second, nanoOfSecond, null, result);
  }

  /**
   * As {@link #of(long[], long[], long[], long[], long[], long[], long[])}, where {@code valid} is
   * the bitmap of the seven arrays.
   */
  public static LocalDateTimeVector of(long[] year, long[] month, long[] dayOfMonth, long[] hour,
      long[] minute, long[] second, long[] nanoOfSecond, long[] valid) {
    return of(year, month, dayOfMonth, hour, minute, second, nanoOfSecond, valid,
        new LocalDateTimeVector(year.length));
  }

  /**
   * As {@link #of(long[], long[], long[], long[], long[], long[], long[], long[])}, into {@code
   * result}.
   */
  public static LocalDateTimeVector of(long[] year, long[] month, long[] dayOfMonth, long[] hour,
      long[] minute, long[] second, long[] nanoOfSecond, long[] valid,
      LocalDateTimeVector result) {
    int length = year.length;
    Rows.requireLength("month", month.length, length);
    Rows.requireLength("dayOfMonth", dayOfMonth.length, length);
    Rows.requireLength("hour", hour.length, length);
    Rows.requireLength("minute", minute.length, length);
    Rows.requireLength("second", second.length, length);
    Rows.requireLength("nanoOfSecond", nanoOfSecond.length, length);
    Rows.requireValid(valid, length);
    Rows.requireLength("result", result.length(), length);
    long[] lanes = Rows.workspace().buffers[0];
    if (LocalDateVector.refuses(year, month, dayOfMonth, valid, lanes)
        || refusesTime(hour, minute, second, nanoOfSecond, valid, lanes)) {
      // Both parts of a row, so that the first bad row throws, whichever part is bad in it.
      Rows.check(length, valid, null, i -> "year " + year[i] + ", month " + month[i]
          + ", day of month " + dayOfMonth[i] + ", hour " + hour[i] + ", minute " + minute[i]
          + ", second " + second[i] + ", nano " + nanoOfSecond[i], i -> {
            LocalDateVector.requireDate(year[i], month[i], dayOfMonth[i]);
            requireTime(hour[i], minute[i], second[i], nanoOfSecond[i]);
          });
    }
    LocalDateVector.epochDays(year, month, dayOfMonth, result.second);
    Loops.addTime(hour, minute, second, result.second);
    return result.finish(nanoOfSecond, valid);
  }

  /** Throws what {@code LocalTime.of} throws, and for a long that no int holds as for any other. */
  private static void requireTime(long hour, long minute, long second, long nanoOfSecond) {
    LocalTime.of(ChronoField.HOUR_OF_DAY.checkValidIntValue(hour),
        ChronoField.MINUTE_OF_HOUR.checkValidIntValue(minute),
        ChronoField.SECOND_OF_MINUTE.checkValidIntValue(second),
        ChronoField.NANO_OF_SECOND.checkValidIntValue(nanoOfSecond));
  }

  /** Whether {@code LocalTime.of} refuses a valid row; {@code lanes} is for one vector. */
  private static boolean refusesTime(long[] hour, long[] minute, long[] second,
      long[] nanoOfSecond, long[] valid, long[] lanes) {
    int whole = Rows.SPECIES.loopBound(hour.length);
    Loops.timeRefused(hour, minute, second, nanoOfSecond, valid, whole, lanes);
    long signs = 0;
    for (long lane : lanes) {
      signs |= lane;
    }
    for (int i = whole; i < hour.length; i++) {
      if (Rows.isValid(valid, i)) {
        signs |= hour[i] | MOST_HOUR - hour[i] | minute[i] | 59 - minute[i]
            | second[i] | 59 - second[i] | nanoOfSecond[i] | 999_999_999 - nanoOfSecond[i];
      }
    }
    return signs < 0 && !TIME_UNCHECKED;
  }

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
  // The calendar sums

  /** {@code LocalDateTime.plusDays(days)} of each row. */
  public LocalDateTimeVector plusDays(long days) {
    return plusDays(days, new LocalDateTimeVector(length()));
  }

  /** As {@link #plusDays(long)}, into {@code result}. */
  public LocalDateTimeVector plusDays(long days, LocalDateTimeVector result) {
    Rows.Workspace w = Rows.workspace();
    if (leaves(days, SECONDS_PER_DAY, false, result, w)) {
      check(null, i -> "plus " + days + " days", i -> local(i).plusDays(days));
    }
    w.start(second, null, null, result.second, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.plusDays(w.words[0], days, w.words[3], w.end);
    }
    return result.finish(nano, valid);
  }

  /** {@code LocalDateTime.plusDays(days[row])} of each row. */
  public LocalDateTimeVector plusDays(long[] days) {
    return plusDays(days, null, new LocalDateTimeVector(length()));
  }

  /** As {@link #plusDays(long[])}, into {@code result}. */
  public LocalDateTimeVector plusDays(long[] days, LocalDateTimeVector result) {
    return plusDays(days, null, result);
  }

  /** As {@link #plusDays(long[])}, where {@code valid} is the bitmap of {@code days}. */
  public LocalDateTimeVector plusDays(long[] days, long[] valid) {
    return plusDays(days, valid, new LocalDateTimeVector(length()));
  }

  /** As {@link #plusDays(long[], long[])}, into {@code result}. */
  public LocalDateTimeVector plusDays(long[] days, long[] valid, LocalDateTimeVector result) {
    Rows.Workspace w = Rows.workspace();
    if (leaves(days, valid, SECONDS_PER_DAY, false, result, w)) {
      check(valid, i -> "plus " + days[i] + " days", i -> local(i).plusDays(days[i]));
    }
    w.start(second, null, days, result.second, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.plusDays(w.words[0], w.words[2], w.words[3], w.end);
    }
    return finish(valid, result);
  }

  /** {@code LocalDateTime.plusWeeks(weeks)} of each row. */
  public LocalDateTimeVector plusWeeks(long weeks) {
    return plusWeeks(weeks, new LocalDateTimeVector(length()));
  }

  /** As {@link #plusWeeks(long)}, into {@code result}. */
  public LocalDateTimeVector plusWeeks(long weeks, LocalDateTimeVector result) {
    Rows.Workspace w = Rows.workspace();
    if (leaves(weeks, SECONDS_PER_WEEK, false, result, w)) {
      check(null, i -> "plus " + weeks + " weeks", i -> local(i).plusWeeks(weeks));
    }
    w.start(second, null, null, result.second, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.plusDays(w.words[0], DAYS_PER_WEEK * weeks, w.words[3], w.end);
    }
    return result.finish(nano, valid);
  }

  /** {@code LocalDateTime.plusWeeks(weeks[row])} of each row. */
  public LocalDateTimeVector plusWeeks(long[] weeks) {
    return plusWeeks(weeks, null, new LocalDateTimeVector(length()));
  }

  /** As {@link #plusWeeks(long[])}, into {@code result}. */
  public LocalDateTimeVector plusWeeks(long[] weeks, LocalDateTimeVector result) {
    return plusWeeks(weeks, null, result);
  }

  /** As {@link #plusWeeks(long[])}, where {@code valid} is the bitmap of {@code weeks}. */
  public LocalDateTimeVector plusWeeks(long[] weeks, long[] valid) {
    return plusWeeks(weeks, valid, new LocalDateTimeVector(length()));
  }

  /** As {@link #plusWeeks(long[], long[])}, into {@code result}. */
  public LocalDateTimeVector plusWeeks(long[] weeks, long[] valid, LocalDateTimeVector result) {
    Rows.Workspace w = Rows.workspace();
    if (leaves(weeks, valid, SECONDS_PER_WEEK, false, result, w)) {
      check(valid, i -> "plus " + weeks[i] + " weeks", i -> local(i).plusWeeks(weeks[i]));
    }
    w.start(second, null, weeks, result.second, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.plusWeeks(w.words[0], w.words[2], w.words[3], w.end);
    }
    return finish(valid, result);
  }

  /**
   * {@code LocalDateTime.plusMonths(months)} of each row. A day that the month it comes to does not
   * have becomes the last day of that month.
   */
  public LocalDateTimeVector plusMonths(long months) {
    return plusMonths(months, new LocalDateTimeVector(length()));
  }

  /** As {@link #plusMonths(long)}, into {@code result}. */
  public LocalDateTimeVector plusMonths(long months, LocalDateTimeVector result) {
    Rows.Workspace w = Rows.workspace();
    if (leaves(months, SECONDS_PER_MONTH, false, result, w)) {
      check(null, i -> "plus " + months + " months", i -> local(i).plusMonths(months));
    }
    w.start(second, null, null, result.second, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.plusMonths(w.words[0], months, w.words[3], w.end);
    }
    return result.finish(nano, valid);
  }

  /** {@code LocalDateTime.plusMonths(months[row])} of each row. */
  public LocalDateTimeVector plusMonths(long[] months) {
    return plusMonths(months, null, new LocalDateTimeVector(length()));
  }

  /** As {@link #plusMonths(long[])}, into {@code result}. */
  public LocalDateTimeVector plusMonths(long[] months, LocalDateTimeVector result) {
    return plusMonths(months, null, result);
  }

  /** As {@link #plusMonths(long[])}, where {@code valid} is the bitmap of {@code months}. */
  public LocalDateTimeVector plusMonths(long[] months, long[] valid) {
    return plusMonths(months, valid, new LocalDateTimeVector(length()));
  }

  /** As {@link #plusMonths(long[], long[])}, into {@code result}. */
  public LocalDateTimeVector plusMonths(long[] months, long[] valid, LocalDateTimeVector result) {
    Rows.Workspace w = Rows.workspace();
    if (leaves(months, valid, SECONDS_PER_MONTH, false, result, w)) {
      check(valid, i -> "plus " + months[i] + " months", i -> local(i).plusMonths(months[i]));
    }
    w.start(second, null, months, result.second, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.plusMonths(w.words[0], w.words[2], w.words[3], w.end);
    }
    return finish(valid, result);
  }

  /**
   * {@code LocalDateTime.plusYears(years)} of each row. 29 February becomes 28 February in a year
   * without it.
   */
  public LocalDateTimeVector plusYears(long years) {
    return plusYears(years, new LocalDateTimeVector(length()));
  }

  /** As {@link #plusYears(long)}, into {@code result}. */
  public LocalDateTimeVector plusYears(long years, LocalDateTimeVector result) {
    Rows.Workspace w = Rows.workspace();
    if (leaves(years, SECONDS_PER_YEAR, false, result, w)) {
      check(null, i -> "plus " + years + " years", i -> local(i).plusYears(years));
    }
    w.start(second, null, null, result.second, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.plusYears(w.words[0], years, w.words[3], w.end);
    }
    return result.finish(nano, valid);
  }

  /** {@code LocalDateTime.plusYears(years[row])} of each row. */
  public LocalDateTimeVector plusYears(long[] years) {
    return plusYears(years, null, new LocalDateTimeVector(length()));
  }

  /** As {@link #plusYears(long[])}, into {@code result}. */
  public LocalDateTimeVector plusYears(long[] years, LocalDateTimeVector result) {
    return plusYears(years, null, result);
  }

  /** As {@link #plusYears(long[])}, where {@code valid} is the bitmap of {@code years}. */
  public LocalDateTimeVector plusYears(long[] years, long[] valid) {
    return plusYears(years, valid, new LocalDateTimeVector(length()));
  }

  /** As {@link #plusYears(long[], long[])}, into {@code result}. */
  public LocalDateTimeVector plusYears(long[] years, long[] valid, LocalDateTimeVector result) {
    Rows.Workspace w = Rows.workspace();
    if (leaves(years, valid, SECONDS_PER_YEAR, false, result, w)) {
      check(valid, i -> "plus " + years[i] + " years", i -> local(i).plusYears(years[i]));
    }
    w.start(second, null, years, result.second, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.plusYears(w.words[0], w.words[2], w.words[3], w.end);
    }
    return finish(valid, result);
  }

  /** {@code LocalDateTime.minusDays(days)} of each row. */
  public LocalDateTimeVector minusDays(long days) {
    return minusDays(days, new LocalDateTimeVector(length()));
  }

  /** As {@link #minusDays(long)}, into {@code result}. */
  public LocalDateTimeVector minusDays(long days, LocalDateTimeVector result) {
    Rows.Workspace w = Rows.workspace();
    if (leaves(days, SECONDS_PER_DAY, true, result, w)) {
      check(null, i -> "minus " + days + " days", i -> local(i).minusDays(days));
    }
    w.start(second, null, null, result.second, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.plusDays(w.words[0], -days, w.words[3], w.end);
    }
    return result.finish(nano, valid);
  }

  /** {@code LocalDateTime.minusDays(days[row])} of each row. */
  public LocalDateTimeVector minusDays(long[] days) {
    return minusDays(days, null, new LocalDateTimeVector(length()));
  }

  /** As {@link #minusDays(long[])}, into {@code result}. */
  public LocalDateTimeVector minusDays(long[] days, LocalDateTimeVector result) {
    return minusDays(days, null, result);
  }

  /** As {@link #minusDays(long[])}, where {@code valid} is the bitmap of {@code days}. */
  public LocalDateTimeVector minusDays(long[] days, long[] valid) {
    return minusDays(days, valid, new LocalDateTimeVector(length()));
  }

  /** As {@link #minusDays(long[], long[])}, into {@code result}. */
  public LocalDateTimeVector minusDays(long[] days, long[] valid, LocalDateTimeVector result) {
    Rows.Workspace w = Rows.workspace();
    if (leaves(days, valid, SECONDS_PER_DAY, true, result, w)) {
      check(valid, i -> "minus " + days[i] + " days", i -> local(i).minusDays(days[i]));
    }
    w.start(second, null, days, result.second, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.minusDays(w.words[0], w.words[2], w.words[3], w.end);
    }
    return finish(valid, result);
  }

  /** {@code LocalDateTime.minusWeeks(weeks)} of each row. */
  public LocalDateTimeVector minusWeeks(long weeks) {
    return minusWeeks(weeks, new LocalDateTimeVector(length()));
  }

  /** As {@link #minusWeeks(long)}, into {@code result}. */
  public LocalDateTimeVector minusWeeks(long weeks, LocalDateTimeVector result) {
    Rows.Workspace w = Rows.workspace();
    if (leaves(weeks, SECONDS_PER_WEEK, true, result, w)) {
      check(null, i -> "minus " + weeks + " weeks", i -> local(i).minusWeeks(weeks));
    }
    w.start(second, null, null, result.second, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.plusDays(w.words[0], -DAYS_PER_WEEK * weeks, w.words[3], w.end);
    }
    return result.finish(nano, valid);
  }

  /** {@code LocalDateTime.minusWeeks(weeks[row])} of each row. */
  public LocalDateTimeVector minusWeeks(long[] weeks) {
    return minusWeeks(weeks, null, new LocalDateTimeVector(length()));
  }

  /** As {@link #minusWeeks(long[])}, into {@code result}. */
  public LocalDateTimeVector minusWeeks(long[] weeks, LocalDateTimeVector result) {
    return minusWeeks(weeks, null, result);
  }

  /** As {@link #minusWeeks(long[])}, where {@code valid} is the bitmap of {@code weeks}. */
  public LocalDateTimeVector minusWeeks(long[] weeks, long[] valid) {
    return minusWeeks(weeks, valid, new LocalDateTimeVector(length()));
  }

  /** As {@link #minusWeeks(long[], long[])}, into {@code result}. */
  public LocalDateTimeVector minusWeeks(long[] weeks, long[] valid, LocalDateTimeVector result) {
    Rows.Workspace w = Rows.workspace();
    if (leaves(weeks, valid, SECONDS_PER_WEEK, true, result, w)) {
      check(valid, i -> "minus " + weeks[i] + " weeks", i -> local(i).minusWeeks(weeks[i]));
    }
    w.start(second, null, weeks, result.second, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.minusWeeks(w.words[0], w.words[2], w.words[3], w.end);
    }
    return finish(valid, result);
  }

  /** {@code LocalDateTime.minusMonths(months)} of each row. */
  public LocalDateTimeVector minusMonths(long months) {
    return minusMonths(months, new LocalDateTimeVector(length()));
  }

  /** As {@link #minusMonths(long)}, into {@code result}. */
  public LocalDateTimeVector minusMonths(long months, LocalDateTimeVector result) {
    Rows.Workspace w = Rows.workspace();
    if (leaves(months, SECONDS_PER_MONTH, true, result, w)) {
      check(null, i -> "minus " + months + " months", i -> local(i).minusMonths(months));
    }
    w.start(second, null, null, result.second, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.plusMonths(w.words[0], -months, w.words[3], w.end);
    }
    return result.finish(nano, valid);
  }

  /** {@code LocalDateTime.minusMonths(months[row])} of each row. */
  public LocalDateTimeVector minusMonths(long[] months) {
    return minusMonths(months, null, new LocalDateTimeVector(length()));
  }

  /** As {@link #minusMonths(long[])}, into {@code result}. */
  public LocalDateTimeVector minusMonths(long[] months, LocalDateTimeVector result) {
    return minusMonths(months, null, result);
  }

  /** As {@link #minusMonths(long[])}, where {@code valid} is the bitmap of {@code months}. */
  public LocalDateTimeVector minusMonths(long[] months, long[] valid) {
    return minusMonths(months, valid, new LocalDateTimeVector(length()));
  }

  /** As {@link #minusMonths(long[], long[])}, into {@code result}. */
  public LocalDateTimeVector minusMonths(long[] months, long[] valid, LocalDateTimeVector result) {
    Rows.Workspace w = Rows.workspace();
    if (leaves(months, valid, SECONDS_PER_MONTH, true, result, w)) {
      check(valid, i -> "minus " + months[i] + " months", i -> local(i).minusMonths(months[i]));
    }
    w.start(second, null, months, result.second, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.minusMonths(w.words[0], w.words[2], w.words[3], w.end);
    }
    return finish(valid, result);
  }

  /** {@code LocalDateTime.minusYears(years)} of each row. */
  public LocalDateTimeVector minusYears(long years) {
    return minusYears(years, new LocalDateTimeVector(length()));
  }

  /** As {@link #minusYears(long)}, into {@code result}. */
  public LocalDateTimeVector minusYears(long years, LocalDateTimeVector result) {
    Rows.Workspace w = Rows.workspace();
    if (leaves(years, SECONDS_PER_YEAR, true, result, w)) {
      check(null, i -> "minus " + years + " years", i -> local(i).minusYears(years));
    }
    w.start(second, null, null, result.second, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.plusYears(w.words[0], -years, w.words[3], w.end);
    }
    return result.finish(nano, valid);
  }

  /** {@code LocalDateTime.minusYears(years[row])} of each row. */
  public LocalDateTimeVector minusYears(long[] years) {
    return minusYears(years, null, new LocalDateTimeVector(length()));
  }

  /** As {@link #minusYears(long[])}, into {@code result}. */
  public LocalDateTimeVector minusYears(long[] years, LocalDateTimeVector result) {
    return minusYears(years, null, result);
  }

  /** As {@link #minusYears(long[])}, where {@code valid} is the bitmap of {@code years}. */
  public LocalDateTimeVector minusYears(long[] years, long[] valid) {
    return minusYears(years, valid, new LocalDateTimeVector(length()));
  }

  /** As {@link #minusYears(long[], long[])}, into {@code result}. */
  public LocalDateTimeVector minusYears(long[] years, long[] valid, LocalDateTimeVector result) {
    Rows.Workspace w = Rows.workspace();
    if (leaves(years, valid, SECONDS_PER_YEAR, true, result, w)) {
      check(valid, i -> "minus " + years[i] + " years", i -> local(i).minusYears(years[i]));
    }
    w.start(second, null, years, result.second, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.minusYears(w.words[0], w.words[2], w.words[3], w.end);
    }
    return finish(valid, result);
  }

  /**
   * Whether an amount, for which {@code unit} is the most seconds of one, may take a valid row past
   * an end. So amounts far below that are checked a row at a time only beside the ends.
   */
  private boolean leaves(
      long amount, long unit, boolean minus, LocalDateTimeVector result, Rows.Workspace w) {
    Rows.requireLength("result", result.length(), length());
    Rows.range(second, valid, null, w);
    return leaves(w.least, w.greatest, amount, amount, unit, minus);
  }

  /** As the other, for an amount for each row, of which {@code amountValid} is the bitmap. */
  private boolean leaves(long[] amount, long[] amountValid, long unit, boolean minus,
      LocalDateTimeVector result, Rows.Workspace w) {
    Rows.requireLength("the amount", amount.length, length());
    Rows.requireValid(amountValid, length());
    Rows.requireLength("result", result.length(), length());
    Rows.range(second, valid, amountValid, w);
    long least = w.least;
    long greatest = w.greatest;
    Rows.range(amount, valid, amountValid, w);
    return leaves(least, greatest, w.least, w.greatest, unit, minus);
  }

  /**
   * Nothing here overflows: no amount is negated or multiplied, and a valid second is in range. An
   * amount that overflows in a loop below is of a row that is not valid.
   */
  private static boolean leaves(long least, long greatest, long leastAmount, long greatestAmount,
      long unit, boolean minus) {
    if (least > greatest) {
      return false; // no row is valid
    }
    long below = (least - MIN_SECOND) / unit;
    long above = (MAX_SECOND - greatest) / unit;
    return minus && !ROOM_SWAPPED ? greatestAmount > below || leastAmount < -above
        : greatestAmount > above || leastAmount < -below;
  }

  private void check(long[] amountValid, IntFunction<String> sum, IntConsumer scalar) {
    Rows.check(length(), valid, amountValid,
        i -> second[i] + " s and " + nano[i] + " ns, " + sum.apply(i), scalar);
  }

  private LocalDateTime local(int row) {
    return LocalDateTime.ofEpochSecond(second[row], (int) nano[row], ZoneOffset.UTC);
  }

  /** The nanoseconds of a sum, and the rows that it and the amounts have. */
  private LocalDateTimeVector finish(long[] amountValid, LocalDateTimeVector result) {
    Rows.copy(nano, result.nano);
    result.valid = Rows.and(valid, amountValid, result.valid, length());
    return result;
  }

  // ---------------------------------------------------------------------------------------------
  // The units until an end

  /**
   * {@code LocalDateTime.until(end, unit)} of each row and the same row of {@code end}, in a new
   * array: the whole units between the two, below zero where the end is before. The unit is one of
   * {@code ChronoUnit}'s, {@code NANOS} to {@code ERAS}. A row that is not valid in both has an
   * unspecified value.
   *
   * <p>If a start and an end, of any two valid rows, are too far apart for a long, 292 years in
   * {@code NANOS}, the call first runs {@code java.time} on each valid row, which may allocate.
   *
   * @throws ArithmeticException at the first row, valid in both, whose count no long holds, which
   *     {@code NANOS}, {@code MICROS} and {@code MILLIS} alone can have
   * @throws java.time.temporal.UnsupportedTemporalTypeException for {@code FOREVER}, if a row is
   *     valid in both
   */
  public long[] until(LocalDateTimeVector end, ChronoUnit unit) {
    return until(end, unit, new long[length()]);
  }

  /** As {@link #until(LocalDateTimeVector, ChronoUnit)}, into {@code result}. */
  public long[] until(LocalDateTimeVector end, ChronoUnit unit, long[] result) {
    Objects.requireNonNull(unit, "unit");
    Rows.requireLength("end", end.length(), length());
    Rows.requireLength("result", result.length, length());
    if (unit == ChronoUnit.FOREVER) {
      refuse(end, unit);
      return result;
    }
    if (mayPassALong(end, CalendarUntil.perSecond(unit)) && !COUNT_UNCHECKED) {
      Rows.check(length(), valid, end.valid, i -> second[i] + " s and " + nano[i] + " ns, until "
          + end.second[i] + " s and " + end.nano[i] + " ns, " + unit,
          i -> local(i).until(end.local(i), unit));
    }
    CalendarUntil.until(unit, second, nano, end.second, end.nano, result);
    return result;
  }

  /** Throws what {@code java.time} does for the unit, at the first row that both have. */
  private void refuse(LocalDateTimeVector end, ChronoUnit unit) {
    for (int i = 0; i < length(); i++) {
      if (Rows.isValid(valid, i) && Rows.isValid(end.valid, i)) {
        try {
          local(i).until(end.local(i), unit);
        } catch (DateTimeException e) {
          throw named(e, "row " + i + ", " + unit + ": ");
        }
      }
    }
  }

  /**
   * Whether a start and an end, each of any row, may be too many units apart for a long. A count of
   * whole seconds never is, so a unit of one or more asks for no range.
   */
  private boolean mayPassALong(LocalDateTimeVector end, long perSecond) {
    if (perSecond == 1) {
      return false;
    }
    Rows.Workspace w = Rows.workspace();
    Rows.range(second, valid, end.valid, w);
    long least = w.least;
    long greatest = w.greatest;
    Rows.range(end.second, valid, end.valid, w);
    // Of no valid row both are 1. The nanoseconds are less than one second more.
    return Math.max(w.greatest - least, greatest - w.least) >= Long.MAX_VALUE / perSecond;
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

    /**
     * Leaves a negative lane where a valid row of that lane is no time. Whatever long a field
     * holds, it or the difference to its greatest value is negative where it is outside.
     */
    static void timeRefused(long[] hour, long[] minute, long[] second, long[] nanoOfSecond,
        long[] valid, int whole, long[] lanes) {
      LongVector refused = LongVector.zero(Rows.SPECIES);
      LongVector toSign = LongVector.fromArray(Rows.SPECIES, Rows.TO_SIGN, 0);
      for (int i = 0; i < whole; i += Rows.LANES) {
        // The bit of each row is the sign of its lane, which is all that is read in the end.
        LongVector on = LongVector
            .broadcast(Rows.SPECIES, valid == null ? -1 : valid[i >>> 6] >>> i)
            .lanewise(VectorOperators.LSHL, toSign);
        LongVector h = LongVector.fromArray(Rows.SPECIES, hour, i);
        LongVector m = LongVector.fromArray(Rows.SPECIES, minute, i);
        LongVector s = LongVector.fromArray(Rows.SPECIES, second, i);
        LongVector n = LongVector.fromArray(Rows.SPECIES, nanoOfSecond, i);
        refused = h.or(h.neg().add(MOST_HOUR)).or(m).or(m.neg().add(59))
            .or(s).or(s.neg().add(59)).or(n).or(n.neg().add(999_999_999))
            .and(on).or(refused);
      }
      refused.intoArray(lanes, 0);
    }

    /** Makes the epoch days in {@code result} the seconds of the local times. */
    static void addTime(long[] hour, long[] minute, long[] second, long[] result) {
      for (int i = 0; i < result.length; i++) {
        result[i] = result[i] * 86_400 + hour[i] * 3600 + minute[i] * MINUTE + second[i];
      }
    }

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

    static void plusDays(long[] second, long days, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.plusDays(LongVector.fromArray(Rows.SPECIES, second, i), days).intoArray(result, i);
      }
    }

    static void plusDays(long[] second, long[] days, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.plusDays(LongVector.fromArray(Rows.SPECIES, second, i),
            LongVector.fromArray(Rows.SPECIES, days, i)).intoArray(result, i);
      }
    }

    static void minusDays(long[] second, long[] days, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.plusDays(LongVector.fromArray(Rows.SPECIES, second, i),
            LongVector.fromArray(Rows.SPECIES, days, i).neg()).intoArray(result, i);
      }
    }

    static void plusWeeks(long[] second, long[] weeks, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.plusDays(LongVector.fromArray(Rows.SPECIES, second, i),
            LongVector.fromArray(Rows.SPECIES, weeks, i).mul(DAYS_PER_WEEK)).intoArray(result, i);
      }
    }

    static void minusWeeks(long[] second, long[] weeks, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.plusDays(LongVector.fromArray(Rows.SPECIES, second, i),
            LongVector.fromArray(Rows.SPECIES, weeks, i).mul(-DAYS_PER_WEEK)).intoArray(result, i);
      }
    }

    static void plusMonths(long[] second, long months, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.plusMonths(LongVector.fromArray(Rows.SPECIES, second, i), months)
            .intoArray(result, i);
      }
    }

    static void plusMonths(long[] second, long[] months, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.plusMonths(LongVector.fromArray(Rows.SPECIES, second, i),
            LongVector.fromArray(Rows.SPECIES, months, i)).intoArray(result, i);
      }
    }

    static void minusMonths(long[] second, long[] months, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.plusMonths(LongVector.fromArray(Rows.SPECIES, second, i),
            LongVector.fromArray(Rows.SPECIES, months, i).neg()).intoArray(result, i);
      }
    }

    static void plusYears(long[] second, long years, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.plusYears(LongVector.fromArray(Rows.SPECIES, second, i), years)
            .intoArray(result, i);
      }
    }

    static void plusYears(long[] second, long[] years, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.plusYears(LongVector.fromArray(Rows.SPECIES, second, i),
            LongVector.fromArray(Rows.SPECIES, years, i)).intoArray(result, i);
      }
    }

    static void minusYears(long[] second, long[] years, long[] result, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.plusYears(LongVector.fromArray(Rows.SPECIES, second, i),
            LongVector.fromArray(Rows.SPECIES, years, i).neg()).intoArray(result, i);
      }
    }
  }
}

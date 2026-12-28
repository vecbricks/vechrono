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
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalField;
import java.time.zone.ZoneRules;
import java.util.Objects;

/**
 * An array of {@code ZonedDateTime}s in one zone: for each row the seconds since the epoch, the
 * nanosecond of the second and the offset from UTC in seconds, and a bitmap of the rows that are
 * valid. A method does to each valid row what the {@code ZonedDateTime} method of its name does.
 * {@link InstantVector#atZone(ZoneId)} and {@link LocalDateTimeVector#atZone(ZoneId)} make one, and
 * so does {@link #ofLocal(LocalDateTimeVector, ZoneId, long[])}. There is no {@code wrap}, since a
 * caller's offsets might not be the zone's. A result takes the zone of the call, whatever zone it
 * had. See the package page for {@linkplain io.github.vecbricks.vechrono##values nulls},
 * {@linkplain io.github.vecbricks.vechrono##results results} and
 * {@linkplain io.github.vecbricks.vechrono##errors errors}.
 *
 * <p><b>Use it</b> when you need the instant and the offset of each row together, or to pick the
 * offset of an overlap, or to truncate in a zone.
 *
 * <p><b>Do not use it</b> when all rows are not in one zone, or for only the local time of
 * instants, which is {@link LocalDateTimeVector#ofInstant}. A getter here first adds the offsets to
 * the seconds. For what {@code ZonedDateTime} objects that the program holds already give faster,
 * see the notes on {@code LocalDateTime} objects in {@link LocalDateTimeVector}; the results do not
 * measure zoned getters.
 *
 * <p><b>Speed.</b> {@code atZone} and {@code ofLocal} are described in {@link LocalDateTimeVector}.
 * {@link #truncatedTo}, {@link #withEarlierOffsetAtOverlap} and {@link #withLaterOffsetAtOverlap}
 * are alike: fast for up to 8 offset changes between the earliest and the latest local time of the
 * array, and a search for each row otherwise. The two overlap methods also search for each row in a
 * zone whose changes come very close together. The measurements are on the <a
 * href="https://github.com/vecbricks/vechrono/blob/main/bench/results/README.md">results page</a>.
 *
 * {@snippet :
 * ZoneId zone = ZoneId.of("America/New_York");
 * // 01:30 on 2023-11-05 comes twice here. The preferred offset 0 is neither, so the earlier.
 * long[] local = {1_699_147_800L};
 * LocalDateTimeVector times = LocalDateTimeVector.wrap(local, new long[1]);
 * ZonedDateTimeVector zoned = ZonedDateTimeVector.ofLocal(times, zone, new long[] {0});
 * ZonedDateTimeVector later = zoned.withLaterOffsetAtOverlap();
 * long[] offsetSeconds = later.getOffset();
 * }
 */
public final class ZonedDateTimeVector {

  private static final boolean OFFSET_LOST = Faults.is("zoned.offsetLost");
  private static final boolean ZONE_KEPT = Faults.is("zoned.zoneKept");
  private static final boolean FIELDS_AT_UTC = Faults.is("zoned.fieldsAtUtc");
  private static final boolean OFFSET_FORGOTTEN = Faults.is("truncatedTo.offsetForgotten");

  private final long[] second;
  private final long[] nano;
  private final long[] offset;

  /** Null until the object has a row that is not valid. */
  private long[] valid;

  private ZoneId zone;

  ZonedDateTimeVector(int length) {
    this.second = new long[length];
    this.nano = new long[length];
    this.offset = new long[length];
  }

  /** The instants in a zone, whose rules a test may have made itself. */
  ZonedDateTimeVector set(InstantVector instant, ZoneId of, ZoneRules rules) {
    Rows.requireLength("result", length(), instant.length());
    // The local seconds, until the loop below.
    LocalDateTimeVector.toLocal(instant, rules, offset, nano);
    long[] from = instant.secondArray();
    for (int i = 0; i < offset.length; i++) {
      offset[i] -= from[i];
    }
    Rows.copy(from, second);
    return finish(instant.validArray(), of);
  }

  /** The local times in a zone. */
  ZonedDateTimeVector set(LocalDateTimeVector local, ZoneId of, ZoneRules rules) {
    return set(local, of, rules, null);
  }

  /** The local times in a zone, with the offsets they prefer in an overlap, or null. */
  ZonedDateTimeVector set(
      LocalDateTimeVector local, ZoneId of, ZoneRules rules, long[] preferredOffset) {
    Rows.requireLength("result", length(), local.length());
    if (preferredOffset != null) {
      Rows.requireLength("preferredOffset", preferredOffset.length, local.length());
    }
    local.atZone(rules, preferredOffset, second, nano, offset);
    return finish(local.validArray(), of);
  }

  /**
   * {@code ZonedDateTime.ofLocal(local, zone, preferredOffset)} of each row, with the offset in
   * seconds. In an overlap a row takes the offset it prefers if that is one of the two, else the
   * earlier one. Elsewhere the zone alone decides, as {@link LocalDateTimeVector#atZone(ZoneId)}
   * does.
   *
   * <p>A call is slow where the local times of the array span more than 8 changes of the offset,
   * since every row is then searched for on its own: see
   * {@linkplain LocalDateTimeVector##speed-local speed}.
   *
   * @param preferredOffset an offset a row, or null for none, which is {@code atZone}. A row
   *     without a preference may give any offset that is not one of the two
   * @throws java.time.DateTimeException if a valid row prefers an offset that no {@code ZoneOffset}
   *     holds, as {@code ZoneOffset.ofTotalSeconds} does, or as {@code atZone} does
   */
  public static ZonedDateTimeVector ofLocal(
      LocalDateTimeVector local, ZoneId zone, long[] preferredOffset) {
    return ofLocal(local, zone, preferredOffset, new ZonedDateTimeVector(local.length()));
  }

  /**
   * As {@link #ofLocal(LocalDateTimeVector, ZoneId, long[])}, into {@code result}, which takes the
   * zone too. {@code preferredOffset} may be its {@link #offsetArray()}.
   */
  public static ZonedDateTimeVector ofLocal(LocalDateTimeVector local, ZoneId zone,
      long[] preferredOffset, ZonedDateTimeVector result) {
    return result.set(local, zone, zone.getRules(), preferredOffset);
  }

  private ZonedDateTimeVector finish(long[] from, ZoneId of) {
    valid = Rows.and(from, null, valid, length());
    zone = ZONE_KEPT && zone != null ? zone : of;
    return this;
  }

  // ---------------------------------------------------------------------------------------------
  // The rows

  /** The number of rows, the length of the arrays. */
  public int length() {
    return second.length;
  }

  /** {@code ZonedDateTime.getZone()}, the same for every row. */
  public ZoneId getZone() {
    return zone;
  }

  /** {@code ZonedDateTime.getOffset()} of each row, in seconds, in a new array. */
  public long[] getOffset() {
    return offset.clone();
  }

  /** As {@link #getOffset()}, into {@code result}. */
  public long[] getOffset(long[] result) {
    return Rows.copy(offset, result);
  }

  /** {@code ZonedDateTime.getNano()} of each row, in a new array. */
  public long[] getNano() {
    return nano.clone();
  }

  /** As {@link #getNano()}, into {@code result}. */
  public long[] getNano(long[] result) {
    return Rows.copy(nano, result);
  }

  /** {@code ZonedDateTime.toEpochSecond()} of each row, in a new array. */
  public long[] toEpochSecond() {
    return second.clone();
  }

  /** As {@link #toEpochSecond()}, into {@code result}. */
  public long[] toEpochSecond(long[] result) {
    return Rows.copy(second, result);
  }

  /** The array of the {@code toEpochSecond()} of each row itself, not a copy. */
  public long[] secondArray() {
    return second;
  }

  /** The array of the {@code getNano()} of each row itself, not a copy. */
  public long[] nanoArray() {
    return nano;
  }

  /**
   * The array of the {@code getOffset().getTotalSeconds()} of each row itself, not a copy.
   */
  public long[] offsetArray() {
    return offset;
  }

  /** The bitmap itself, not a copy, or null when the object has none and every row is valid. */
  public long[] validArray() {
    return valid;
  }

  // ---------------------------------------------------------------------------------------------
  // The fields of the local time

  // A field is that of the local time, whose seconds are second + offset. A getter writes those
  // sums into its result and runs the loop of LocalDateTimeVector over it in place, so that each
  // field has one loop. The result may be any array of this object, which it then overwrites.

  /** {@code ZonedDateTime.getYear()} of each row, in a new array. */
  public long[] getYear() {
    return getYear(new long[length()]);
  }

  /** As {@link #getYear()}, into {@code result}. */
  public long[] getYear(long[] result) {
    Rows.Workspace w = localWords(result);
    for (boolean more = true; more; more = w.again()) {
      LocalDateTimeVector.Loops.year(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** {@code ZonedDateTime.getMonthValue()} of each row, in a new array. */
  public long[] getMonthValue() {
    return getMonthValue(new long[length()]);
  }

  /** As {@link #getMonthValue()}, into {@code result}. */
  public long[] getMonthValue(long[] result) {
    Rows.Workspace w = localWords(result);
    for (boolean more = true; more; more = w.again()) {
      LocalDateTimeVector.Loops.month(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** {@code ZonedDateTime.getDayOfMonth()} of each row, in a new array. */
  public long[] getDayOfMonth() {
    return getDayOfMonth(new long[length()]);
  }

  /** As {@link #getDayOfMonth()}, into {@code result}. */
  public long[] getDayOfMonth(long[] result) {
    Rows.Workspace w = localWords(result);
    for (boolean more = true; more; more = w.again()) {
      LocalDateTimeVector.Loops.dayOfMonth(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** {@code ZonedDateTime.getDayOfYear()} of each row, in a new array. */
  public long[] getDayOfYear() {
    return getDayOfYear(new long[length()]);
  }

  /** As {@link #getDayOfYear()}, into {@code result}. */
  public long[] getDayOfYear(long[] result) {
    Rows.Workspace w = localWords(result);
    for (boolean more = true; more; more = w.again()) {
      LocalDateTimeVector.Loops.dayOfYear(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** {@code ZonedDateTime.getHour()} of each row, in a new array. */
  public long[] getHour() {
    return getHour(new long[length()]);
  }

  /** As {@link #getHour()}, into {@code result}. */
  public long[] getHour(long[] result) {
    Rows.Workspace w = localWords(result);
    for (boolean more = true; more; more = w.again()) {
      LocalDateTimeVector.Loops.hour(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** {@code ZonedDateTime.getMinute()} of each row, in a new array. */
  public long[] getMinute() {
    return getMinute(new long[length()]);
  }

  /** As {@link #getMinute()}, into {@code result}. */
  public long[] getMinute(long[] result) {
    Rows.Workspace w = localWords(result);
    for (boolean more = true; more; more = w.again()) {
      LocalDateTimeVector.Loops.minute(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** {@code ZonedDateTime.getSecond()} of each row, in a new array. */
  public long[] getSecond() {
    return getSecond(new long[length()]);
  }

  /** As {@link #getSecond()}, into {@code result}. */
  public long[] getSecond(long[] result) {
    Rows.Workspace w = localWords(result);
    for (boolean more = true; more; more = w.again()) {
      LocalDateTimeVector.Loops.second(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /**
   * {@code ZonedDateTime.get(field)} of each row, in a new array, where a row that is not valid has
   * an unspecified value.
   *
   * <p>The fields that have a getter here, {@code OFFSET_SECONDS}, and {@code DAY_OF_WEEK}, {@code
   * QUARTER_OF_YEAR}, {@code WEEK_OF_WEEK_BASED_YEAR} and {@code WEEK_BASED_YEAR} are computed
   * from the arrays, without an exception and without a look at the zone. Any other field is asked
   * of {@code java.time}, a valid row at a time from the first, which makes a {@code ZonedDateTime}
   * of the row's local time, offset and zone for each. So a field of the caller's own sees the
   * offset and the zone, and {@code INSTANT_SECONDS}, which is too large for an int, is refused.
   *
   * <p>A null field is refused whatever the rows are. Otherwise, with no valid row nothing is asked
   * and nothing thrown.
   *
   * @throws java.time.temporal.UnsupportedTemporalTypeException if a valid row's {@code get}
   *     throws it, as for {@code INSTANT_SECONDS}. Its message names the first such row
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
    if (field == ChronoField.OFFSET_SECONDS) {
      return getOffset(result);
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
    Rows.Workspace w = localWords(result);
    for (boolean more = true; more; more = w.again()) {
      LocalDateTimeVector.Loops.dayOfWeek(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  private long[] quarterOfYear(long[] result) {
    Rows.Workspace w = localWords(result);
    for (boolean more = true; more; more = w.again()) {
      LocalDateTimeVector.Loops.quarterOfYear(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  private long[] weekOfWeekBasedYear(long[] result) {
    Rows.Workspace w = localWords(result);
    for (boolean more = true; more; more = w.again()) {
      LocalDateTimeVector.Loops.weekOfWeekBasedYear(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  private long[] weekBasedYear(long[] result) {
    Rows.Workspace w = localWords(result);
    for (boolean more = true; more; more = w.again()) {
      LocalDateTimeVector.Loops.weekBasedYear(w.words[0], w.words[3], w.end);
    }
    return result;
  }

  /** The fields that no vector form computes. */
  private long[] getEach(TemporalField field, long[] result) {
    for (int i = 0; i < result.length; i++) {
      if (Rows.isValid(valid, i)) {
        var local = LocalDateTime.ofEpochSecond(
            second[i] + offset[i], (int) nano[i], ZoneOffset.UTC);
        var zoned = ZonedDateTime.ofLocal(
            local, zone, ZoneOffset.ofTotalSeconds((int) offset[i]));
        try {
          result[i] = zoned.get(field);
        } catch (DateTimeException e) {
          throw LocalDateTimeVector.named(e, "row " + i + ", " + second[i] + " s and " + nano[i]
              + " ns, offset " + offset[i] + " s: ");
        }
      }
    }
    return result;
  }

  /** The workspace for a loop over the local seconds of the rows, which are then in result. */
  private Rows.Workspace localWords(long[] result) {
    Rows.requireLength("result", result.length, length());
    localSeconds(result, FIELDS_AT_UTC);
    Rows.Workspace w = Rows.workspace();
    w.start(result, null, null, result, null);
    return w;
  }

  /** The seconds of each local time, into {@code to}, which may be any array of this object. */
  private void localSeconds(long[] to, boolean atUtc) {
    for (int i = 0; i < to.length; i++) {
      to[i] = OFFSET_LOST || atUtc ? second[i] : second[i] + offset[i];
    }
  }

  // ---------------------------------------------------------------------------------------------
  // To the other types

  /** {@code ZonedDateTime.toInstant()} of each row. */
  public InstantVector toInstant() {
    return toInstant(new InstantVector(length()));
  }

  /** As {@link #toInstant()}, into {@code result}. */
  public InstantVector toInstant(InstantVector result) {
    Rows.copy(second, result.secondArray());
    Rows.copy(nano, result.nanoArray());
    result.setValid(valid);
    return result;
  }

  /** {@code ZonedDateTime.toLocalDateTime()} of each row. */
  public LocalDateTimeVector toLocalDateTime() {
    return toLocalDateTime(new LocalDateTimeVector(length()));
  }

  /** As {@link #toLocalDateTime()}, into {@code result}. */
  public LocalDateTimeVector toLocalDateTime(LocalDateTimeVector result) {
    Rows.requireLength("result", result.length(), length());
    localSeconds(result.secondArray(), false);
    Rows.copy(nano, result.nanoArray());
    result.setValid(valid);
    return result;
  }

  // ---------------------------------------------------------------------------------------------
  // The offset in an overlap

  /**
   * {@code ZonedDateTime.withEarlierOffsetAtOverlap()} of each row: in an overlap the earlier of
   * the two offsets, with the same local time, so the instant may move. Every other row is as it
   * was.
   *
   * <p>A call is slow where the local times of the array span more than 8 changes of the offset,
   * since every row is then searched for on its own: see
   * {@linkplain LocalDateTimeVector##speed-local speed}.
   *
   * <p>The offset of each valid row must be one that a method of this library gave it for this
   * zone. If the arrays were written to since, a row whose offset the zone does not have at its
   * local time has an unspecified result.
   *
   * @throws IllegalStateException if the object has no zone, since no call has filled it yet
   */
  public ZonedDateTimeVector withEarlierOffsetAtOverlap() {
    return withEarlierOffsetAtOverlap(new ZonedDateTimeVector(length()));
  }

  /** As {@link #withEarlierOffsetAtOverlap()}, into {@code result}, which may be this object. */
  public ZonedDateTimeVector withEarlierOffsetAtOverlap(ZonedDateTimeVector result) {
    return atOverlap(Resolve.EARLIER, rules(), result);
  }

  /**
   * {@code ZonedDateTime.withLaterOffsetAtOverlap()} of each row: as {@link
   * #withEarlierOffsetAtOverlap()}, with the later of the two offsets. As in {@code java.time}, a
   * local time that one gap moved into another, which only made-up rules do, takes the later too.
   *
   * <p>A call is slow where the local times of the array span more than 8 changes of the offset,
   * since every row is then searched for on its own: see
   * {@linkplain LocalDateTimeVector##speed-local speed}.
   *
   * @throws IllegalStateException if the object has no zone, since no call has filled it yet
   */
  public ZonedDateTimeVector withLaterOffsetAtOverlap() {
    return withLaterOffsetAtOverlap(new ZonedDateTimeVector(length()));
  }

  /** As {@link #withLaterOffsetAtOverlap()}, into {@code result}, which may be this object. */
  public ZonedDateTimeVector withLaterOffsetAtOverlap(ZonedDateTimeVector result) {
    return atOverlap(Resolve.LATER, rules(), result);
  }

  private ZoneRules rules() {
    if (zone == null) {
      throw new IllegalStateException("the date-times have no zone: no call has filled them yet");
    }
    return zone.getRules();
  }

  /**
   * For the tests too, since no {@code ZoneId} has rules of the caller's making.
   *
   * @throws java.time.DateTimeException before it writes, if {@code java.time} cannot work out the
   *     changes of a valid row's year
   */
  ZonedDateTimeVector atOverlap(Resolve rule, ZoneRules rules, ZonedDateTimeVector result) {
    Rows.requireLength("result", result.length(), length());
    Rows.Workspace w = Rows.workspace();
    Rows.range(offset, valid, null, w);
    long leastOffset = w.least;
    long greatestOffset = w.greatest;
    Rows.range(second, valid, null, w);
    if (w.least <= w.greatest) {
      // A range that holds every local time. The exact one would need the sums in an array, and
      // there is none to write to before the check.
      w.least += leastOffset;
      w.greatest += greatestOffset;
      if (LocalDateTimeVector.within(w, LocalDateTimeVector.LAST_YEAR)) {
        Rows.check(length(), valid, null,
            i -> second[i] + " s and " + nano[i] + " ns, offset " + offset[i] + " s",
            i -> rules.getTransition(LocalDateTime.ofEpochSecond(
                second[i] + offset[i], (int) nano[i], ZoneOffset.UTC)));
      }
      w.instants.chooseAtOverlap(w.offsets.zone(rules), rules, rule, w.least, w.greatest);
      w.instants.atOverlap(
          rule, second, nano, offset, valid, result.second, result.nano, result.offset, w);
    }
    return result.finish(valid, zone);
  }

  // ---------------------------------------------------------------------------------------------
  // Truncating

  /**
   * {@code ZonedDateTime.truncatedTo(unit)} of each row, for a unit from {@code NANOS} to {@code
   * DAYS}. The local time is truncated, and goes back to the zone as {@link
   * #ofLocal(LocalDateTimeVector, ZoneId, long[])} does with the offset that the row has: in an
   * overlap the row keeps its offset, and a local time in a gap, such as a midnight that the zone
   * skips, moves later by the gap's length.
   *
   * <p>A call is slow where the local times of the array span more than 8 changes of the offset,
   * since every row is then searched for on its own: see
   * {@linkplain LocalDateTimeVector##speed-local speed}.
   *
   * <p>The offset of each valid row must be one that a method of this library gave it for this
   * zone, as for {@link #withEarlierOffsetAtOverlap()}.
   *
   * @throws java.time.temporal.UnsupportedTemporalTypeException for another unit, if a row is valid
   * @throws IllegalStateException if the object has no zone, since no call has filled it yet
   * @throws java.time.DateTimeException if {@code java.time} cannot work out the changes of a valid
   *     row's year, or a gap moves its local time past {@code LocalDateTime.MAX}
   */
  public ZonedDateTimeVector truncatedTo(ChronoUnit unit) {
    return truncatedTo(unit, new ZonedDateTimeVector(length()));
  }

  /** As {@link #truncatedTo(ChronoUnit)}, into {@code result}, which may be this object. */
  public ZonedDateTimeVector truncatedTo(ChronoUnit unit, ZonedDateTimeVector result) {
    return truncatedTo(unit, rules(), result);
  }

  /** For the tests too, since no {@code ZoneId} has rules of the caller's making. */
  ZonedDateTimeVector truncatedTo(
      ChronoUnit unit, ZoneRules rules, ZonedDateTimeVector result) {
    Rows.requireLength("result", result.length(), length());
    if (TruncatedTo.rows(unit, length(), valid)) {
      // The local seconds, until the last step. The result may be this object, so each row is read
      // as it is written.
      long[] local = result.second;
      for (int i = 0; i < local.length; i++) {
        local[i] = second[i] + offset[i];
      }
      TruncatedTo.words(unit, local, nano, local, result.nano);
      LocalDateTimeVector.atZone(local, result.nano, valid, rules,
          OFFSET_FORGOTTEN ? null : offset, local, result.nano, result.offset);
    }
    return result.finish(valid, zone);
  }
}

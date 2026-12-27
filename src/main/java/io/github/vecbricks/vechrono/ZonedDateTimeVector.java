/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.zone.ZoneRules;

/**
 * An array of {@code ZonedDateTime}s in one zone: for each row the seconds since the epoch, the
 * nanosecond of the second and the offset from UTC in seconds, and a bitmap of the rows that are
 * valid. A method does to each valid row what the {@code ZonedDateTime} method of its name does.
 *
 * <p>Results, bitmaps and exceptions are as in {@link InstantVector}. A result takes the zone of
 * the call, whatever zone it had. {@link InstantVector#atZone(ZoneId)} and {@link
 * LocalDateTimeVector#atZone(ZoneId)} make one, and so does {@link #ofLocal(LocalDateTimeVector,
 * ZoneId, long[])}. There is no {@code wrap}, since a caller's offsets might not be the zone's.
 */
public final class ZonedDateTimeVector {

  private static final boolean OFFSET_LOST = Faults.is("zoned.offsetLost");
  private static final boolean ZONE_KEPT = Faults.is("zoned.zoneKept");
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

  /** The number of rows. */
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

  /** The array of the seconds since the epoch itself, not a copy. */
  public long[] secondArray() {
    return second;
  }

  /** The array of the nanoseconds itself, not a copy. */
  public long[] nanoArray() {
    return nano;
  }

  /** The array of the offsets in seconds itself, not a copy. */
  public long[] offsetArray() {
    return offset;
  }

  /** The bitmap itself, not a copy, or null when the object has none and every row is valid. */
  public long[] validArray() {
    return valid;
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
    long[] local = result.secondArray();
    for (int i = 0; i < local.length; i++) {
      local[i] = OFFSET_LOST ? second[i] : second[i] + offset[i];
    }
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

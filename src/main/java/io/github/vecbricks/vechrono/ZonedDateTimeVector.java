/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.ZoneId;
import java.time.zone.ZoneRules;

/**
 * An array of {@code ZonedDateTime}s in one zone: for each row the seconds since the epoch, the
 * nanosecond of the second and the offset from UTC in seconds, and a bitmap of the rows that are
 * valid. A method does to each valid row what the {@code ZonedDateTime} method of its name does.
 *
 * <p>Results, bitmaps and exceptions are as in {@link InstantVector}. A result takes the zone of
 * the call, whatever zone it had. {@link InstantVector#atZone(ZoneId)} and {@link
 * LocalDateTimeVector#atZone(ZoneId)} make one. There is no {@code wrap}, since a caller's offsets
 * might not be the zone's.
 */
public final class ZonedDateTimeVector {

  private static final boolean OFFSET_LOST = Faults.is("zoned.offsetLost");
  private static final boolean GAP_OFFSET_BEFORE = Faults.is("zoned.gapOffsetBefore");
  private static final boolean ZONE_KEPT = Faults.is("zoned.zoneKept");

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
    Rows.requireLength("result", length(), local.length());
    long[] from = local.validArray();
    local.toInstant(rules, second, nano);
    // The offset is asked for at the instant: in a gap it is not the one that gave the instant.
    Rows.Workspace w = Rows.workspace();
    Rows.range(second, from, null, w);
    if (w.least <= w.greatest) {
      w.offsets.choose(rules, w.least, w.greatest);
      w.offsets.toLocal(second, nano, from, offset, nano, w);
    }
    for (int i = 0; i < offset.length; i++) {
      long at = GAP_OFFSET_BEFORE ? local.secondArray()[i] : offset[i];
      offset[i] = at - second[i];
    }
    return finish(from, of);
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
}

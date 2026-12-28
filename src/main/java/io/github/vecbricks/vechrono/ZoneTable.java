/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import io.github.vecbricks.vechrono.ZoneSteps.Unit;
import java.time.Instant;

/**
 * The offsets of a zone from 1900 to 2100 as a table, for a batch of instants that holds more
 * changes than {@link ZoneSteps} does. {@link
 * VChrono#toLocal(jdk.incubator.vector.LongVector, ZoneTable, int[])} takes it.
 *
 * <p><b>Use it</b> for instants from 1900 up to 2100 over more than 8 changes. <b>Do not use it</b>
 * for a few changes, where {@link ZoneSteps} are faster (with 128-bit vectors, measure both for 8),
 * or for instants that {@link #covers} refuses:
 * take {@link VChrono#toLocal(long, ZoneData)} for those. The array types choose by themselves.
 *
 * {@snippet :
 * ZoneData zone = Zones.of(ZoneId.of("Europe/Paris").getRules());
 * VectorSpecies<Long> species = LongVector.SPECIES_PREFERRED;
 * long second = 946_684_800L;  // 2000-01-01T00:00:00Z
 * if (ZoneTable.has(zone)) {
 *   ZoneTable table = ZoneTable.of(zone);
 *   if (table.covers(second, second)) {
 *     int[] scratch = new int[2 * species.length()];
 *     LongVector instant = LongVector.broadcast(species, second);
 *     LongVector local = VChrono.toLocal(instant, table, scratch);
 *   }
 * }
 * }
 *
 * <p>The range is cut into buckets of about six days, each with at most one change of the offset. A
 * bucket is two longs. The first is the instant of its change, or {@code Long.MAX_VALUE}. The
 * second holds the offset before the change in its high half and the one after it in its low half.
 */
public final class ZoneTable {

  static final boolean UNCLAMPED_INDEX = Faults.is("table.unclampedIndex");
  static final boolean HALVES_SWAPPED = Faults.is("table.halvesSwapped");

  /** 1900-01-01T00:00:00Z. */
  private static final long ORIGIN_SECOND = -2_208_988_800L;

  /** 2100-01-01T00:00:00Z. */
  private static final long LIMIT_SECOND = 4_102_444_800L;

  private final Unit unit;

  /** The second of two changes in one bucket, for which there is no table, or {@code null}. */
  private final Instant clash;

  final long[] words;
  final long origin;

  /** An instant's bucket is its distance from the origin, shifted right by this. */
  final int bucketShift;

  /** The greatest bucket, one past those of the range: any lane out of the range may read it. */
  final int lastBucket;

  /**
   * Half a word at the top of a long, shifted right by this, is an offset: in seconds for a table
   * in nanoseconds, and in the table's unit for the others.
   */
  final int offsetShift;

  private ZoneTable(ZoneData zone, Unit unit) {
    this.unit = unit;
    this.origin = ORIGIN_SECOND * unit.perSecond;
    this.bucketShift = switch (unit) {
      case SECONDS -> 19;
      case MICROS -> 39;
      case NANOS -> 49;
    };
    // Half a word holds no offset in microseconds or nanoseconds. It holds units of 64
    // microseconds, which a shift undoes, and for nanoseconds the seconds, which the lookup
    // multiplies.
    this.offsetShift = unit == Unit.MICROS ? 26 : 32;
    long limit = LIMIT_SECOND * unit.perSecond;
    this.lastBucket = (int) ((limit - 1 - origin) >>> bucketShift) + 1;
    this.words = new long[2 * (lastBucket + 1)];
    this.clash = fill(zone.changesAt(ORIGIN_SECOND, LIMIT_SECOND),
        zone.changeOffsets(ORIGIN_SECOND, LIMIT_SECOND));
  }

  private Instant fill(long[] changes, int[] offsets) {
    int next = 0;
    for (int bucket = 0; bucket <= lastBucket; bucket++) {
      boolean change = inBucket(changes, next, bucket);
      words[2 * bucket] = change ? changes[next] * unit.perSecond : Long.MAX_VALUE;
      words[2 * bucket + 1] = word(offsets[next], offsets[change ? next + 1 : next]);
      next += change ? 1 : 0;
      if (inBucket(changes, next, bucket)) {
        return Instant.ofEpochSecond(changes[next]);
      }
    }
    return null;
  }

  private boolean inBucket(long[] changes, int next, int bucket) {
    return next < changes.length && bucketOf(changes[next] * unit.perSecond) == bucket;
  }

  private long word(int before, int after) {
    long half = unit == Unit.MICROS ? unit.perSecond >> 32 - offsetShift : 1;
    return before * half << 32 | after * half & 0xFFFF_FFFFL;
  }

  /** The table of {@code zone}, built or not: {@link ZoneData} keeps it. */
  static ZoneTable build(ZoneData zone, Unit unit) {
    return new ZoneTable(zone, unit);
  }

  /**
   * Whether {@code zone} has a table for instants in seconds. The first call for a zone builds it.
   *
   * @throws IllegalArgumentException if the zone is not served
   */
  public static boolean has(ZoneData zone) {
    ZoneSteps.requireServed(zone);
    return zone.table(Unit.SECONDS).clash == null;
  }

  /** As {@link #has}, for instants in microseconds. */
  public static boolean hasMicros(ZoneData zone) {
    ZoneSteps.requireServed(zone);
    return zone.table(Unit.MICROS).clash == null;
  }

  /**
   * The table for instants in seconds. The first call for an entry builds it, about 190 kB that
   * stays with the entry; a later one returns it. {@link Zones} keeps no entry of a fixed offset,
   * so each entry it gives for one builds a table of its own.
   *
   * @throws IllegalArgumentException if two changes are in one bucket, or the zone is not {@link
   *     ZoneData#served()}
   */
  public static ZoneTable of(ZoneData zone) {
    return existing(zone, Unit.SECONDS);
  }

  /** As {@link #of}, for instants in microseconds. */
  public static ZoneTable ofMicros(ZoneData zone) {
    return existing(zone, Unit.MICROS);
  }

  /** As {@link #has}, for instants of one long of nanoseconds. */
  public static boolean hasNanos(ZoneData zone) {
    ZoneSteps.requireServed(zone);
    return zone.table(Unit.NANOS).clash == null;
  }

  /** As {@link #of}, for instants of one long of nanoseconds. */
  public static ZoneTable ofNanos(ZoneData zone) {
    return existing(zone, Unit.NANOS);
  }

  private static ZoneTable existing(ZoneData zone, Unit unit) {
    ZoneSteps.requireServed(zone);
    ZoneTable table = zone.table(unit);
    if (table.clash != null) {
      throw new IllegalArgumentException(
          "the zone has no table: two changes in one bucket at " + table.clash);
    }
    return table;
  }

  /** The unit of the instants this is for. */
  public Unit unit() {
    return unit;
  }

  /** Whether the table answers every instant from {@code least} to {@code greatest}. */
  public boolean covers(long least, long greatest) {
    return least >= origin && greatest < LIMIT_SECOND * unit.perSecond;
  }

  /** As {@link #covers} of a table in seconds, without one. */
  static boolean coversSeconds(long least, long greatest) {
    return least >= ORIGIN_SECOND && greatest < LIMIT_SECOND;
  }

  /** Whether a table in seconds answers any instant from {@code least} to {@code greatest}. */
  static boolean meetsSeconds(long least, long greatest) {
    return greatest >= ORIGIN_SECOND && least < LIMIT_SECOND;
  }

  /** The bucket of an instant; one out of the range has any bucket of the table. */
  private int bucketOf(long instant) {
    long bucket = (instant - origin) >>> bucketShift;
    return (int) (UNCLAMPED_INDEX ? bucket : Math.min(bucket, lastBucket));
  }

  /** The offset of one instant of the range, in the unit. */
  long offsetAt(long instant) {
    int bucket = bucketOf(instant);
    long word = words[2 * bucket + 1];
    boolean reached = instant >= words[2 * bucket] ^ HALVES_SWAPPED;
    long offset = (reached ? word : word >>> 32) << 32 >> offsetShift;
    return unit == Unit.NANOS ? offset * unit.perSecond : offset;
  }
}

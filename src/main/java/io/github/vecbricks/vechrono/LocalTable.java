/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

/**
 * The offsets of a zone for the local times from 1900 to 2100 as a table: {@link ZoneTable}'s way
 * back, in seconds, for arrays that hold more changes than {@link LocalSteps} does.
 *
 * <p>A change of the offset is not one point of the local line. It has a window: the local times
 * that it skips, a gap, or repeats, an overlap. The window starts at the change's instant plus the
 * lesser of the two offsets and ends before the instant plus the greater.
 *
 * <p>The buckets are those of {@code ZoneTable} in seconds, about six days each. Where that table
 * holds the instant of a change, this one holds the end of its window, and the same word of the
 * offsets before and after it. The start of the window is the end less the difference of the two
 * offsets, so a rule for a gap or for an overlap finds it with no third word. A window may lie over
 * the edge between two buckets, and then both hold it: a local time in the first of them needs the
 * change too. No window is longer than 36 hours, so none meets a third.
 */
final class LocalTable {

  private static final boolean FIRST_BUCKET_ALONE = Faults.is("localTable.firstBucketAlone");
  static final boolean END_FOR_START = Faults.is("localTable.endForStart");

  static final long ORIGIN = ZoneTable.ORIGIN_SECOND;

  /** A local time's bucket is its distance from the origin, shifted right by this. */
  static final int BUCKET_SHIFT = 19;

  /** The greatest bucket, one past those of the years: any row outside them may read it. */
  static final int LAST_BUCKET = (int) ((ZoneTable.LIMIT_SECOND - 1 - ORIGIN) >>> BUCKET_SHIFT) + 1;

  final long[] words = new long[2 * (LAST_BUCKET + 1)];

  /** False if a bucket meets two windows. The zone then has no table, and this one is not read. */
  final boolean complete;

  /** The table of {@code zone}, which is served: {@link ZoneData#localTable} keeps it. */
  LocalTable(ZoneData zone) {
    complete = fill(zone);
  }

  private boolean fill(ZoneData zone) {
    // The windows with a local time of the years, by number: a change up to 18 hours outside them
    // may have one.
    long r = zone.localRank(ORIGIN);
    long until = zone.localStarted(ZoneTable.LIMIT_SECOND - 1);
    for (int bucket = 0; bucket <= LAST_BUCKET; bucket++) {
      long next = ORIGIN + (bucket + 1L << BUCKET_SHIFT);
      boolean window = r < until && zone.loOf(r) < next;
      long end = window ? zone.hiOf(r) : Long.MAX_VALUE;
      words[2 * bucket] = end;
      words[2 * bucket + 1] = (long) zone.secondsOf(r) << 32
          | zone.secondsOf(window ? r + 1 : r) & 0xFFFF_FFFFL;
      if (window && (end <= next || FIRST_BUCKET_ALONE)) {
        r++;
        if (r < until && zone.loOf(r) < next) {
          return false;
        }
      }
    }
    return true;
  }

  /**
   * Where a window that ends at {@code end} starts, if the offset falls there from {@code greater}
   * to {@code lesser}, and otherwise its end. With the offsets before and after a change that is
   * the start of an overlap, and with those after and before it the start of a gap.
   */
  private static long start(long end, long greater, long lesser) {
    return END_FOR_START ? end : end - Math.max(greater - lesser, 0);
  }

  /**
   * The answer by two loads a row, for a JVM of two lanes; {@link ZoneInstants#byGathers} has the
   * same by gathers. A row holds what {@code atZone} gives a local time: the instant by {@code rule}, which
   * is {@code EARLIER}, {@code LATER} or, with {@code preferred}, {@code KEPT}, and the offset that
   * the zone has there, which is the later one for a time in a gap. A row outside the years gets
   * some answer. The results may be the inputs.
   *
   * @param rows how many rows to answer, the first ones of arrays that may be longer
   */
  void rows(Resolve rule, long[] local, long[] preferred, long[] toSecond, long[] toOffset,
      int rows) {
    for (int i = 0; i < rows; i++) {
      long x = local[i];
      int k = 2 * (int) Math.min(x - ORIGIN >>> BUCKET_SHIFT, LAST_BUCKET);
      long end = words[k];
      long before = words[k + 1] >> 32;
      long after = (int) words[k + 1];
      boolean later = rule == Resolve.LATER || rule == Resolve.KEPT && preferred[i] == after;
      long offset = x >= (later ? start(end, before, after) : end) ? after : before;
      toSecond[i] = x - offset;
      toOffset[i] = x >= start(end, after, before) ? after : offset;
    }
  }
}

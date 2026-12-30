/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

/**
 * The offset of each lane from a {@link ZoneTable}, in the table's unit, and the instants and the
 * offsets of local times from a {@link LocalTable}.
 */
final class TableLookup {

  private TableLookup() {}

  /** Two lanes take two loads, since on x86 C2 compiles no gather of two and allocates. */
  static LongVector offset(LongVector x, ZoneTable table, int[] scratch) {
    if (x.length() == 2) {
      requireScratch(scratch, 4);
      return LongVector.broadcast(x.species(), table.offsetAt(x.lane(0)))
          .withLane(1, table.offsetAt(x.lane(1)));
    }
    return gather(x, table, scratch);
  }

  private static void requireScratch(int[] scratch, int ints) {
    if (scratch.length < ints) {
      throw new IllegalArgumentException(
          "scratch holds " + scratch.length + " ints, the species needs " + ints);
    }
  }

  /**
   * By two gathers. A gather takes its indices from an array, and one that is allocated here would
   * cost more than the lookup, so the caller owns {@code scratch}.
   */
  static LongVector gather(LongVector x, ZoneTable table, int[] scratch) {
    VectorSpecies<Integer> ints = ints(x);
    requireScratch(scratch, ints.length());
    words(x, table.origin, table.bucketShift, table.lastBucket, ints).intoArray(scratch, 0);
    VectorSpecies<Long> longs = x.species();
    var change = LongVector.fromArray(longs, table.words, 0, scratch, 0);
    var offsets = LongVector.fromArray(longs, table.words, 1, scratch, 0);
    VectorMask<Long> reached = x.compare(VectorOperators.GE, change);
    LongVector before = offsets.lanewise(VectorOperators.LSHR, 32);
    LongVector half = ZoneTable.HALVES_SWAPPED
        ? offsets.blend(before, reached) : before.blend(offsets, reached);
    LongVector offset = half.lanewise(VectorOperators.LSHL, 32)
        .lanewise(VectorOperators.ASHR, table.offsetShift);
    // A table in nanoseconds holds its offsets in seconds.
    return table.unit() == ZoneSteps.Unit.NANOS
        ? offset.mul(ZoneSteps.Unit.NANOS.perSecond) : offset;
  }

  /** The index of the first word of each lane's bucket, in the low half of the vector. */
  private static IntVector words(
      LongVector x, long origin, int shift, int lastBucket, VectorSpecies<Integer> ints) {
    LongVector bucket = x.sub(origin).lanewise(VectorOperators.LSHR, shift);
    // A lane that is not live may hold any long. Clamped, it reads some bucket and not past them.
    LongVector inside = ZoneTable.UNCLAMPED_INDEX ? bucket : bucket.min(lastBucket);
    return (IntVector) inside.lanewise(VectorOperators.LSHL, 1)
        .convertShape(VectorOperators.L2I, ints, 0);
  }

  /** The ints of the shape of {@code x}. C2 needs a constant, which a lookup by shape is not. */
  private static VectorSpecies<Integer> ints(LongVector x) {
    return switch (x.length()) {
      case 2 -> IntVector.SPECIES_128;
      case 4 -> IntVector.SPECIES_256;
      case 8 -> IntVector.SPECIES_512;
      default -> throw new IllegalArgumentException("no species of " + x.length() + " longs");
    };
  }

  // What LocalTable.rows gives, for a vector of local times: the instants to one array and the
  // offsets to another, from i on. A method for each rule, as in ToInstant. Each gathers the
  // two words of a bucket, the end of its window and the offsets on both sides of it.

  static void earlier(LongVector x, LocalTable table, int[] scratch, long[] toSecond,
      long[] toOffset, int i) {
    buckets(x, scratch);
    var end = LongVector.fromArray(x.species(), table.words, 0, scratch, 0);
    var offsets = LongVector.fromArray(x.species(), table.words, 1, scratch, 0);
    LongVector before = before(offsets);
    LongVector after = after(offsets);
    LongVector offset = reached(x, end, before, after);
    x.sub(offset).intoArray(toSecond, i);
    reached(x, start(end, after, before), offset, after).intoArray(toOffset, i);
  }

  static void later(LongVector x, LocalTable table, int[] scratch, long[] toSecond,
      long[] toOffset, int i) {
    buckets(x, scratch);
    var end = LongVector.fromArray(x.species(), table.words, 0, scratch, 0);
    var offsets = LongVector.fromArray(x.species(), table.words, 1, scratch, 0);
    LongVector before = before(offsets);
    LongVector after = after(offsets);
    LongVector offset = reached(x, start(end, before, after), before, after);
    x.sub(offset).intoArray(toSecond, i);
    reached(x, start(end, after, before), offset, after).intoArray(toOffset, i);
  }

  /** An overlap counts from its start where the offset after it is the one preferred. */
  static void kept(LongVector x, LongVector preferred, LocalTable table, int[] scratch,
      long[] toSecond, long[] toOffset, int i) {
    buckets(x, scratch);
    var end = LongVector.fromArray(x.species(), table.words, 0, scratch, 0);
    var offsets = LongVector.fromArray(x.species(), table.words, 1, scratch, 0);
    LongVector before = before(offsets);
    LongVector after = after(offsets);
    VectorMask<Long> wanted = preferred.compare(VectorOperators.EQ, after);
    LongVector offset =
        reached(x, end.blend(start(end, before, after), wanted), before, after);
    x.sub(offset).intoArray(toSecond, i);
    reached(x, start(end, after, before), offset, after).intoArray(toOffset, i);
  }

  private static void buckets(LongVector local, int[] scratch) {
    VectorSpecies<Integer> ints = ints(local);
    requireScratch(scratch, ints.length());
    words(local, LocalTable.ORIGIN, LocalTable.BUCKET_SHIFT, LocalTable.LAST_BUCKET, ints)
        .intoArray(scratch, 0);
  }

  private static LongVector before(LongVector offsets) {
    return offsets.lanewise(VectorOperators.ASHR, 32);
  }

  private static LongVector after(LongVector offsets) {
    return offsets.lanewise(VectorOperators.LSHL, 32).lanewise(VectorOperators.ASHR, 32);
  }

  /** As {@code LocalTable.start}, for each lane. */
  private static LongVector start(LongVector end, LongVector greater, LongVector lesser) {
    return LocalTable.END_FOR_START ? end : end.sub(greater.sub(lesser).max(0));
  }

  /** {@code after} where the lane has reached {@code from}, else {@code before}. */
  private static LongVector reached(
      LongVector x, LongVector from, LongVector before, LongVector after) {
    return before.blend(after, x.compare(VectorOperators.GE, from));
  }

  /** By one load a lane, for a host whose gather is slow or not compiled. */
  static LongVector scalarLoads(LongVector x, ZoneTable table, long[] scratch) {
    int lanes = x.length();
    if (scratch.length < lanes) {
      throw new IllegalArgumentException(
          "scratch holds " + scratch.length + " longs, the species needs " + lanes);
    }
    x.intoArray(scratch, 0);
    for (int i = 0; i < lanes; i++) {
      scratch[i] = table.offsetAt(scratch[i]);
    }
    return LongVector.fromArray(x.species(), scratch, 0);
  }
}

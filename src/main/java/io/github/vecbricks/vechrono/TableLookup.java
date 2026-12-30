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

  /**
   * The offsets of an array of local times from a {@link LocalTable}. A bucket's first word is the
   * end of its window and the second holds the offsets on both sides of it.
   *
   * <p>Each loop has one result, and its steps are written in place: where C2 leaves a call in a
   * loop, the vectors that go in and out of it are objects.
   */
  @SuppressWarnings("serial")
  static final class Loops extends NotInlined {

    private static final VectorSpecies<Integer> INTS = Rows.SPECIES.withLanes(int.class);

    /**
     * The offset after a window from its end on, and before it until then. With -1 for {@code
     * overlap} an overlap counts from its start, and with -1 for {@code gap} a gap does; else 0.
     */
    static void offsets(long[] local, LocalTable table, int[] scratch, long overlap, long gap,
        long[] to, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        LongVector x = LongVector.fromArray(Rows.SPECIES, local, i);
        LongVector bucket = x.sub(LocalTable.ORIGIN)
            .lanewise(VectorOperators.LSHR, LocalTable.BUCKET_SHIFT);
        // A row that is not valid may hold any long.
        LongVector inside = ZoneTable.UNCLAMPED_INDEX ? bucket : bucket.min(LocalTable.LAST_BUCKET);
        ((IntVector) inside.lanewise(VectorOperators.LSHL, 1)
            .convertShape(VectorOperators.L2I, INTS, 0)).intoArray(scratch, 0);
        LongVector from = LongVector.fromArray(Rows.SPECIES, table.words, 0, scratch, 0);
        LongVector offsets = LongVector.fromArray(Rows.SPECIES, table.words, 1, scratch, 0);
        LongVector before = offsets.lanewise(VectorOperators.ASHR, 32);
        LongVector after =
            offsets.lanewise(VectorOperators.LSHL, 32).lanewise(VectorOperators.ASHR, 32);
        from = from.sub(before.sub(after).max(0).and(overlap))
            .sub(after.sub(before).max(0).and(gap));
        before.blend(after, x.compare(VectorOperators.GE, from)).intoArray(to, i);
      }
    }

    /** The same, where an overlap counts from its start if the offset after it is preferred. */
    static void kept(long[] local, long[] preferred, LocalTable table, int[] scratch, long gap,
        long[] to, int end) {
      long overlap = LocalTable.END_FOR_START ? 0 : -1;
      for (int i = 0; i < end; i += Rows.LANES) {
        LongVector x = LongVector.fromArray(Rows.SPECIES, local, i);
        LongVector bucket = x.sub(LocalTable.ORIGIN)
            .lanewise(VectorOperators.LSHR, LocalTable.BUCKET_SHIFT);
        LongVector inside = ZoneTable.UNCLAMPED_INDEX ? bucket : bucket.min(LocalTable.LAST_BUCKET);
        ((IntVector) inside.lanewise(VectorOperators.LSHL, 1)
            .convertShape(VectorOperators.L2I, INTS, 0)).intoArray(scratch, 0);
        LongVector from = LongVector.fromArray(Rows.SPECIES, table.words, 0, scratch, 0);
        LongVector offsets = LongVector.fromArray(Rows.SPECIES, table.words, 1, scratch, 0);
        LongVector before = offsets.lanewise(VectorOperators.ASHR, 32);
        LongVector after =
            offsets.lanewise(VectorOperators.LSHL, 32).lanewise(VectorOperators.ASHR, 32);
        VectorMask<Long> wanted =
            LongVector.fromArray(Rows.SPECIES, preferred, i).compare(VectorOperators.EQ, after);
        from = from.blend(from.sub(before.sub(after).max(0).and(overlap)), wanted)
            .sub(after.sub(before).max(0).and(gap));
        before.blend(after, x.compare(VectorOperators.GE, from)).intoArray(to, i);
      }
    }
  }
}

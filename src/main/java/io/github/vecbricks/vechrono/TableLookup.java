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

/** The offset of each lane from a {@link ZoneTable}, in the table's unit. */
final class TableLookup {

  private TableLookup() {}

  /** The form that the host compiles: C2 has no gather of two lanes, and two loads are cheap. */
  static LongVector offset(LongVector x, ZoneTable table, int[] scratch) {
    if (x.length() == 2) {
      requireScratch(scratch, 4);
      return LongVector.broadcast(x.species(), table.offsetAt(x.lane(0)))
          .withLane(1, table.offsetAt(x.lane(1)));
    }
    return table.unit() == ZoneSteps.Unit.NANOS
        ? gatherNanos(x, table, scratch) : gather(x, table, scratch);
  }

  private static void requireScratch(int[] scratch, int ints) {
    if (scratch.length < ints) {
      throw new IllegalArgumentException(
          "scratch holds " + scratch.length + " ints, the species needs " + ints);
    }
  }

  /**
   * For a table in nanoseconds. Both factors fit 32 bits, so the product is one instruction where a
   * whole multiplication of longs is several.
   */
  private static LongVector gatherNanos(LongVector x, ZoneTable table, int[] scratch) {
    return gather(x, table, scratch).mul(ZoneSteps.Unit.NANOS.perSecond);
  }

  /**
   * By two gathers. A gather takes its indices from an array, and one that is allocated here would
   * cost more than the lookup, so the caller owns {@code scratch}. For a table in nanoseconds the
   * offset is in seconds.
   */
  static LongVector gather(LongVector x, ZoneTable table, int[] scratch) {
    VectorSpecies<Integer> ints = ints(x);
    requireScratch(scratch, ints.length());
    words(x, table, ints).intoArray(scratch, 0);
    VectorSpecies<Long> longs = x.species();
    var change = LongVector.fromArray(longs, table.words, 0, scratch, 0);
    var offsets = LongVector.fromArray(longs, table.words, 1, scratch, 0);
    VectorMask<Long> reached = x.compare(VectorOperators.GE, change);
    LongVector before = offsets.lanewise(VectorOperators.LSHR, 32);
    LongVector half = ZoneTable.HALVES_SWAPPED
        ? offsets.blend(before, reached) : before.blend(offsets, reached);
    return half.lanewise(VectorOperators.LSHL, 32)
        .lanewise(VectorOperators.ASHR, table.offsetShift);
  }

  /** The index of the first word of each lane's bucket, in the low half of the vector. */
  private static IntVector words(LongVector x, ZoneTable table, VectorSpecies<Integer> ints) {
    LongVector bucket = x.sub(table.origin).lanewise(VectorOperators.LSHR, table.bucketShift);
    // A lane that is not live may hold any long. Clamped, it reads some bucket and not past them.
    LongVector inside = ZoneTable.UNCLAMPED_INDEX ? bucket : bucket.min(table.lastBucket);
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
}

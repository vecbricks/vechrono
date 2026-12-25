/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;

/** A local time to its instant by steps, one method a rule. */
final class ToInstant {

  private static final boolean GAP_END_AS_EARLIER = Faults.is("toInstant.gapEndAsEarlier");
  private static final boolean KEPT_IGNORED = Faults.is("toInstant.keptIgnored");

  private static final boolean NO_MASK_OFF_BY_ONE = Faults.is("toInstant.noMaskOffByOne");

  private ToInstant() {}

  // C2 inlines a method of at most 325 bytes of code into a hot loop, and stops inlining when a
  // loop's graph is too large. A caller's vector is an object past either limit, so each method
  // here follows one value through the steps. C2 finds the compares that two of them share.

  // Each rule has two arms that give the same lanes. The one with no mask is for two lanes on x86,
  // as in ToLocal, and only for steps that are noMaskExact.

  static LongVector earlier(LongVector x, LocalSteps s) {
    return earlier(x, s, noMask(x, s));
  }

  static LongVector earlier(LongVector x, LocalSteps s, boolean noMask) {
    return x.sub(noMask ? earlierOffsetNoMask(x, s) : earlierOffset(x, s));
  }

  /**
   * A local time in a gap is the instant of the gap's end. Past the last window a lane has reached,
   * the greater of that window's end and the local time is the local time itself.
   */
  static LongVector gapEnd(LongVector x, LocalSteps s) {
    return gapEnd(x, s, noMask(x, s));
  }

  static LongVector gapEnd(LongVector x, LocalSteps s, boolean noMask) {
    return GAP_END_AS_EARLIER ? earlier(x, s, noMask)
        : noMask ? x.max(endNoMask(x, s)).sub(laterOffsetNoMask(x, s))
        : x.max(end(x, s)).sub(laterOffset(x, s));
  }

  /** The lanes in a gap: those before the end of the last window they have reached. */
  static VectorMask<Long> insideGap(LongVector x, LocalSteps s) {
    return x.compare(VectorOperators.LT, noMask(x, s) ? endNoMask(x, s) : end(x, s));
  }

  /**
   * As {@link #earlier}, and a local time in an overlap takes the later offset if it is the one
   * kept. Past the last window a lane has reached, the two offsets are equal.
   */
  static LongVector kept(LongVector x, LongVector kept, LocalSteps s) {
    return kept(x, kept, s, noMask(x, s));
  }

  static LongVector kept(LongVector x, LongVector kept, LocalSteps s, boolean noMask) {
    if (noMask) {
      LongVector offset = earlierOffsetNoMask(x, s);
      return x.sub(KEPT_IGNORED ? offset : laterIfKept(offset, laterOffsetNoMask(x, s), kept));
    }
    LongVector offset = earlierOffset(x, s);
    LongVector later = laterOffset(x, s);
    return x.sub(KEPT_IGNORED ? offset
        : offset.blend(later, later.compare(VectorOperators.EQ, kept)));
  }

  // A lane has reached a window at its lo and is past it at its hi. The steps of GAP_END have
  // lo = hi for an overlap, and those of KEPT for a gap.

  /** The offset after the last window a lane is past. */
  private static LongVector earlierOffset(LongVector x, LocalSteps s) {
    LongVector offset = x.broadcast(s.base);
    if (s.count() > 0) {
      offset = from(offset, x, s.hi0, s.after0);
      offset = from(offset, x, s.hi1, s.after1);
    }
    if (s.count() == 8) {
      offset = from(offset, x, s.hi2, s.after2);
      offset = from(offset, x, s.hi3, s.after3);
      offset = from(offset, x, s.hi4, s.after4);
      offset = from(offset, x, s.hi5, s.after5);
      offset = from(offset, x, s.hi6, s.after6);
      offset = from(offset, x, s.hi7, s.after7);
    }
    return offset;
  }

  /** The offset after the last window a lane has reached. */
  private static LongVector laterOffset(LongVector x, LocalSteps s) {
    LongVector offset = x.broadcast(s.base);
    if (s.count() > 0) {
      offset = from(offset, x, s.lo0, s.after0);
      offset = from(offset, x, s.lo1, s.after1);
    }
    if (s.count() == 8) {
      offset = from(offset, x, s.lo2, s.after2);
      offset = from(offset, x, s.lo3, s.after3);
      offset = from(offset, x, s.lo4, s.after4);
      offset = from(offset, x, s.lo5, s.after5);
      offset = from(offset, x, s.lo6, s.after6);
      offset = from(offset, x, s.lo7, s.after7);
    }
    return offset;
  }

  /** The end of the last window a lane has reached, or the least long. */
  private static LongVector end(LongVector x, LocalSteps s) {
    LongVector end = x.broadcast(Long.MIN_VALUE);
    if (s.count() > 0) {
      end = from(end, x, s.lo0, s.hi0);
      end = from(end, x, s.lo1, s.hi1);
    }
    if (s.count() == 8) {
      end = from(end, x, s.lo2, s.hi2);
      end = from(end, x, s.lo3, s.hi3);
      end = from(end, x, s.lo4, s.hi4);
      end = from(end, x, s.lo5, s.hi5);
      end = from(end, x, s.lo6, s.hi6);
      end = from(end, x, s.lo7, s.hi7);
    }
    return end;
  }

  private static boolean noMask(LongVector x, LocalSteps s) {
    return ToLocal.X86 && x.length() == 2 && s.noMaskExact;
  }

  /** {@code value} in the lanes that are at {@code threshold} or past it. */
  private static LongVector from(LongVector so, LongVector x, long threshold, long value) {
    return so.blend(value, x.compare(VectorOperators.GE, threshold));
  }

  // The arm with no mask. Its steps are written out again, since the numbers that a shared method
  // would read for this arm alone count against C2's limit in the other.

  private static LongVector earlierOffsetNoMask(LongVector x, LocalSteps s) {
    LongVector offset = x.broadcast(s.base);
    if (s.count() > 0) {
      offset = add(offset, x, s.hi0, s.base, s.after0);
      offset = add(offset, x, s.hi1, s.after0, s.after1);
    }
    if (s.count() == 8) {
      offset = add(offset, x, s.hi2, s.after1, s.after2);
      offset = add(offset, x, s.hi3, s.after2, s.after3);
      offset = add(offset, x, s.hi4, s.after3, s.after4);
      offset = add(offset, x, s.hi5, s.after4, s.after5);
      offset = add(offset, x, s.hi6, s.after5, s.after6);
      offset = add(offset, x, s.hi7, s.after6, s.after7);
    }
    return offset;
  }

  private static LongVector laterOffsetNoMask(LongVector x, LocalSteps s) {
    LongVector offset = x.broadcast(s.base);
    if (s.count() > 0) {
      offset = add(offset, x, s.lo0, s.base, s.after0);
      offset = add(offset, x, s.lo1, s.after0, s.after1);
    }
    if (s.count() == 8) {
      offset = add(offset, x, s.lo2, s.after1, s.after2);
      offset = add(offset, x, s.lo3, s.after2, s.after3);
      offset = add(offset, x, s.lo4, s.after3, s.after4);
      offset = add(offset, x, s.lo5, s.after4, s.after5);
      offset = add(offset, x, s.lo6, s.after5, s.after6);
      offset = add(offset, x, s.lo7, s.after6, s.after7);
    }
    return offset;
  }

  private static LongVector endNoMask(LongVector x, LocalSteps s) {
    LongVector end = x.broadcast(Long.MIN_VALUE);
    if (s.count() > 0) {
      end = add(end, x, s.lo0, Long.MIN_VALUE, s.hi0);
      end = add(end, x, s.lo1, s.hi0, s.hi1);
    }
    if (s.count() == 8) {
      end = add(end, x, s.lo2, s.hi1, s.hi2);
      end = add(end, x, s.lo3, s.hi2, s.hi3);
      end = add(end, x, s.lo4, s.hi3, s.hi4);
      end = add(end, x, s.lo5, s.hi4, s.hi5);
      end = add(end, x, s.lo6, s.hi5, s.hi6);
      end = add(end, x, s.lo7, s.hi6, s.hi7);
    }
    return end;
  }

  /**
   * {@code value} in the lanes that are at {@code threshold} or past it, all of which hold {@code
   * before}: they grow by the difference, under the sign of {@code threshold - 1 - x}.
   */
  private static LongVector add(
      LongVector so, LongVector x, long threshold, long before, long value) {
    return so.add(sign(x, threshold).and(value - before));
  }

  private static LongVector sign(LongVector x, long threshold) {
    return x.broadcast(NO_MASK_OFF_BY_ONE ? threshold : threshold - 1).sub(x)
        .lanewise(VectorOperators.ASHR, Long.SIZE - 1);
  }

  /** {@code offset}, or {@code later} in the lanes where it equals {@code kept}. */
  private static LongVector laterIfKept(LongVector offset, LongVector later, LongVector kept) {
    LongVector apart = later.lanewise(VectorOperators.XOR, kept);
    LongVector differs = apart.or(apart.neg()).lanewise(VectorOperators.ASHR, Long.SIZE - 1);
    return later.add(offset.sub(later).and(differs));
  }
}

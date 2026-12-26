/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static jdk.incubator.vector.VectorOperators.ASHR;
import static jdk.incubator.vector.VectorOperators.GE;

import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;

/** A local time to its instant by steps, one method a rule. */
final class ToInstant {

  private static final boolean GAP_END_AS_EARLIER = Faults.is("toInstant.gapEndAsEarlier");
  private static final boolean GAP_OFFSET_BEFORE = Faults.is("toInstant.gapOffsetBefore");
  private static final boolean KEPT_IGNORED = Faults.is("toInstant.keptIgnored");

  private static final boolean NO_MASK_OFF_BY_ONE = Faults.is("toInstant.noMaskOffByOne");

  private ToInstant() {}

  // C2 inlines a method of at most 325 bytes of code into a hot loop, and stops inlining when the
  // graph of what it compiles, the caller's other loops included, is too large. A caller's vector
  // is an object past either limit. So a method here follows one value through the steps, or two
  // that share their compares: two values in two methods take more of the graph, and C2 may inline
  // the first of them alone. A step is written in place and is no method, for the reason that
  // ToLocal gives.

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
        : gapEndByMasks(x, s);
  }

  /**
   * As {@code x.max(end(x, s)).sub(laterOffset(x, s))}, with one compare a step for the two. Its
   * code is 323 bytes.
   */
  private static LongVector gapEndByMasks(LongVector x, LocalSteps s) {
    LongVector end = x.broadcast(Long.MIN_VALUE);
    LongVector offset = x.broadcast(s.base);
    VectorMask<Long> reached;
    if (s.count() > 0) {
      reached = x.compare(GE, s.lo0);
      end = end.blend(s.hi0, reached);
      offset = offset.blend(s.after0, reached);
      reached = x.compare(GE, s.lo1);
      end = end.blend(s.hi1, reached);
      offset = offset.blend(s.after1, reached);
    }
    if (s.count() == 8) {
      reached = x.compare(GE, s.lo2);
      end = end.blend(s.hi2, reached);
      offset = offset.blend(s.after2, reached);
      reached = x.compare(GE, s.lo3);
      end = end.blend(s.hi3, reached);
      offset = offset.blend(s.after3, reached);
      reached = x.compare(GE, s.lo4);
      end = end.blend(s.hi4, reached);
      offset = offset.blend(s.after4, reached);
      reached = x.compare(GE, s.lo5);
      end = end.blend(s.hi5, reached);
      offset = offset.blend(s.after5, reached);
      reached = x.compare(GE, s.lo6);
      end = end.blend(s.hi6, reached);
      offset = offset.blend(s.after6, reached);
      reached = x.compare(GE, s.lo7);
      end = end.blend(s.hi7, reached);
      offset = offset.blend(s.after7, reached);
    }
    return x.max(end).sub(offset);
  }

  /**
   * The offset that a local time has once {@code java.time} has moved it out of a gap: the one
   * after the gap, which {@link #earlier} does not take. It is not read at the instant, since the
   * offset may change again before the moved time. The steps are those of {@link Resolve#GAP_END},
   * where the window of an overlap is empty.
   */
  static LongVector offset(LongVector x, LocalSteps s) {
    boolean noMask = noMask(x, s);
    return GAP_OFFSET_BEFORE ? x.sub(earlier(x, s, noMask))
        : noMask ? laterOffsetNoMask(x, s) : laterOffset(x, s);
  }

  /** The lanes in a gap: those before the end of the last window they have reached. */
  static VectorMask<Long> insideGap(LongVector x, LocalSteps s) {
    return insideGap(x, s, noMask(x, s));
  }

  static VectorMask<Long> insideGap(LongVector x, LocalSteps s, boolean noMask) {
    return x.compare(VectorOperators.LT, noMask ? endNoMask(x, s) : end(x, s));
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
      offset = offset.blend(s.after0, x.compare(GE, s.hi0));
      offset = offset.blend(s.after1, x.compare(GE, s.hi1));
    }
    if (s.count() == 8) {
      offset = offset.blend(s.after2, x.compare(GE, s.hi2));
      offset = offset.blend(s.after3, x.compare(GE, s.hi3));
      offset = offset.blend(s.after4, x.compare(GE, s.hi4));
      offset = offset.blend(s.after5, x.compare(GE, s.hi5));
      offset = offset.blend(s.after6, x.compare(GE, s.hi6));
      offset = offset.blend(s.after7, x.compare(GE, s.hi7));
    }
    return offset;
  }

  /** The offset after the last window a lane has reached. */
  private static LongVector laterOffset(LongVector x, LocalSteps s) {
    LongVector offset = x.broadcast(s.base);
    if (s.count() > 0) {
      offset = offset.blend(s.after0, x.compare(GE, s.lo0));
      offset = offset.blend(s.after1, x.compare(GE, s.lo1));
    }
    if (s.count() == 8) {
      offset = offset.blend(s.after2, x.compare(GE, s.lo2));
      offset = offset.blend(s.after3, x.compare(GE, s.lo3));
      offset = offset.blend(s.after4, x.compare(GE, s.lo4));
      offset = offset.blend(s.after5, x.compare(GE, s.lo5));
      offset = offset.blend(s.after6, x.compare(GE, s.lo6));
      offset = offset.blend(s.after7, x.compare(GE, s.lo7));
    }
    return offset;
  }

  /** The end of the last window a lane has reached, or the least long. */
  private static LongVector end(LongVector x, LocalSteps s) {
    LongVector end = x.broadcast(Long.MIN_VALUE);
    if (s.count() > 0) {
      end = end.blend(s.hi0, x.compare(GE, s.lo0));
      end = end.blend(s.hi1, x.compare(GE, s.lo1));
    }
    if (s.count() == 8) {
      end = end.blend(s.hi2, x.compare(GE, s.lo2));
      end = end.blend(s.hi3, x.compare(GE, s.lo3));
      end = end.blend(s.hi4, x.compare(GE, s.lo4));
      end = end.blend(s.hi5, x.compare(GE, s.lo5));
      end = end.blend(s.hi6, x.compare(GE, s.lo6));
      end = end.blend(s.hi7, x.compare(GE, s.lo7));
    }
    return end;
  }

  private static boolean noMask(LongVector x, LocalSteps s) {
    return ToLocal.X86 && x.length() == 2 && s.noMaskExact;
  }

  // The arm with no mask: a value grows by a step's difference under the sign of
  // threshold - (x + 1).

  private static LongVector earlierOffsetNoMask(LongVector x, LocalSteps s) {
    LongVector next = x.add(NO_MASK_OFF_BY_ONE ? 0 : 1);
    LongVector offset = x.broadcast(s.base);
    if (s.count() > 0) {
      offset = offset.add(x.broadcast(s.hi0).sub(next).lanewise(ASHR, 63).and(s.d0));
      offset = offset.add(x.broadcast(s.hi1).sub(next).lanewise(ASHR, 63).and(s.d1));
    }
    if (s.count() == 8) {
      offset = offset.add(x.broadcast(s.hi2).sub(next).lanewise(ASHR, 63).and(s.d2));
      offset = offset.add(x.broadcast(s.hi3).sub(next).lanewise(ASHR, 63).and(s.d3));
      offset = offset.add(x.broadcast(s.hi4).sub(next).lanewise(ASHR, 63).and(s.d4));
      offset = offset.add(x.broadcast(s.hi5).sub(next).lanewise(ASHR, 63).and(s.d5));
      offset = offset.add(x.broadcast(s.hi6).sub(next).lanewise(ASHR, 63).and(s.d6));
      offset = offset.add(x.broadcast(s.hi7).sub(next).lanewise(ASHR, 63).and(s.d7));
    }
    return offset;
  }

  private static LongVector laterOffsetNoMask(LongVector x, LocalSteps s) {
    LongVector next = x.add(NO_MASK_OFF_BY_ONE ? 0 : 1);
    LongVector offset = x.broadcast(s.base);
    if (s.count() > 0) {
      offset = offset.add(x.broadcast(s.lo0).sub(next).lanewise(ASHR, 63).and(s.d0));
      offset = offset.add(x.broadcast(s.lo1).sub(next).lanewise(ASHR, 63).and(s.d1));
    }
    if (s.count() == 8) {
      offset = offset.add(x.broadcast(s.lo2).sub(next).lanewise(ASHR, 63).and(s.d2));
      offset = offset.add(x.broadcast(s.lo3).sub(next).lanewise(ASHR, 63).and(s.d3));
      offset = offset.add(x.broadcast(s.lo4).sub(next).lanewise(ASHR, 63).and(s.d4));
      offset = offset.add(x.broadcast(s.lo5).sub(next).lanewise(ASHR, 63).and(s.d5));
      offset = offset.add(x.broadcast(s.lo6).sub(next).lanewise(ASHR, 63).and(s.d6));
      offset = offset.add(x.broadcast(s.lo7).sub(next).lanewise(ASHR, 63).and(s.d7));
    }
    return offset;
  }

  private static LongVector endNoMask(LongVector x, LocalSteps s) {
    LongVector next = x.add(NO_MASK_OFF_BY_ONE ? 0 : 1);
    LongVector end = x.broadcast(Long.MIN_VALUE);
    if (s.count() > 0) {
      end = end.add(x.broadcast(s.lo0).sub(next).lanewise(ASHR, 63).and(s.h0));
      end = end.add(x.broadcast(s.lo1).sub(next).lanewise(ASHR, 63).and(s.h1));
    }
    if (s.count() == 8) {
      end = end.add(x.broadcast(s.lo2).sub(next).lanewise(ASHR, 63).and(s.h2));
      end = end.add(x.broadcast(s.lo3).sub(next).lanewise(ASHR, 63).and(s.h3));
      end = end.add(x.broadcast(s.lo4).sub(next).lanewise(ASHR, 63).and(s.h4));
      end = end.add(x.broadcast(s.lo5).sub(next).lanewise(ASHR, 63).and(s.h5));
      end = end.add(x.broadcast(s.lo6).sub(next).lanewise(ASHR, 63).and(s.h6));
      end = end.add(x.broadcast(s.lo7).sub(next).lanewise(ASHR, 63).and(s.h7));
    }
    return end;
  }

  /** {@code offset}, or {@code later} in the lanes where it equals {@code kept}. */
  private static LongVector laterIfKept(LongVector offset, LongVector later, LongVector kept) {
    LongVector apart = later.lanewise(VectorOperators.XOR, kept);
    LongVector differs = apart.or(apart.neg()).lanewise(VectorOperators.ASHR, Long.SIZE - 1);
    return later.add(offset.sub(later).and(differs));
  }
}

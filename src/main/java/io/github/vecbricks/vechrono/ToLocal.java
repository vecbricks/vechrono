/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.util.Set;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorOperators;

/** An instant to its local time by steps, in two arms that give the same lanes. */
final class ToLocal {

  private static final boolean GT_FOR_GE = Faults.is("toLocal.gtForGe");
  private static final boolean DELTA_SIGN = Faults.is("toLocal.deltaSign");
  private static final boolean NO_MASK_OFF_BY_ONE = Faults.is("toLocal.noMaskOffByOne");

  private static final boolean X86 =
      Set.of("amd64", "x86_64").contains(System.getProperty("os.arch"));

  private ToLocal() {}

  // C2 inlines a method of at most 325 bytes of code into a hot loop, and stops inlining when a
  // loop's graph is too large. A caller's vector is an object past either limit, so each method
  // here is small and has as few operations a step as it can.

  /**
   * The offset of each lane, by the faster arm of this host. C2 has no instructions for a mask of
   * two long lanes on x86 and makes each an object there, so two lanes take the arm with no mask
   * where it is exact.
   */
  static LongVector offset(LongVector x, ZoneSteps s) {
    return X86 && x.length() == 2 && s.noMaskExact() ? noMaskOffset(x, s) : maskedOffset(x, s);
  }

  /**
   * Each step puts the offset after its change into the lanes that have reached it, the changes
   * rising. A masked add of the difference gives the same lanes and is slower.
   */
  static LongVector maskedOffset(LongVector x, ZoneSteps s) {
    LongVector offset = x.broadcast(s.base);
    if (s.count() > 0) {
      offset = maskedStep(offset, x, s.at0, s.after0);
      offset = maskedStep(offset, x, s.at1, s.after1);
    }
    if (s.count() == 8) {
      offset = maskedStep(offset, x, s.at2, s.after2);
      offset = maskedStep(offset, x, s.at3, s.after3);
      offset = maskedStep(offset, x, s.at4, s.after4);
      offset = maskedStep(offset, x, s.at5, s.after5);
      offset = maskedStep(offset, x, s.at6, s.after6);
      offset = maskedStep(offset, x, s.at7, s.after7);
    }
    return offset;
  }

  private static LongVector maskedStep(LongVector offset, LongVector x, long at, long after) {
    var reached = x.compare(GT_FOR_GE ? VectorOperators.GT : VectorOperators.GE, at);
    return offset.blend(after, reached);
  }

  /**
   * The offset grows by a step's difference under the sign of {@code at - 1 - x}, with no mask.
   * That difference must be a long, which {@link ZoneSteps#noMaskExact()} says. A step that
   * stands for no change adds 0 whatever the sign.
   */
  static LongVector noMaskOffset(LongVector x, ZoneSteps s) {
    LongVector offset = x.broadcast(s.base);
    if (s.count() > 0) {
      offset = noMaskStep(offset, x, s.at0, s.d0);
      offset = noMaskStep(offset, x, s.at1, s.d1);
    }
    if (s.count() == 8) {
      offset = noMaskStep(offset, x, s.at2, s.d2);
      offset = noMaskStep(offset, x, s.at3, s.d3);
      offset = noMaskStep(offset, x, s.at4, s.d4);
      offset = noMaskStep(offset, x, s.at5, s.d5);
      offset = noMaskStep(offset, x, s.at6, s.d6);
      offset = noMaskStep(offset, x, s.at7, s.d7);
    }
    return offset;
  }

  private static LongVector noMaskStep(LongVector offset, LongVector x, long at, long delta) {
    LongVector sign = x.broadcast(NO_MASK_OFF_BY_ONE ? at : at - 1).sub(x)
        .lanewise(VectorOperators.ASHR, Long.SIZE - 1);
    return offset.add(sign.and(DELTA_SIGN ? -delta : delta));
  }
}

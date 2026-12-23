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

  /**
   * The faster arm of this host. C2 has no instructions for a mask of two long lanes on x86 and
   * makes each an object there, so two lanes take the arm with no mask where it is exact.
   */
  static LongVector dispatch(LongVector x, ZoneSteps s) {
    return X86 && x.length() == 2 && s.noMaskExact() ? noMask(x, s) : masked(x, s);
  }

  /** The offset grows by a step's difference in the lanes that have reached its change. */
  static LongVector masked(LongVector x, ZoneSteps s) {
    LongVector offset = x.broadcast(s.base);
    if (s.count() > 0) {
      offset = maskedStep(offset, x, s.at0, s.d0);
      offset = maskedStep(offset, x, s.at1, s.d1);
    }
    if (s.count() == 8) {
      offset = maskedStep(offset, x, s.at2, s.d2);
      offset = maskedStep(offset, x, s.at3, s.d3);
      offset = maskedStep(offset, x, s.at4, s.d4);
      offset = maskedStep(offset, x, s.at5, s.d5);
      offset = maskedStep(offset, x, s.at6, s.d6);
      offset = maskedStep(offset, x, s.at7, s.d7);
    }
    return x.add(offset);
  }

  private static LongVector maskedStep(LongVector offset, LongVector x, long at, long delta) {
    var reached = x.compare(GT_FOR_GE ? VectorOperators.GT : VectorOperators.GE, at);
    return offset.add(DELTA_SIGN ? -delta : delta, reached);
  }

  /**
   * As {@link #masked}, with the sign of {@code at - 1 - x} for the mask. That difference must be a
   * long, which {@link ZoneSteps#noMaskExact()} says. A step that stands for no change adds 0
   * whatever the sign.
   */
  static LongVector noMask(LongVector x, ZoneSteps s) {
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
    return x.add(offset);
  }

  private static LongVector noMaskStep(LongVector offset, LongVector x, long at, long delta) {
    LongVector sign = x.broadcast(NO_MASK_OFF_BY_ONE ? at : at - 1).sub(x)
        .lanewise(VectorOperators.ASHR, Long.SIZE - 1);
    return offset.add(sign.and(delta));
  }
}

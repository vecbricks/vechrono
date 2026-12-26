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

import java.util.List;
import java.util.Set;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorOperators;

/** An instant to its local time by steps, in two arms that give the same lanes. */
final class ToLocal {

  private static final boolean GT_FOR_GE = Faults.is("toLocal.gtForGe");
  private static final boolean NO_MASK_OFF_BY_ONE = Faults.is("toLocal.noMaskOffByOne");

  static final boolean X86 =
      Set.of("amd64", "x86_64").contains(System.getProperty("os.arch"));

  // C2 makes calls, not instructions, of a compare or a blend if the class of the mask is not
  // initialized when it starts to compile, and the JVM may keep that code. The steps of a range
  // with no change make no mask, so a compile that begins as the first range with a change does
  // would be early. No mask is made here, since C2 asks for the class alone.
  static {
    for (var species : List.of(LongVector.SPECIES_128, LongVector.SPECIES_256,
        LongVector.SPECIES_512, LongVector.SPECIES_PREFERRED)) {
      Class<?> mask = species.maskType();
      try {
        Class.forName(mask.getName(), true, mask.getClassLoader());
      } catch (ClassNotFoundException e) {
        throw new AssertionError(e);
      }
    }
  }

  private ToLocal() {}

  // C2 inlines a method of at most 325 bytes of code into a hot loop, and stops inlining when a
  // loop's graph is too large. A caller's vector is an object past either limit, so each method
  // here is small and has as few operations a step as it can. Nor is a step a method: once it is
  // compiled on its own, C2 calls it where the profile says that a step seldom runs, as after
  // ranges with fewer steps, and each vector is an object for that call.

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
    var reached = GT_FOR_GE ? VectorOperators.GT : VectorOperators.GE;
    LongVector offset = x.broadcast(s.base);
    if (s.count() > 0) {
      offset = offset.blend(s.after0, x.compare(reached, s.at0));
      offset = offset.blend(s.after1, x.compare(reached, s.at1));
    }
    if (s.count() == 8) {
      offset = offset.blend(s.after2, x.compare(reached, s.at2));
      offset = offset.blend(s.after3, x.compare(reached, s.at3));
      offset = offset.blend(s.after4, x.compare(reached, s.at4));
      offset = offset.blend(s.after5, x.compare(reached, s.at5));
      offset = offset.blend(s.after6, x.compare(reached, s.at6));
      offset = offset.blend(s.after7, x.compare(reached, s.at7));
    }
    return offset;
  }

  /**
   * The offset grows by a step's difference under the sign of {@code at - (x + 1)}, with no mask.
   * That difference must be a long, which {@link ZoneSteps#noMaskExact()} says. A step that
   * stands for no change adds 0 whatever the sign.
   */
  static LongVector noMaskOffset(LongVector x, ZoneSteps s) {
    LongVector next = x.add(NO_MASK_OFF_BY_ONE ? 0 : 1);
    LongVector offset = x.broadcast(s.base);
    if (s.count() > 0) {
      offset = offset.add(x.broadcast(s.at0).sub(next).lanewise(ASHR, 63).and(s.d0));
      offset = offset.add(x.broadcast(s.at1).sub(next).lanewise(ASHR, 63).and(s.d1));
    }
    if (s.count() == 8) {
      offset = offset.add(x.broadcast(s.at2).sub(next).lanewise(ASHR, 63).and(s.d2));
      offset = offset.add(x.broadcast(s.at3).sub(next).lanewise(ASHR, 63).and(s.d3));
      offset = offset.add(x.broadcast(s.at4).sub(next).lanewise(ASHR, 63).and(s.d4));
      offset = offset.add(x.broadcast(s.at5).sub(next).lanewise(ASHR, 63).and(s.d5));
      offset = offset.add(x.broadcast(s.at6).sub(next).lanewise(ASHR, 63).and(s.d6));
      offset = offset.add(x.broadcast(s.at7).sub(next).lanewise(ASHR, 63).and(s.d7));
    }
    return offset;
  }
}

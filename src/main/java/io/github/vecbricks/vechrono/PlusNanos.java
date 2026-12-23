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

/**
 * The sum of a value and a delta, each of two words. The second words, both from 0 to one less than
 * a unit, add up to less than two units, so at most one unit is carried into the first word.
 */
final class PlusNanos {

  private static final boolean NO_CARRY = Faults.is("plusNanos.noCarry");
  private static final boolean CARRY_ABOVE_UNIT = Faults.is("plusNanos.carryAboveUnit");

  private PlusNanos() {}

  /** The first word of the sum. */
  static LongVector first(
      LongVector first, LongVector second, LongVector delta, LongVector deltaSecond, long unit) {
    LongVector sum = first.add(delta);
    return NO_CARRY ? sum : sum.blend(sum.add(1), carries(second.add(deltaSecond), unit));
  }

  /** The second word of the sum. */
  static LongVector second(LongVector second, LongVector deltaSecond, long unit) {
    LongVector sum = second.add(deltaSecond);
    return sum.blend(sum.sub(unit), carries(sum, unit));
  }

  private static VectorMask<Long> carries(LongVector sum, long unit) {
    return sum.compare(CARRY_ABOVE_UNIT ? VectorOperators.GT : VectorOperators.GE, unit);
  }
}

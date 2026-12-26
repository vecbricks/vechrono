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
import jdk.incubator.vector.VectorOperators;

/**
 * The sum of a value and a delta, each of two words. The second words, both from 0 to one less than
 * a unit, add up to less than two units, so at most one unit is carried into the first word.
 *
 * <p>The carry comes from a sign and not from a mask: on x86, C2 compiles no mask of two lanes.
 */
final class PlusNanos {

  private static final boolean NO_CARRY = Faults.is("plusNanos.noCarry");
  private static final boolean CARRY_ABOVE_UNIT = Faults.is("plusNanos.carryAboveUnit");

  private PlusNanos() {}

  /** The first word of the sum. */
  static LongVector first(
      LongVector first, LongVector second, LongVector delta, LongVector deltaSecond, long unit) {
    return first(first, delta, borrow(overUnit(second, deltaSecond, unit)));
  }

  /** The first word of the sum, from what {@link #borrow} gives. */
  static LongVector first(LongVector first, LongVector delta, LongVector borrow) {
    LongVector sum = first.add(delta);
    return NO_CARRY ? sum : sum.add(1).add(borrow);
  }

  /** The second word of the sum. */
  static LongVector second(LongVector second, LongVector deltaSecond, long unit) {
    LongVector over = overUnit(second, deltaSecond, unit);
    return over.add(borrow(over).and(unit));
  }

  /** The sum of the second words, less one unit. */
  static LongVector overUnit(LongVector second, LongVector deltaSecond, long unit) {
    return second.add(deltaSecond).sub(unit);
  }

  /** -1 where the sum is below a unit, which it does not carry, and 0 where it is not. */
  static LongVector borrow(LongVector over) {
    return (CARRY_ABOVE_UNIT ? over.sub(1) : over).lanewise(VectorOperators.ASHR, 63);
  }
}

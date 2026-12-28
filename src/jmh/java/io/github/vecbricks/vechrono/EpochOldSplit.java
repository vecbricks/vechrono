/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorOperators;

/**
 * The split of epoch counts that {@link VChrono} had before its exact floor, for {@link
 * EpochUnitsBenchmark} to set beside it: a second estimated and corrected, milliseconds by way of
 * {@link SplitNanos}, with 64-bit products. To go when the benchmark has chosen.
 */
final class EpochOldSplit {

  private EpochOldSplit() {}

  static LongVector secondOfMillis(LongVector millis) {
    LongVector billions = SplitNanos.second(millis);
    LongVector rest = SplitNanos.nano(millis, billions);
    return billions.mul(1_000_000).add(rest.lanewise(VectorOperators.ASHR, 3).mul(137_438_954)
        .lanewise(VectorOperators.ASHR, 34));
  }

  static LongVector nanoOfMillis(LongVector millis, LongVector second) {
    return millis.sub(second.mul(1000)).mul(1_000_000);
  }

  static LongVector secondOfMicros(LongVector micros) {
    LongVector v = micros.lanewise(VectorOperators.ASHR, 6);
    DoubleVector high = SplitNanos.toDouble(v.lanewise(VectorOperators.ASHR, 28));
    DoubleVector low = SplitNanos.toDouble(v.and((1L << 28) - 1));
    LongVector rounded = high.mul(0x1p28).add(low).mul(1.0 / 15_625).add(SplitNanos.SHIFT)
        .reinterpretAsLongs().sub(SplitNanos.SHIFT_BITS);
    LongVector rest = micros.sub(rounded.mul(1_000_000));
    return rounded.add(rest.lanewise(VectorOperators.ASHR, 63));
  }

  static LongVector nanoOfMicros(LongVector micros, LongVector second) {
    return micros.sub(second.mul(1_000_000)).mul(1000);
  }
}

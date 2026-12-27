/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;

/** {@code truncatedTo} in each shape: the two forms of a shape, and the units there are. */
final class Truncated {

  /** The units that a value can be truncated to. */
  static final ChronoUnit[] UNITS =
      Arrays.copyOf(ChronoUnit.values(), ChronoUnit.DAYS.ordinal() + 1);

  private Truncated() {}

  /** The first word of the form of {@code shape}, for every lane or those set in {@code live}. */
  static LongVector first(
      Shape shape, LongVector x, ChronoUnit unit, VectorMask<Long> live) {
    return switch (shape) {
      case SECONDS -> live == null
          ? VChrono.truncatedTo(x, unit) : VChrono.truncatedTo(x, unit, live);
      case MICROS -> live == null
          ? VChrono.truncatedToMicros(x, unit) : VChrono.truncatedToMicros(x, unit, live);
      case NANOS -> live == null
          ? VChrono.truncatedToNanos(x, unit) : VChrono.truncatedToNanos(x, unit, live);
    };
  }

  /** The second word of the form of {@code shape}; the one-long shape keeps what it is given. */
  static LongVector second(
      Shape shape, LongVector nano, ChronoUnit unit, VectorMask<Long> live) {
    return switch (shape) {
      case SECONDS -> live == null
          ? VChrono.truncatedToNano(nano, unit) : VChrono.truncatedToNano(nano, unit, live);
      case MICROS -> live == null
          ? VChrono.truncatedToMicrosNano(nano, unit)
          : VChrono.truncatedToMicrosNano(nano, unit, live);
      case NANOS -> nano;
    };
  }
}

/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.ZoneOffset;

/**
 * The three shapes a form takes its values in. {@link #SECONDS} is the contract; the two arms are
 * defined by their conversion to it and by nothing else, so the oracle has one definition a form.
 */
enum Shape {
  /** The seconds since the epoch, and the nanosecond of the second. */
  SECONDS(1L),
  /** Microseconds since the epoch, and the nanoseconds within the microsecond. */
  MICROS(1_000_000L),
  /** One long of nanoseconds since the epoch; there is no second word. */
  NANOS(1_000_000_000L);

  /** The first word's units in a second. */
  final long perSecond;

  /** The nanoseconds in one unit of the first word. */
  final long nanosPerUnit;

  Shape(long perSecond) {
    this.perSecond = perSecond;
    this.nanosPerUnit = 1_000_000_000L / perSecond;
  }

  boolean hasSecondWord() {
    return this != NANOS;
  }

  /** The value of a lane; the one-long shape ignores {@code second}. */
  Pair pair(long first, long second) {
    long within = hasSecondWord() ? second : 0;
    if (within < 0 || within >= nanosPerUnit) {
      throw new IllegalArgumentException("second word of " + this + " out of range: " + within);
    }
    return new Pair(Math.floorDiv(first, perSecond),
        Math.floorMod(first, perSecond) * nanosPerUnit + within);
  }

  /** The first word of a value, or an {@code ArithmeticException} where a long cannot hold it. */
  long first(Pair p) {
    long units = p.nanos() / nanosPerUnit;
    // The plain product of the second below zero can pass the end of a long although the value
    // is one, as for Long.MIN_VALUE nanoseconds; the second after it cannot.
    return p.seconds() >= 0
        ? Math.addExact(Math.multiplyExact(p.seconds(), perSecond), units)
        : Math.addExact(Math.multiplyExact(p.seconds() + 1, perSecond), units - perSecond);
  }

  /** The second word of a value, 0 in the one-long shape. */
  long second(Pair p) {
    return p.nanos() % nanosPerUnit;
  }

  /**
   * The offset a lane of kept offsets names, in this shape's unit, or null (no preference) where
   * it is no whole second within 18 hours.
   */
  ZoneOffset offset(long kept) {
    long seconds = Math.floorDiv(kept, perSecond);
    // Two compares, since Math.abs(Long.MIN_VALUE) is negative.
    return Math.floorMod(kept, perSecond) == 0
            && seconds >= -Inputs.MAX_OFFSET && seconds <= Inputs.MAX_OFFSET
        ? ZoneOffset.ofTotalSeconds((int) seconds)
        : null;
  }
}

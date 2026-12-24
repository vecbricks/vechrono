/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;
import org.opentest4j.AssertionFailedError;

/**
 * Runs a ported test's sums, whose expected values come from its source, through {@link
 * VChrono#plusNanos} and its other word, as {@link PortedCases} runs the conversions.
 */
final class PortedSums {

  private record Sum(Pair value, Pair delta, Pair expected) {

    /** Whether a long of the shape holds the value, the delta and the sum. */
    boolean fits(Shape shape) {
      try {
        shape.first(value);
        shape.first(delta);
        shape.first(expected);
        return true;
      } catch (ArithmeticException e) {
        return false;
      }
    }
  }

  private final VectorSpecies<Long> species;
  private final List<Sum> sums = new ArrayList<>();

  PortedSums(VectorWidth width) {
    this.species = width.species();
  }

  /** Adds a sum, and holds its expected value to {@code java}, the source's own call. */
  void add(Pair value, Pair delta, Pair expected, Instant java) {
    assertEquals(expected, Pair.of(java), "java.time for " + value + " plus " + delta);
    sums.add(new Sum(value, delta, expected));
  }

  /** Checks the sums; the caller counts those that each shape holds, so that none is lost. */
  void check(int seconds, int micros, int nanos) {
    var counts = new ArrayList<Integer>();
    for (Shape shape : Shape.values()) {
      List<Sum> held = sums.stream().filter(s -> s.fits(shape)).toList();
      counts.add(held.size());
      for (int shift = 0; shift < species.length() && !held.isEmpty(); shift++) {
        check(shape, held, shift);
      }
    }
    assertEquals(List.of(seconds, micros, nanos), counts, "sums in each shape");
    assertEquals(sums.size(), seconds, "every sum fits the shape of the contract");
  }

  /** The sums over whole vectors, the first in lane {@code shift}. */
  private void check(Shape shape, List<Sum> held, int shift) {
    int width = species.length();
    int length = Math.ceilDiv(held.size() + shift, width) * width;
    Lanes value = Lanes.empty(shape, length);
    Lanes delta = Lanes.empty(shape, length);
    Lanes expected = Lanes.empty(shape, length);
    for (int i = 0; i < length; i++) {
      Sum sum = held.get(Math.floorMod(i - shift, held.size()));
      set(value, i, sum.value());
      set(delta, i, sum.delta());
      set(expected, i, sum.expected());
    }
    List<VectorMask<Long>> masks = new ArrayList<>();
    masks.add(null);
    masks.add(VectorMask.fromLong(species, 0x5555));
    masks.add(VectorMask.fromLong(species, 0xAAAA));
    for (VectorMask<Long> live : masks) {
      Lanes got = PlusNanosTest.run(species, value, delta, live);
      for (int i = 0; i < length; i++) {
        Lanes want = live == null || live.laneIsSet(i % width) ? expected : value;
        if (got.first()[i] != want.first()[i] || got.second()[i] != want.second()[i]) {
          throw new AssertionFailedError("plusNanos " + shape + (want == value ? ", not live" : "")
              + ", lane " + i % width + " of " + width + ": " + value.pair(i) + " plus "
              + delta.pair(i) + " expected " + want.first()[i] + " " + want.second()[i]
              + " got " + got.first()[i] + " " + got.second()[i]);
        }
      }
    }
  }

  private static void set(Lanes lanes, int i, Pair pair) {
    lanes.first()[i] = lanes.shape().first(pair);
    lanes.second()[i] = lanes.shape().second(pair);
  }
}

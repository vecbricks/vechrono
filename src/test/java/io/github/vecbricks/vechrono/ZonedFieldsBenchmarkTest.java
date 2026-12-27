/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import java.util.Arrays;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The rows of {@link ZonedFieldsBenchmark} that are compared give the same values. */
class ZonedFieldsBenchmarkTest {

  @Test
  @DisplayName("every benchmark row of a zoned field gives the values of java.time")
  void theRowsGiveTheSameValues() {
    for (String inputs : new String[] {"year", "decade", "twocenturies"}) {
      for (int size : new int[] {64, 4096}) {
        var b = new ZonedFieldsBenchmark();
        b.inputs = inputs;
        b.size = size;
        b.setUp();
        same(b::javaTimeGetHourOfSeconds, b::scalarLongsGetHour, b::scalarSearchGetHour,
            b::vechronoGetHour, b::javaTimeReadyGetHour, b::vechronoReadyGetHour,
            b::sumInLoopReadyGetHour);
        same(b::javaTimeGetYearOfSeconds, b::scalarLongsGetYear, b::scalarSearchGetYear,
            b::vechronoGetYear, b::javaTimeReadyGetYear, b::vechronoReadyGetYear,
            b::sumInLoopReadyGetYear);
      }
    }
  }

  /**
   * The rows write into the same arrays, so each result is copied before the next row runs, and the
   * arrays are cleared, so that a row that writes nothing is not taken for one that agrees.
   */
  @SafeVarargs
  private static void same(Supplier<long[][]> first, Supplier<long[][]>... others) {
    long[][] want = copy(first.get());
    for (Supplier<long[][]> other : others) {
      Arrays.stream(first.get()).forEach(a -> Arrays.fill(a, -1));
      assertArrayEquals(want, copy(other.get()));
    }
  }

  private static long[][] copy(long[][] arrays) {
    return Arrays.stream(arrays).map(long[]::clone).toArray(long[][]::new);
  }
}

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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The rows of {@link TruncatedToBenchmark} do the same work. */
class TruncatedToBenchmarkTest {

  @Test
  @DisplayName("the benchmark's rows of each unit give the same values")
  void theRowsGiveTheSameValues() {
    var benchmark = new TruncatedToBenchmark();
    for (int size : new int[] {64, 1024, 4096}) {
      var times = new TruncatedToBenchmark.Times();
      times.size = size;
      times.setUp();
      long[] hour = benchmark.javaTimeToHour(times).clone();
      assertArrayEquals(hour, benchmark.javaTimeToHourOfSeconds(times));
      assertArrayEquals(hour, benchmark.scalarLongsToHour(times));
      assertArrayEquals(hour, seconds(benchmark.vechronoToHour(times)));
      long[] day = benchmark.javaTimeToDay(times).clone();
      assertArrayEquals(day, benchmark.javaTimeToDayOfSeconds(times));
      assertArrayEquals(day, benchmark.scalarLongsToDay(times));
      assertArrayEquals(day, seconds(benchmark.vechronoToDay(times)));
    }
  }

  @Test
  @DisplayName("the benchmark's rows of each unit in a zone give the same values")
  void theZonedRowsGiveTheSameValues() {
    var benchmark = new TruncatedToBenchmark();
    for (String range : new String[] {"year", "fouryears", "century"}) {
      for (int size : new int[] {64, 1024, 4096}) {
        var zoned = new TruncatedToBenchmark.Zoned();
        zoned.size = size;
        zoned.range = range;
        zoned.setUp();
        long[] hour = benchmark.javaTimeZonedToHour(zoned).clone();
        assertArrayEquals(hour, benchmark.javaTimeZonedToHourOfSeconds(zoned));
        assertArrayEquals(hour, instants(benchmark.vechronoZonedToHour(zoned)));
        long[] day = benchmark.javaTimeZonedToDay(zoned).clone();
        assertArrayEquals(day, benchmark.javaTimeZonedToDayOfSeconds(zoned));
        assertArrayEquals(day, instants(benchmark.vechronoZonedToDay(zoned)));
      }
    }
  }

  private static long[] instants(ZonedDateTimeVector[] chunks) {
    return Arrays.stream(chunks).flatMapToLong(c -> Arrays.stream(c.secondArray())).toArray();
  }

  private static long[] seconds(LocalDateTimeVector[] chunks) {
    return Arrays.stream(chunks).flatMapToLong(c -> Arrays.stream(c.secondArray())).toArray();
  }
}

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
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Method;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openjdk.jmh.annotations.Benchmark;

/** Each row of {@link CalendarSumsBenchmark} computes the sum that its name starts with. */
class CalendarSumsBenchmarkTest {

  @Test
  @DisplayName("the three rows of JavaTimeBenchmark add the same months")
  void theArrayTypesRowsGiveTheSameValues() {
    var benchmark = new JavaTimeBenchmark();
    for (int size : new int[] {64, 1024, 4096}) {
      var clock = new JavaTimeBenchmark.Clock();
      clock.size = size;
      clock.setUp();
      long[] want = Arrays.stream(benchmark.javaTimePlusMonths(clock))
          .mapToLong(local -> local.toEpochSecond(ZoneOffset.UTC)).toArray();
      assertArrayEquals(want, benchmark.scalarLongsPlusMonths(clock));
      assertArrayEquals(want, Arrays.stream(benchmark.vechronoPlusMonths(clock))
          .flatMapToLong(part -> Arrays.stream(part.secondArray())).toArray());
    }
  }

  @Test
  @DisplayName("each benchmark row gives the calendar sums of java.time")
  void everyRowAnswersAsJavaTime() throws Exception {
    List<Method> rows = Arrays.stream(CalendarSumsBenchmark.class.getDeclaredMethods())
        .filter(method -> method.isAnnotationPresent(Benchmark.class)).toList();
    assertEquals(12, rows.size());
    var benchmark = new CalendarSumsBenchmark();
    benchmark.setUp();
    for (Method row : rows) {
      CalendarSum sum = Arrays.stream(CalendarSum.values())
          .filter(s -> row.getName().startsWith(s.method)).findFirst().orElseThrow();
      Arrays.fill(benchmark.out, Long.MIN_VALUE);
      row.invoke(benchmark);
      for (int i = 0; i < CalendarSumsBenchmark.SIZE; i++) {
        assertEquals(sum.of(Shape.SECONDS, benchmark.in[i], benchmark.amount[i]),
            benchmark.out[i], row.getName() + ", row " + i);
      }
    }
  }
}

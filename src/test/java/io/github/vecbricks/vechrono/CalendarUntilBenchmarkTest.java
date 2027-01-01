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
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openjdk.jmh.annotations.Benchmark;

/** Each row of {@link CalendarUntilBenchmark} counts the unit that its name starts with. */
class CalendarUntilBenchmarkTest {

  @Test
  @DisplayName("the rows of months until an end over the array type give the same values")
  void theArrayTypesRowsGiveTheSameValues() {
    var benchmark = new JavaTimeBenchmark();
    for (int size : new int[] {64, 1024, 4096}) {
      var clock = new JavaTimeBenchmark.Clock();
      clock.size = size;
      clock.setUp();
      long[] want = benchmark.javaTimeUntilMonths(clock).clone();
      assertArrayEquals(want, benchmark.scalarLongsUntilMonths(clock));
      assertArrayEquals(want, Arrays.stream(benchmark.vechronoUntilMonths(clock))
          .flatMapToLong(Arrays::stream).toArray());
    }
  }

  @Test
  @DisplayName("each benchmark row gives the days or the months of java.time")
  void everyRowAnswersAsJavaTime() throws Exception {
    List<Method> rows = Arrays.stream(CalendarUntilBenchmark.class.getDeclaredMethods())
        .filter(method -> method.isAnnotationPresent(Benchmark.class)).toList();
    assertEquals(8, rows.size());
    var benchmark = new CalendarUntilBenchmark();
    benchmark.setUp();
    for (Method row : rows) {
      var unit = row.getName().startsWith("days") ? ChronoUnit.DAYS : ChronoUnit.MONTHS;
      Arrays.fill(benchmark.out, Long.MIN_VALUE);
      row.invoke(benchmark);
      for (int i = 0; i < CalendarUntilBenchmark.SIZE; i++) {
        assertEquals(
            CalendarUntilTest.want(unit, Shape.SECONDS, benchmark.in[i], benchmark.end[i]),
            benchmark.out[i], row.getName() + ", row " + i);
      }
    }
  }
}

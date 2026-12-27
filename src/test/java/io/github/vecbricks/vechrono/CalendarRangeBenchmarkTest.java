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
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openjdk.jmh.annotations.Benchmark;

/** Each row of {@link CalendarRangeBenchmark} computes the year where it says it does. */
class CalendarRangeBenchmarkTest {

  @Test
  @DisplayName("each benchmark row gives java.time's year for the rows it claims")
  void everyRowAnswersAsJavaTime() throws Exception {
    List<Method> methods = Arrays.stream(CalendarRangeBenchmark.class.getDeclaredMethods())
        .filter(method -> method.isAnnotationPresent(Benchmark.class)).toList();
    assertEquals(3, methods.size());
    for (String rows : List.of("near", "oneFar", "garbage")) {
      var benchmark = new CalendarRangeBenchmark();
      benchmark.rows = rows;
      benchmark.setUp();
      for (Method method : methods) {
        if (method.getName().equals("narrowOnly") && !rows.equals("near")) {
          continue;
        }
        Arrays.fill(benchmark.out, Long.MIN_VALUE);
        method.invoke(benchmark);
        for (int i = 0; i < CalendarRangeBenchmark.SIZE; i++) {
          if (rows.equals("garbage") && i % CalendarRangeBenchmark.GARBAGE_EVERY == 0) {
            continue;
          }
          assertEquals(
              LocalDateTime.ofEpochSecond(benchmark.in[i], 0, ZoneOffset.UTC).getYear(),
              benchmark.out[i], method.getName() + " " + rows + ", row " + i);
        }
      }
    }
  }

  @Test
  @DisplayName("unknown rows are refused")
  void unknownRowsThrow() {
    var benchmark = new CalendarRangeBenchmark();
    benchmark.rows = "far";
    assertThrows(IllegalArgumentException.class, benchmark::setUp);
  }
}

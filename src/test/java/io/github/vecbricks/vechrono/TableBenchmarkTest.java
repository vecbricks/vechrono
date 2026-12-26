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
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openjdk.jmh.annotations.Benchmark;

/** Each row of {@link TableBenchmark} computes the local time. */
class TableBenchmarkTest {

  @Test
  @DisplayName("each benchmark row gives the local times of java.time")
  void everyRowAnswersAsJavaTime() throws Exception {
    List<Method> rows = Arrays.stream(TableBenchmark.class.getDeclaredMethods())
        .filter(method -> method.isAnnotationPresent(Benchmark.class)).toList();
    assertEquals(3, rows.size());
    for (String inputs : List.of("decade", "twocenturies")) {
      var benchmark = new TableBenchmark();
      benchmark.inputs = inputs;
      benchmark.setUp();
      long[] none = new long[TableBenchmark.SIZE];
      for (Method row : rows) {
        Arrays.fill(benchmark.out, -1);
        row.invoke(benchmark);
        new Oracle.Call(row.getName() + " " + inputs, ToLocalBenchmark.ZONE,
            new Lanes(Shape.SECONDS, benchmark.in, none))
            .check(new Lanes(Shape.SECONDS, benchmark.out, none),
                lane -> Oracle.toLocal(ToLocalBenchmark.ZONE, lane.value()));
      }
    }
  }

  @Test
  @DisplayName("unknown inputs are refused")
  void unknownInputsThrow() {
    var benchmark = new TableBenchmark();
    benchmark.inputs = "year";
    assertThrows(IllegalArgumentException.class, benchmark::setUp);
  }
}

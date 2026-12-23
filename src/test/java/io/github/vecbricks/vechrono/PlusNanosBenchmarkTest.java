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
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.openjdk.jmh.annotations.Benchmark;

/** Each row of {@link PlusNanosBenchmark} computes the sum. */
class PlusNanosBenchmarkTest {

  @Test
  void everyRowAnswersAsJavaTime() throws Exception {
    List<Method> rows = Arrays.stream(PlusNanosBenchmark.class.getDeclaredMethods())
        .filter(method -> method.isAnnotationPresent(Benchmark.class)).toList();
    assertEquals(6, rows.size());
    for (String inputs : List.of("half", "none")) {
      var benchmark = new PlusNanosBenchmark();
      benchmark.inputs = inputs;
      benchmark.setUp();
      var in = new Lanes(Shape.SECONDS, benchmark.in, benchmark.inNano);
      var delta = new Lanes(Shape.SECONDS, benchmark.delta, benchmark.deltaNano);
      for (Method row : rows) {
        Arrays.fill(benchmark.out, -1);
        Arrays.fill(benchmark.outNano, -1);
        row.invoke(benchmark);
        new Oracle.Call(row.getName() + " " + inputs, ZoneOffset.UTC, in).withDelta(delta)
            .check(new Lanes(Shape.SECONDS, benchmark.out, benchmark.outNano),
                lane -> Oracle.plusNanos(lane.value(), lane.delta()));
      }
    }
  }

  @Test
  void unknownInputsThrow() {
    var benchmark = new PlusNanosBenchmark();
    benchmark.inputs = "all";
    assertThrows(IllegalArgumentException.class, benchmark::setUp);
  }
}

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
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openjdk.jmh.annotations.Benchmark;

/** Each row of {@link PlusNanosBenchmark} computes the sum. */
class PlusNanosBenchmarkTest {

  @Test
  @DisplayName("each benchmark row gives the sums of java.time, with a carry and without")
  void everyRowAnswersAsJavaTime() throws Exception {
    List<Method> rows = Arrays.stream(PlusNanosBenchmark.class.getDeclaredMethods())
        .filter(method -> method.isAnnotationPresent(Benchmark.class)).toList();
    assertEquals(6, rows.size());
    for (String inputs : List.of("half", "none")) {
      var benchmark = new PlusNanosBenchmark();
      benchmark.inputs = inputs;
      benchmark.setUp();
      long carries = IntStream.range(0, PlusNanosBenchmark.SIZE)
          .filter(i -> benchmark.inNano[i] + benchmark.deltaNano[i] >= 1_000_000_000).count();
      assertEquals(inputs.equals("none") ? 0 : PlusNanosBenchmark.SIZE / 2.0, carries,
          PlusNanosBenchmark.SIZE / 10.0);
      // The two sums on either side of a carry, which random words do not reach.
      benchmark.inNano[0] = 1;
      benchmark.deltaNano[0] = 999_999_999;
      benchmark.inNano[1] = 1;
      benchmark.deltaNano[1] = 999_999_998;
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
  @DisplayName("unknown inputs are refused")
  void unknownInputsThrow() {
    var benchmark = new PlusNanosBenchmark();
    benchmark.inputs = "all";
    assertThrows(IllegalArgumentException.class, benchmark::setUp);
  }
}

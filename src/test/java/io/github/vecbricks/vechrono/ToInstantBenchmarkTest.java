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

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openjdk.jmh.annotations.Benchmark;

/** Each row of {@link ToInstantBenchmark} is held to the oracle. */
class ToInstantBenchmarkTest {

  @Test
  @DisplayName("each benchmark row gives the instants of java.time")
  void everyRowAnswersAsJavaTime() throws Exception {
    List<Method> rows = Arrays.stream(ToInstantBenchmark.class.getDeclaredMethods())
        .filter(method -> method.isAnnotationPresent(Benchmark.class)).toList();
    assertEquals(10, rows.size());
    for (String inputs : List.of("week", "year", "fouryears")) {
      var benchmark = new ToInstantBenchmark();
      benchmark.inputs = inputs;
      benchmark.setUp();
      long[] none = new long[ToInstantBenchmark.SIZE];
      var in = new Lanes(Shape.SECONDS, benchmark.in, none);
      for (Method row : rows) {
        Arrays.fill(benchmark.out, -1);
        row.invoke(benchmark);
        boolean gapEnd = row.getName().toLowerCase(Locale.ROOT).contains("gapend");
        Resolve rule = gapEnd ? Resolve.GAP_END : Resolve.EARLIER;
        boolean[] live = row.getName().startsWith("masked") ? benchmark.live : null;
        new Oracle.Call(row.getName() + " " + inputs, ToLocalBenchmark.ZONE, in).withLive(live)
            .check(new Lanes(Shape.SECONDS, benchmark.out, none),
                lane -> Oracle.toInstant(ToLocalBenchmark.ZONE, lane.value(), rule));
      }
    }
  }
}

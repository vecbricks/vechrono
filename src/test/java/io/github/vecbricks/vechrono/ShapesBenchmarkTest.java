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
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openjdk.jmh.annotations.Benchmark;

/** Each row of {@link ShapesBenchmark} computes what its name says, in the shape it says. */
class ShapesBenchmarkTest {

  @Test
  @DisplayName("each benchmark row matches java.time, and the three shapes hold the same values")
  void everyRowAnswersAsJavaTime() throws Exception {
    ZoneId zone = ToLocalBenchmark.ZONE;
    List<Method> rows = Arrays.stream(ShapesBenchmark.class.getDeclaredMethods())
        .filter(method -> method.isAnnotationPresent(Benchmark.class)).toList();
    assertEquals(12, rows.size());
    for (String inputs : List.of("year", "fouryears")) {
      var b = new ShapesBenchmark();
      b.inputs = inputs;
      b.setUp();
      for (Method row : rows) {
        String name = row.getName();
        Shape shape = name.endsWith("SecondsPreferred") ? Shape.SECONDS
            : name.endsWith("MicrosPreferred") ? Shape.MICROS : Shape.NANOS;
        long[] none = new long[ShapesBenchmark.SIZE];
        Lanes in = switch (shape) {
          case SECONDS -> new Lanes(shape, b.seconds, b.secondNano);
          case MICROS -> new Lanes(shape, b.micros, b.microNano);
          case NANOS -> new Lanes(shape, b.nanos, none);
        };
        Lanes delta = switch (shape) {
          case SECONDS -> new Lanes(shape, b.deltaSeconds, b.deltaSecondNano);
          case MICROS -> new Lanes(shape, b.deltaMicros, b.deltaMicroNano);
          case NANOS -> new Lanes(shape, b.deltaNanos, none);
        };
        boolean sum = name.startsWith("plusNanos");
        Function<Oracle.Lane, Pair> expected =
            sum ? lane -> Oracle.plusNanos(lane.value(), lane.delta())
                : name.startsWith("toInstant")
                    ? lane -> Oracle.toInstant(zone, lane.value(), Resolve.EARLIER)
                    : lane -> Oracle.toLocal(zone, lane.value());
        Arrays.fill(b.out, -1);
        Arrays.fill(b.outNano, -1);
        row.invoke(b);
        new Oracle.Call(name + " " + inputs, zone, in).withDelta(delta)
            .check(new Lanes(shape, b.out, sum ? b.outNano : in.second()), expected);
      }
      // The three shapes hold the same values.
      for (int i = 0; i < ShapesBenchmark.SIZE; i++) {
        Pair value = Shape.SECONDS.pair(b.seconds[i], b.secondNano[i]);
        assertEquals(value, Shape.MICROS.pair(b.micros[i], b.microNano[i]));
        assertEquals(value, Shape.NANOS.pair(b.nanos[i], 0));
      }
    }
  }
}

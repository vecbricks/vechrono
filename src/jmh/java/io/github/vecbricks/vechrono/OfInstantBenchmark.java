/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.CompilerControl;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * The cost of a row of {@code LocalDateTimeVector.ofInstant}, with its checks and its choice of a
 * form, against a loop over {@code Instant}s. A row whose name ends in {@code Preferred} writes
 * into a result that is there. The values are in no order.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class OfInstantBenchmark {

  /** Three rows past a whole vector, so that the last ones go through the buffers. */
  static final int SIZE = 1027;

  private static final long YEAR = 31_556_952;
  private static final long Y2020 = 1_577_836_800;

  /**
   * The range, by the form it takes: no step, at a fixed offset; 2 steps; 8; the table; and blocks,
   * most of whose rows are past the table's end and searched for one at a time. All but the first
   * are in {@code America/New_York}.
   */
  @Param({"fixed", "year", "fouryears", "century", "millennium"})
  public String inputs;

  ZoneId zone;
  Instant[] instants;
  InstantVector in;
  LocalDateTimeVector out;

  @Setup
  public void setUp() {
    zone = inputs.equals("fixed") ? ZoneOffset.ofHours(-5) : ZoneId.of("America/New_York");
    long years = switch (inputs) {
      case "fixed", "year" -> 1;
      case "fouryears" -> 4;
      case "century" -> 75;
      case "millennium" -> 1000;
      default -> throw new IllegalArgumentException("no such inputs: " + inputs);
    };
    var random = new SplittableRandom(679);
    long[] second = random.longs(SIZE, Y2020, Y2020 + years * YEAR).toArray();
    long[] nano = random.longs(SIZE, 0, 1_000_000_000).toArray();
    in = InstantVector.wrap(second, nano);
    instants = new Instant[SIZE];
    Arrays.setAll(instants, i -> Instant.ofEpochSecond(second[i], nano[i]));
    out = LocalDateTimeVector.wrap(new long[SIZE], new long[SIZE]);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public LocalDateTime[] ofInstantOfInstants() {
    var locals = new LocalDateTime[SIZE];
    for (int i = 0; i < SIZE; i++) {
      locals[i] = LocalDateTime.ofInstant(instants[i], zone);
    }
    return locals;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public LocalDateTimeVector ofInstantNewResult() {
    return LocalDateTimeVector.ofInstant(in, zone);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public LocalDateTimeVector ofInstantPreferred() {
    return LocalDateTimeVector.ofInstant(in, zone, out);
  }
}

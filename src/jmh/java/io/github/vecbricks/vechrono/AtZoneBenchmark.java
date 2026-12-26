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
import java.time.ZonedDateTime;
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
 * The cost of a row of {@code InstantVector.atZone} and {@code LocalDateTimeVector.atZone}, against
 * loops over {@code Instant}s and {@code LocalDateTime}s, on the inputs of {@link
 * OfInstantBenchmark} and their local times. A row whose name ends in {@code Preferred} writes into
 * a result that is there.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class AtZoneBenchmark {

  private static final int SIZE = OfInstantBenchmark.SIZE;

  @Param({"fixed", "year", "fouryears", "century", "millennium"})
  public String inputs;

  ZoneId zone;
  Instant[] instants;
  LocalDateTime[] locals;
  InstantVector in;
  LocalDateTimeVector inLocal;
  ZonedDateTimeVector out;

  @Setup
  public void setUp() {
    var same = new OfInstantBenchmark();
    same.inputs = inputs;
    same.setUp();
    zone = same.zone;
    instants = same.instants;
    in = same.in;
    locals = same.ofInstantOfInstants();
    inLocal = LocalDateTimeVector.ofInstant(in, zone);
    out = new ZonedDateTimeVector(SIZE);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public ZonedDateTime[] atZoneOfInstants() {
    var zoned = new ZonedDateTime[SIZE];
    for (int i = 0; i < SIZE; i++) {
      zoned[i] = instants[i].atZone(zone);
    }
    return zoned;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public ZonedDateTimeVector atZoneNewResult() {
    return in.atZone(zone);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public ZonedDateTimeVector atZonePreferred() {
    return in.atZone(zone, out);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public ZonedDateTime[] atZoneOfLocals() {
    var zoned = new ZonedDateTime[SIZE];
    for (int i = 0; i < SIZE; i++) {
      zoned[i] = locals[i].atZone(zone);
    }
    return zoned;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public ZonedDateTimeVector localAtZoneNewResult() {
    return inLocal.atZone(zone);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public ZonedDateTimeVector localAtZonePreferred() {
    return inLocal.atZone(zone, out);
  }
}

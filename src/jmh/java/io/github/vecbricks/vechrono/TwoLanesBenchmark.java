/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.temporal.ChronoUnit;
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
 * Each {@link Form} of {@code plusNanos} with a delta for each row, and those that {@code
 * truncatedTo} of local times has, by whole calls with their checks: what {@link Form} chooses by.
 *
 * <p>Run it with the callers' loops and the public methods, on the same values, so that all are in
 * one file: {@code TwoLanesBenchmark}, {@code JavaTimeBenchmark.(scalarLongs|vechrono)PlusNanos}
 * and {@code TruncatedToBenchmark.(scalarLongs|vechrono)To(Hour|Day)$}, with {@code -f
 * inline=false} of {@code benchmark.yml}. What a call of {@code PLAIN} takes more than {@code
 * scalarLongsPlusNanosOneDivision} is its check of the range and what a call costs.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class TwoLanesBenchmark {

  private static final int VALUES = JavaTimeBenchmark.VALUES;
  private static final long NANOS = 1_000_000_000;

  /** The form of the loops of a call. */
  @State(Scope.Thread)
  public static class Forms {

    @Param({"WIDE", "NARROW", "PLAIN"})
    public String form;

    Form of;

    @Setup
    public void setUp() {
      of = Form.valueOf(form);
    }
  }

  /** A unit of each kind that has a choice, with each form that it has. */
  @State(Scope.Thread)
  public static class Units {

    @Param({"DAYS-WIDE", "DAYS-NARROW", "MINUTES-WIDE", "MINUTES-PLAIN", "MILLIS-WIDE",
        "MILLIS-PLAIN"})
    public String to;

    ChronoUnit unit;
    Form form;

    @Setup
    public void setUp() {
      String[] parts = to.split("-");
      unit = ChronoUnit.valueOf(parts[0]);
      form = Form.valueOf(parts[1]);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public InstantVector[] vechronoPlusNanosBy(JavaTimeBenchmark.Sums s, Forms forms) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].plusNanos(s.deltas[c], null, s.out[c], forms.of);
    }
    return s.out;
  }

  /** The arithmetic of {@code PLAIN} in a caller's loop, which checks nothing. */
  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsPlusNanosOneDivision(JavaTimeBenchmark.Sums s) {
    for (int i = 0; i < VALUES; i++) {
      long delta = s.delta[i];
      long nano = s.nano[i];
      long parts = (delta >> 9) + ((delta & 511) + nano >> 9);
      long seconds = (parts + (1_953_125L << 34)) / 1_953_125 - (1L << 34);
      s.toSecond[i] = s.second[i] + seconds;
      s.toNano[i] = delta + nano - seconds * NANOS;
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDateTimeVector[] vechronoTruncatedToBy(TruncatedToBenchmark.Times s, Units by) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].truncatedTo(by.unit, s.out[c], by.form);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsToMinute(TruncatedToBenchmark.Times s) {
    for (int i = 0; i < VALUES; i++) {
      s.toSecond[i] = s.second[i] - Math.floorMod(s.second[i], 60L);
      s.toNano[i] = 0;
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsToMilli(TruncatedToBenchmark.Times s) {
    for (int i = 0; i < VALUES; i++) {
      s.toSecond[i] = s.second[i];
      s.toNano[i] = s.nano[i] - s.nano[i] % 1_000_000;
    }
    return s.toSecond;
  }
}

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
 * The cost of a row of {@link InstantVector}'s methods, with their checks, against a loop over
 * {@code Instant}s. A row whose name ends in {@code Preferred} writes into a result that is there.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class InstantVectorBenchmark {

  /** Three rows past a whole vector, so that the last ones go through the buffers. */
  static final int SIZE = 1027;

  /** Whether every row is valid, with no bitmap, or nine of ten are. */
  @Param({"all", "most"})
  public String rows;

  Instant[] instants;
  InstantVector in;
  long[] delta;
  InstantVector out;

  @Setup
  public void setUp() {
    var random = new SplittableRandom(679);
    long[] second = random.longs(SIZE, 0, 1L << 31).toArray();
    long[] nano = random.longs(SIZE, 0, 1_000_000_000).toArray();
    delta = random.longs(SIZE, -86_400_000_000_000L, 86_400_000_000_000L).toArray();
    long[] valid = switch (rows) {
      case "all" -> null;
      case "most" -> {
        long[] bits = new long[(SIZE + 63) / 64];
        for (int i = 0; i < SIZE; i++) {
          bits[i / 64] |= random.nextInt(10) == 0 ? 0 : 1L << i % 64;
        }
        yield bits;
      }
      default -> throw new IllegalArgumentException("no such rows: " + rows);
    };
    in = InstantVector.wrap(second, nano, valid);
    instants = new Instant[SIZE];
    Arrays.setAll(instants, i -> valid == null || (valid[i / 64] >> i % 64 & 1) != 0
        ? Instant.ofEpochSecond(second[i], nano[i]) : null);
    out = InstantVector.wrap(new long[SIZE], new long[SIZE],
        valid == null ? null : new long[valid.length]);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public Instant[] plusNanosOfInstants() {
    var sums = new Instant[SIZE];
    for (int i = 0; i < SIZE; i++) {
      sums[i] = instants[i] == null ? null : instants[i].plusNanos(delta[i]);
    }
    return sums;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public InstantVector plusNanosNewResult() {
    return in.plusNanos(delta);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public InstantVector plusNanosPreferred() {
    return in.plusNanos(delta, out);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public InstantVector plusSecondsPreferred() {
    return in.plusSeconds(delta, out);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public InstantVector plusOneDeltaPreferred() {
    return in.plusNanos(1_500_000_000, out);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public InstantVector ofEpochSecondPreferred() {
    return InstantVector.ofEpochSecond(in.secondArray(), delta, in.validArray(), out);
  }
}

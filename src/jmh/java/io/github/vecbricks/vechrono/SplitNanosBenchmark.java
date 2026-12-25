/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorSpecies;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.CompilerControl;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * The cost of splitting a count of nanoseconds into its two words, by {@link VChrono#splitNanos}
 * and by the division of longs. The rows are named and compiled as in {@link ToLocalBenchmark}.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class SplitNanosBenchmark {

  static final int SIZE = 1024;

  private static final VectorSpecies<Long> S256 = LongVector.SPECIES_256;
  private static final VectorSpecies<Long> PREFERRED = LongVector.SPECIES_PREFERRED;

  long[] in;
  long[] out;
  long[] outNano;

  @Setup
  public void setUp() {
    in = new SplittableRandom(679).longs(SIZE).toArray();
    out = new long[SIZE];
    outNano = new long[SIZE];
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] floorDivAndMod() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = Math.floorDiv(in[i], 1_000_000_000L);
      outNano[i] = Math.floorMod(in[i], 1_000_000_000L);
    }
    return out;
  }

  @CompilerControl(CompilerControl.Mode.INLINE)
  private long[] publicForm(VectorSpecies<Long> species) {
    for (int i = 0; i < SIZE; i += species.length()) {
      var nanos = LongVector.fromArray(species, in, i);
      var seconds = VChrono.splitNanos(nanos);
      seconds.intoArray(out, i);
      VChrono.splitNanosNano(nanos, seconds).intoArray(outNano, i);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] splitNanos256() {
    return publicForm(S256);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] splitNanosPreferred() {
    return publicForm(PREFERRED);
  }
}

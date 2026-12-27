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
 * The cost of {@link VChrono}'s split of epoch microseconds and of the way back, in a loop of a
 * caller.
 * The milliseconds take the same steps with other numbers, and have rows too.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class EpochFormsBenchmark {

  static final int SIZE = 1024;

  private static final VectorSpecies<Long> S256 = LongVector.SPECIES_256;
  private static final VectorSpecies<Long> PREFERRED = LongVector.SPECIES_PREFERRED;

  long[] in;
  long[] out;
  long[] second;
  long[] nano;

  @Setup
  public void setUp() {
    var random = new SplittableRandom(679);
    in = random.longs(SIZE).toArray();
    out = new long[SIZE];
    second = new long[SIZE];
    nano = new long[SIZE];
  }

  @CompilerControl(CompilerControl.Mode.INLINE)
  private long[] micros(VectorSpecies<Long> species) {
    for (int i = 0; i < SIZE; i += species.length()) {
      var x = LongVector.fromArray(species, in, i);
      var s = VChrono.splitMicros(x);
      var n = VChrono.splitMicrosNano(x, s);
      s.intoArray(second, i);
      n.intoArray(nano, i);
      VChrono.joinMicros(s, n).intoArray(out, i);
    }
    return out;
  }

  @CompilerControl(CompilerControl.Mode.INLINE)
  private long[] millis(VectorSpecies<Long> species) {
    for (int i = 0; i < SIZE; i += species.length()) {
      var x = LongVector.fromArray(species, in, i);
      var s = VChrono.splitMillis(x);
      var n = VChrono.splitMillisNano(x, s);
      s.intoArray(second, i);
      n.intoArray(nano, i);
      VChrono.joinMillis(s, n).intoArray(out, i);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] micros256() {
    return micros(S256);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] microsPreferred() {
    return micros(PREFERRED);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] millis256() {
    return millis(S256);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] millisPreferred() {
    return millis(PREFERRED);
  }
}

/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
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
 * The cost of a local time plus a calendar amount of its own, in seconds since the epoch, by {@link
 * VChrono}, by {@code java.time} from the seconds and back, and by a plain loop over longs. The
 * local times are of 1900 to 2100 and the amounts small, as in a query. The rows are compiled as in
 * {@link ToLocalBenchmark}.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class CalendarSumsBenchmark {

  static final int SIZE = 1024;

  private static final long SECONDS_PER_DAY = 86_400;
  private static final VectorSpecies<Long> S256 = LongVector.SPECIES_256;
  private static final VectorSpecies<Long> PREFERRED = LongVector.SPECIES_PREFERRED;

  long[] in;
  long[] amount;
  long[] out;

  @Setup
  public void setUp() {
    var random = new SplittableRandom(679);
    long from = LocalDateTime.of(1900, 1, 1, 0, 0).toEpochSecond(ZoneOffset.UTC);
    long to = LocalDateTime.of(2100, 1, 1, 0, 0).toEpochSecond(ZoneOffset.UTC);
    in = random.longs(SIZE, from, to).toArray();
    amount = random.longs(SIZE, -40, 41).toArray();
    out = new long[SIZE];
  }

  private static LocalDateTime local(long second) {
    return LocalDateTime.ofEpochSecond(second, 0, ZoneOffset.UTC);
  }

  // ---------------------------------------------------------------------------------------------
  // Days

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] plusDaysJavaTime() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = local(in[i]).plusDays(amount[i]).toEpochSecond(ZoneOffset.UTC);
    }
    return out;
  }

  /** A loop that C2 can turn into vectors by itself. */
  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] plusDaysScalar() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = in[i] + amount[i] * SECONDS_PER_DAY;
    }
    return out;
  }

  @CompilerControl(CompilerControl.Mode.INLINE)
  private long[] plusDays(VectorSpecies<Long> species) {
    for (int i = 0; i < SIZE; i += species.length()) {
      VChrono.plusDays(LongVector.fromArray(species, in, i),
          LongVector.fromArray(species, amount, i)).intoArray(out, i);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] plusDays256() {
    return plusDays(S256);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] plusDaysPreferred() {
    return plusDays(PREFERRED);
  }
}

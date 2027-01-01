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
import java.time.temporal.ChronoUnit;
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
 * The cost of the whole days and the whole months between two local times in seconds since the
 * epoch, by {@link VChrono}, by {@code java.time} from the seconds, and by a plain loop over longs.
 * The local times are of 1900 to 2100, in no order, so that the signs are mixed. The rows are
 * compiled as in {@link ToLocalBenchmark}.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class CalendarUntilBenchmark {

  static final int SIZE = 1024;

  long[] in;
  long[] end;
  long[] out;

  @Setup
  public void setUp() {
    var random = new SplittableRandom(679);
    long from = LocalDateTime.of(1900, 1, 1, 0, 0).toEpochSecond(ZoneOffset.UTC);
    long to = LocalDateTime.of(2100, 1, 1, 0, 0).toEpochSecond(ZoneOffset.UTC);
    in = random.longs(SIZE, from, to).toArray();
    end = random.longs(SIZE, from, to).toArray();
    out = new long[SIZE];
  }

  private static LocalDateTime local(long second) {
    return LocalDateTime.ofEpochSecond(second, 0, ZoneOffset.UTC);
  }

  /** The months since March of year 0 and 3 more, by 32, and the day of the month less 1. */
  private static long packed(long day) {
    long march = day + 719_468;
    long era = Math.floorDiv(march, 146_097L);
    long quad = 4 * (march - era * 146_097) + 3;
    long julian = quad + quad / 146_097 * 4;
    long numerator = julian % 1461 / 4 * 2141 + 197_913;
    return ((era * 400 + julian / 1461) * 12 + (numerator >>> 16)) * 32
        + (numerator & 0xFFFF) / 2141;
  }

  /** The steps of {@link CalendarUntil} on one pair, with the divisions left to C2. */
  private static long wholeMonths(long second, long end) {
    long day = Math.floorDiv(second, 86_400L);
    return (packed(day + (end - second) / 86_400) - packed(day)) / 32;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] daysUntilJavaTime() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = local(in[i]).until(local(end[i]), ChronoUnit.DAYS);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] daysUntilScalar() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = (end[i] - in[i]) / 86_400;
    }
    return out;
  }

  @CompilerControl(CompilerControl.Mode.INLINE)
  private long[] daysUntil(VectorSpecies<Long> species) {
    for (int i = 0; i < SIZE; i += species.length()) {
      VChrono.daysUntil(LongVector.fromArray(species, in, i),
          LongVector.fromArray(species, end, i)).intoArray(out, i);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] daysUntil256() {
    return daysUntil(LongVector.SPECIES_256);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] daysUntilPreferred() {
    return daysUntil(LongVector.SPECIES_PREFERRED);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] monthsUntilJavaTime() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = local(in[i]).until(local(end[i]), ChronoUnit.MONTHS);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] monthsUntilScalar() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = wholeMonths(in[i], end[i]);
    }
    return out;
  }

  @CompilerControl(CompilerControl.Mode.INLINE)
  private long[] monthsUntil(VectorSpecies<Long> species) {
    for (int i = 0; i < SIZE; i += species.length()) {
      VChrono.monthsUntil(LongVector.fromArray(species, in, i),
          LongVector.fromArray(species, end, i)).intoArray(out, i);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] monthsUntil256() {
    return monthsUntil(LongVector.SPECIES_256);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] monthsUntilPreferred() {
    return monthsUntil(LongVector.SPECIES_PREFERRED);
  }
}

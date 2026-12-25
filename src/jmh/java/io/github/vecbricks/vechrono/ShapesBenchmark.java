/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.util.Arrays;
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
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * The same values in the three shapes a caller can hold them in: seconds and the nanosecond of the
 * second, microseconds and the nanoseconds within them, and one long of nanoseconds. Each row reads
 * and writes the words that its form changes. The rows are named and compiled as in {@link
 * ToLocalBenchmark}.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class ShapesBenchmark {

  /** So that the arrays of any one row stay in the first cache. */
  static final int SIZE = 512;

  private static final VectorSpecies<Long> PREFERRED = LongVector.SPECIES_PREFERRED;
  private static final int LANES = PREFERRED.length();

  /** The span of the values, as in {@link ToLocalBenchmark}. */
  @Param({"year", "fouryears"})
  public String inputs;

  /** A value a lane in each shape, and a delta of up to a day either way. */
  long[] seconds;
  long[] secondNano = new long[SIZE];
  long[] deltaSeconds;
  long[] deltaSecondNano = new long[SIZE];
  long[] micros = new long[SIZE];
  long[] microNano = new long[SIZE];
  long[] deltaMicros = new long[SIZE];
  long[] deltaMicroNano = new long[SIZE];
  long[] nanos = new long[SIZE];
  long[] deltaNanos = new long[SIZE];

  long[] out = new long[SIZE];
  long[] outNano = new long[SIZE];

  private ZoneSteps secondSteps;
  private ZoneSteps microSteps;
  private ZoneSteps nanoSteps;
  private LocalSteps localSecondSteps;
  private LocalSteps localMicroSteps;
  private LocalSteps localNanoSteps;
  private ZoneTable secondTable;
  private ZoneTable microTable;
  private ZoneTable nanoTable;
  private int[] ints;

  @Setup
  public void setUp() {
    var drawn = new ToLocalBenchmark();
    drawn.inputs = inputs;
    drawn.setUp();
    seconds = Arrays.copyOf(drawn.in, SIZE);
    var random = new SplittableRandom(679);
    deltaSeconds = random.longs(SIZE, -86_400, 86_400).toArray();
    split(seconds, secondNano, micros, microNano, nanos, random);
    split(deltaSeconds, deltaSecondNano, deltaMicros, deltaMicroNano, deltaNanos, random);

    ZoneData zone = Zones.of(ToLocalBenchmark.ZONE.getRules());
    secondSteps = ZoneSteps.of(zone, min(seconds), max(seconds));
    microSteps = ZoneSteps.ofMicros(zone, min(micros), max(micros));
    nanoSteps = ZoneSteps.ofNanos(zone, min(nanos), max(nanos));
    localSecondSteps = LocalSteps.of(zone, Resolve.EARLIER, min(seconds), max(seconds));
    localMicroSteps = LocalSteps.ofMicros(zone, Resolve.EARLIER, min(micros), max(micros));
    localNanoSteps = LocalSteps.ofNanos(zone, Resolve.EARLIER, min(nanos), max(nanos));
    secondTable = ZoneTable.of(zone);
    microTable = ZoneTable.ofMicros(zone);
    nanoTable = ZoneTable.ofNanos(zone);
    ints = new int[2 * LANES];
  }

  /** Draws the nanosecond of each second, and writes the value in the other two shapes. */
  private static void split(long[] seconds, long[] secondNano, long[] micros, long[] microNano,
      long[] nanos, SplittableRandom random) {
    for (int i = 0; i < SIZE; i++) {
      secondNano[i] = random.nextLong(1_000_000_000);
      nanos[i] = seconds[i] * 1_000_000_000 + secondNano[i];
      micros[i] = Math.floorDiv(nanos[i], 1000L);
      microNano[i] = Math.floorMod(nanos[i], 1000L);
    }
  }

  private static long min(long[] values) {
    return Arrays.stream(values).min().getAsLong();
  }

  private static long max(long[] values) {
    return Arrays.stream(values).max().getAsLong();
  }

  private static LongVector load(long[] values, int i) {
    return LongVector.fromArray(PREFERRED, values, i);
  }

  // ---------------------------------------------------------------------------------------------
  // The conversions, which leave a second word as it is

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public void toLocalSecondsPreferred() {
    for (int i = 0; i < SIZE; i += LANES) {
      VChrono.toLocal(load(seconds, i), secondSteps).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public void toLocalMicrosPreferred() {
    for (int i = 0; i < SIZE; i += LANES) {
      VChrono.toLocalMicros(load(micros, i), microSteps).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public void toLocalNanosPreferred() {
    for (int i = 0; i < SIZE; i += LANES) {
      VChrono.toLocalNanos(load(nanos, i), nanoSteps).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public void tableSecondsPreferred() {
    for (int i = 0; i < SIZE; i += LANES) {
      VChrono.toLocal(load(seconds, i), secondTable, ints).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public void tableMicrosPreferred() {
    for (int i = 0; i < SIZE; i += LANES) {
      VChrono.toLocalMicros(load(micros, i), microTable, ints).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public void tableNanosPreferred() {
    for (int i = 0; i < SIZE; i += LANES) {
      VChrono.toLocalNanos(load(nanos, i), nanoTable, ints).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public void toInstantSecondsPreferred() {
    for (int i = 0; i < SIZE; i += LANES) {
      VChrono.toInstant(load(seconds, i), localSecondSteps).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public void toInstantMicrosPreferred() {
    for (int i = 0; i < SIZE; i += LANES) {
      VChrono.toInstantMicros(load(micros, i), localMicroSteps).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public void toInstantNanosPreferred() {
    for (int i = 0; i < SIZE; i += LANES) {
      VChrono.toInstantNanos(load(nanos, i), localNanoSteps).intoArray(out, i);
    }
  }

  // ---------------------------------------------------------------------------------------------
  // The sum, which changes both words

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public void plusNanosSecondsPreferred() {
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector nano = load(secondNano, i);
      LongVector deltaNano = load(deltaSecondNano, i);
      VChrono.plusNanos(load(seconds, i), nano, load(deltaSeconds, i), deltaNano)
          .intoArray(out, i);
      VChrono.plusNanosNano(nano, deltaNano).intoArray(outNano, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public void plusNanosMicrosPreferred() {
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector nano = load(microNano, i);
      LongVector deltaNano = load(deltaMicroNano, i);
      VChrono.plusNanosMicros(load(micros, i), nano, load(deltaMicros, i), deltaNano)
          .intoArray(out, i);
      VChrono.plusNanosMicrosNano(nano, deltaNano).intoArray(outNano, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public void plusNanosNanosPreferred() {
    for (int i = 0; i < SIZE; i += LANES) {
      VChrono.plusNanosOneLong(load(nanos, i), load(deltaNanos, i)).intoArray(out, i);
    }
  }
}

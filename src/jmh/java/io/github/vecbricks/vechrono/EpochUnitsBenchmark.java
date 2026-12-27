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
 * The cost of a row of the methods of epoch milliseconds and microseconds, against the loop that a
 * caller of {@link InstantVector} writes without them: a row ending in {@code ByHand} splits each
 * long by {@code Math.floorDiv} and {@code Math.floorMod} straight into the arrays of the result,
 * or joins the two words with exact arithmetic. A row ending in {@code Preferred} is the method.
 * Rows of one name take the same values, write into arrays that are there and allocate nothing.
 *
 * <p>A row ending in {@code OldKernel} or {@code NewKernel} is one loop with the split of {@link
 * EpochOldSplit} or that of {@link VChrono} in it, and nothing else differs, so the two choose
 * between the splits.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class EpochUnitsBenchmark {

  private static final VectorSpecies<Long> SPECIES = LongVector.SPECIES_PREFERRED;

  /** Three rows past a whole vector, so that the last ones go through the buffers. */
  static final int SIZE = 1027;

  long[] millis;
  long[] micros;
  InstantVector in;
  /** {@code in} with one row of {@code Long.MAX_VALUE} milliseconds, or microseconds. */
  InstantVector lastMilli;
  InstantVector lastMicro;
  InstantVector out;
  long[] counts;

  @Setup
  public void setUp() {
    var random = new SplittableRandom(679);
    // From 1970 to 2038.
    micros = random.longs(SIZE, 0, (1L << 31) * 1_000_000).toArray();
    millis = new long[SIZE];
    for (int i = 0; i < SIZE; i++) {
      millis[i] = Math.floorDiv(micros[i], 1000);
    }
    in = InstantVector.ofEpochMicros(micros);
    out = InstantVector.wrap(new long[SIZE], new long[SIZE]);
    counts = new long[SIZE];
    long[] one = millis.clone();
    one[SIZE / 2] = Long.MAX_VALUE;
    lastMilli = InstantVector.ofEpochMilli(one);
    one = micros.clone();
    one[SIZE / 2] = Long.MAX_VALUE;
    lastMicro = InstantVector.ofEpochMicros(one);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public InstantVector ofEpochMilliByHand() {
    long[] second = out.secondArray();
    long[] nano = out.nanoArray();
    for (int i = 0; i < SIZE; i++) {
      second[i] = Math.floorDiv(millis[i], 1000L);
      nano[i] = Math.floorMod(millis[i], 1000L) * 1_000_000L;
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public InstantVector ofEpochMilliPreferred() {
    return InstantVector.ofEpochMilli(millis, out);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public InstantVector ofEpochMicrosByHand() {
    long[] second = out.secondArray();
    long[] nano = out.nanoArray();
    for (int i = 0; i < SIZE; i++) {
      second[i] = Math.floorDiv(micros[i], 1_000_000L);
      nano[i] = Math.floorMod(micros[i], 1_000_000L) * 1_000L;
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public InstantVector ofEpochMicrosPreferred() {
    return InstantVector.ofEpochMicros(micros, out);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public InstantVector ofEpochMilliOldKernel() {
    long[] second = out.secondArray();
    long[] nano = out.nanoArray();
    int i = 0;
    for (; i < SPECIES.loopBound(SIZE); i += SPECIES.length()) {
      LongVector x = LongVector.fromArray(SPECIES, millis, i);
      LongVector whole = EpochOldSplit.secondOfMillis(x);
      whole.intoArray(second, i);
      EpochOldSplit.nanoOfMillis(x, whole).intoArray(nano, i);
    }
    for (; i < SIZE; i++) {
      second[i] = Math.floorDiv(millis[i], 1000L);
      nano[i] = Math.floorMod(millis[i], 1000L) * 1_000_000L;
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public InstantVector ofEpochMilliNewKernel() {
    long[] second = out.secondArray();
    long[] nano = out.nanoArray();
    int i = 0;
    for (; i < SPECIES.loopBound(SIZE); i += SPECIES.length()) {
      LongVector x = LongVector.fromArray(SPECIES, millis, i);
      LongVector whole = VChrono.splitMillis(x);
      whole.intoArray(second, i);
      VChrono.splitMillisNano(x, whole).intoArray(nano, i);
    }
    for (; i < SIZE; i++) {
      second[i] = Math.floorDiv(millis[i], 1000L);
      nano[i] = Math.floorMod(millis[i], 1000L) * 1_000_000L;
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public InstantVector ofEpochMicrosOldKernel() {
    long[] second = out.secondArray();
    long[] nano = out.nanoArray();
    int i = 0;
    for (; i < SPECIES.loopBound(SIZE); i += SPECIES.length()) {
      LongVector x = LongVector.fromArray(SPECIES, micros, i);
      LongVector whole = EpochOldSplit.secondOfMicros(x);
      whole.intoArray(second, i);
      EpochOldSplit.nanoOfMicros(x, whole).intoArray(nano, i);
    }
    for (; i < SIZE; i++) {
      second[i] = Math.floorDiv(micros[i], 1_000_000L);
      nano[i] = Math.floorMod(micros[i], 1_000_000L) * 1_000L;
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public InstantVector ofEpochMicrosNewKernel() {
    long[] second = out.secondArray();
    long[] nano = out.nanoArray();
    int i = 0;
    for (; i < SPECIES.loopBound(SIZE); i += SPECIES.length()) {
      LongVector x = LongVector.fromArray(SPECIES, micros, i);
      LongVector whole = VChrono.splitMicros(x);
      whole.intoArray(second, i);
      VChrono.splitMicrosNano(x, whole).intoArray(nano, i);
    }
    for (; i < SIZE; i++) {
      second[i] = Math.floorDiv(micros[i], 1_000_000L);
      nano[i] = Math.floorMod(micros[i], 1_000_000L) * 1_000L;
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] toEpochMilliByHand() {
    long[] s = in.secondArray();
    long[] n = in.nanoArray();
    for (int i = 0; i < SIZE; i++) {
      counts[i] = Math.addExact(Math.multiplyExact(s[i], 1000L), n[i] / 1_000_000);
    }
    return counts;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] toEpochMilliPreferred() {
    return in.toEpochMilli(counts);
  }

  /** As the row above, with one value at the end of a long, whose rows are then looked at. */
  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] toEpochMilliOneLastPreferred() {
    return lastMilli.toEpochMilli(counts);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] toEpochMicrosByHand() {
    long[] s = in.secondArray();
    long[] n = in.nanoArray();
    for (int i = 0; i < SIZE; i++) {
      counts[i] = Math.addExact(Math.multiplyExact(s[i], 1_000_000L), n[i] / 1000);
    }
    return counts;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] toEpochMicrosPreferred() {
    return in.toEpochMicros(counts);
  }

  /** As the row above, with one value at the end of a long, whose rows are then looked at. */
  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] toEpochMicrosOneLastPreferred() {
    return lastMicro.toEpochMicros(counts);
  }
}

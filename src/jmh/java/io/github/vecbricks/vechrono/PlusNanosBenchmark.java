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
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorOperators;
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
 * The cost of one instant plus a delta of its own, both words of it, by {@link VChrono#plusNanos}
 * and by {@code java.time}. The rows are named and compiled as in {@link ToLocalBenchmark}.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class PlusNanosBenchmark {

  /** So that the six arrays, 24 kB, stay in the first cache: a sum costs less than a miss. */
  static final int SIZE = 512;

  private static final long UNIT = 1_000_000_000;
  private static final VectorSpecies<Long> S256 = LongVector.SPECIES_256;
  private static final VectorSpecies<Long> PREFERRED = LongVector.SPECIES_PREFERRED;

  /** Whether half of the sums carry, in no order, or none does. */
  @Param({"half", "none"})
  public String inputs;

  long[] in;
  long[] inNano;
  long[] delta;
  long[] deltaNano;
  long[] out;
  long[] outNano;

  @Setup
  public void setUp() {
    long most = switch (inputs) {
      case "half" -> UNIT;
      case "none" -> UNIT / 2;
      default -> throw new IllegalArgumentException("no such inputs: " + inputs);
    };
    var random = new SplittableRandom(679);
    in = random.longs(SIZE, 0, 1L << 31).toArray();
    inNano = random.longs(SIZE, 0, most).toArray();
    delta = random.longs(SIZE, -86_400, 86_400).toArray();
    deltaNano = random.longs(SIZE, 0, most).toArray();
    out = new long[SIZE];
    outNano = new long[SIZE];
  }

  // ---------------------------------------------------------------------------------------------
  // One value at a time

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] javaTimeInstant() {
    for (int i = 0; i < SIZE; i++) {
      Instant sum = Instant.ofEpochSecond(in[i], inNano[i])
          .plusSeconds(delta[i]).plusNanos(deltaNano[i]);
      out[i] = sum.getEpochSecond();
      outNano[i] = sum.getNano();
    }
    return out;
  }

  /** A loop that C2 can turn into vectors by itself. */
  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] scalarLongs() {
    for (int i = 0; i < SIZE; i++) {
      long over = inNano[i] + deltaNano[i] - UNIT;
      long borrow = over >> 63;
      out[i] = in[i] + delta[i] + 1 + borrow;
      outNano[i] = over + (UNIT & borrow);
    }
    return out;
  }

  // ---------------------------------------------------------------------------------------------
  // The public form

  @CompilerControl(CompilerControl.Mode.INLINE)
  private long[] publicForm(VectorSpecies<Long> species) {
    for (int i = 0; i < SIZE; i += species.length()) {
      var nano = LongVector.fromArray(species, inNano, i);
      var added = LongVector.fromArray(species, deltaNano, i);
      VChrono.plusNanos(LongVector.fromArray(species, in, i), nano,
          LongVector.fromArray(species, delta, i), added).intoArray(out, i);
      VChrono.plusNanosNano(nano, added).intoArray(outNano, i);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] plusNanos256() {
    return publicForm(S256);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] plusNanosPreferred() {
    return publicForm(PREFERRED);
  }

  // ---------------------------------------------------------------------------------------------
  // The arms the public form is judged against

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] maskedAddPreferred() {
    for (int i = 0; i < SIZE; i += PREFERRED.length()) {
      var sum = LongVector.fromArray(PREFERRED, inNano, i)
          .add(LongVector.fromArray(PREFERRED, deltaNano, i));
      var carries = sum.compare(VectorOperators.GE, UNIT);
      LongVector.fromArray(PREFERRED, in, i).add(LongVector.fromArray(PREFERRED, delta, i))
          .add(1, carries).intoArray(out, i);
      sum.sub(UNIT, carries).intoArray(outNano, i);
    }
    return out;
  }

  /** With no mask: the sign of what is left of the unit is 0 or -1. */
  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] signPreferred() {
    for (int i = 0; i < SIZE; i += PREFERRED.length()) {
      var over = LongVector.fromArray(PREFERRED, inNano, i)
          .add(LongVector.fromArray(PREFERRED, deltaNano, i)).sub(UNIT);
      var borrow = over.lanewise(VectorOperators.ASHR, 63);
      LongVector.fromArray(PREFERRED, in, i).add(LongVector.fromArray(PREFERRED, delta, i))
          .add(1).add(borrow).intoArray(out, i);
      over.add(borrow.and(UNIT)).intoArray(outNano, i);
    }
    return out;
  }
}

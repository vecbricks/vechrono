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
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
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

/** The way back of {@link ToLocalBenchmark}: a local time's instant, over the same ranges. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class ToInstantBenchmark {

  static final int SIZE = ToLocalBenchmark.SIZE;

  private static final VectorSpecies<Long> S256 = LongVector.SPECIES_256;
  private static final VectorSpecies<Long> PREFERRED = LongVector.SPECIES_PREFERRED;

  @Param({"week", "year", "fouryears"})
  public String inputs;

  long[] in;
  long[] out;
  boolean[] live;
  private ZoneData data;
  private LocalSteps earlier;
  private LocalSteps gapEnd;
  private LocalSteps keptSteps;
  private long[] kept;

  /** The local times are drawn as the instants of {@link ToLocalBenchmark} are. */
  @Setup
  public void setUp() {
    var instants = new ToLocalBenchmark();
    instants.inputs = inputs;
    instants.setUp();
    in = instants.in;
    out = instants.out;
    live = instants.live;
    data = Zones.of(ToLocalBenchmark.ZONE.getRules());
    earlier = steps(Resolve.EARLIER);
    gapEnd = steps(Resolve.GAP_END);
    keptSteps = steps(Resolve.KEPT);
    kept = new long[SIZE];
    Arrays.setAll(kept, i -> in[i] - VChrono.toInstant(in[i], data, Resolve.EARLIER));
  }

  private LocalSteps steps(Resolve rule) {
    long least = Arrays.stream(in).min().orElseThrow();
    return LocalSteps.of(data, rule, least, Arrays.stream(in).max().orElseThrow());
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] javaTime() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = LocalDateTime.ofEpochSecond(in[i], 0, ZoneOffset.UTC)
          .atZone(ToLocalBenchmark.ZONE).toEpochSecond();
    }
    return out;
  }

  @CompilerControl(CompilerControl.Mode.INLINE)
  private long[] earlierForm(VectorSpecies<Long> species) {
    for (int i = 0; i < SIZE; i += species.length()) {
      VChrono.toInstant(LongVector.fromArray(species, in, i), earlier).intoArray(out, i);
    }
    return out;
  }

  @CompilerControl(CompilerControl.Mode.INLINE)
  private long[] gapEndForm(VectorSpecies<Long> species) {
    for (int i = 0; i < SIZE; i += species.length()) {
      VChrono.toInstantGapEnd(LongVector.fromArray(species, in, i), gapEnd).intoArray(out, i);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] earlier256() {
    return earlierForm(S256);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] earlierPreferred() {
    return earlierForm(PREFERRED);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] gapEnd256() {
    return gapEndForm(S256);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] gapEndPreferred() {
    return gapEndForm(PREFERRED);
  }

  /** One lane in ten is not live, here and in the other masked rows. */
  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] maskedEarlierPreferred() {
    for (int i = 0; i < SIZE; i += PREFERRED.length()) {
      VectorMask<Long> mask = VectorMask.fromArray(PREFERRED, live, i);
      VChrono.toInstant(LongVector.fromArray(PREFERRED, in, i), earlier, mask).intoArray(out, i);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] maskedGapEndPreferred() {
    for (int i = 0; i < SIZE; i += PREFERRED.length()) {
      VectorMask<Long> mask = VectorMask.fromArray(PREFERRED, live, i);
      VChrono.toInstantGapEnd(LongVector.fromArray(PREFERRED, in, i), gapEnd, mask)
          .intoArray(out, i);
    }
    return out;
  }

  @CompilerControl(CompilerControl.Mode.INLINE)
  private long[] keptForm(VectorSpecies<Long> species) {
    for (int i = 0; i < SIZE; i += species.length()) {
      VChrono.toInstantKept(LongVector.fromArray(species, in, i),
          LongVector.fromArray(species, kept, i), keptSteps).intoArray(out, i);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] kept256() {
    return keptForm(S256);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] keptPreferred() {
    return keptForm(PREFERRED);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] maskedKeptPreferred() {
    for (int i = 0; i < SIZE; i += PREFERRED.length()) {
      VectorMask<Long> mask = VectorMask.fromArray(PREFERRED, live, i);
      VChrono.toInstantKept(LongVector.fromArray(PREFERRED, in, i),
          LongVector.fromArray(PREFERRED, kept, i), keptSteps, mask).intoArray(out, i);
    }
    return out;
  }
}

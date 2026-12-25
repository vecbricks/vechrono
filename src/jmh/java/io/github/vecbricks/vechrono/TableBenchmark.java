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
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.zone.ZoneRules;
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
 * The table form over spans that hold more changes than the steps do, where it reads more of the
 * table and {@code java.time} remembers less. The rows are named and compiled as in {@link
 * ToLocalBenchmark}, whose zone this is.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class TableBenchmark {

  static final int SIZE = 4096;

  private static final VectorSpecies<Long> PREFERRED = LongVector.SPECIES_PREFERRED;

  /** Ten years, 10 kB of the table, and all it holds, 190 kB. */
  @Param({"decade", "twocenturies"})
  public String inputs;

  long[] in;
  long[] out = new long[SIZE];
  private ZoneRules rules;
  private ZoneTable table;
  private int[] ints;
  private long[] longs;

  @Setup
  public void setUp() {
    int[] years = switch (inputs) {
      case "decade" -> new int[] {2016, 2026};
      case "twocenturies" -> new int[] {1900, 2100};
      default -> throw new IllegalArgumentException("no such inputs: " + inputs);
    };
    in = new SplittableRandom(679).longs(SIZE, second(years[0]), second(years[1])).toArray();
    rules = ToLocalBenchmark.ZONE.getRules();
    table = ZoneTable.of(Zones.of(rules));
    ints = new int[2 * PREFERRED.length()];
    longs = new long[PREFERRED.length()];
  }

  private static long second(int year) {
    return LocalDate.of(year, 1, 1).atStartOfDay().toEpochSecond(ZoneOffset.UTC);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] javaTimeOffset() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = in[i] + rules.getOffset(Instant.ofEpochSecond(in[i])).getTotalSeconds();
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] tablePreferred() {
    for (int i = 0; i < SIZE; i += PREFERRED.length()) {
      VChrono.toLocal(LongVector.fromArray(PREFERRED, in, i), table, ints).intoArray(out, i);
    }
    return out;
  }

  /** The arm for a host whose gather is slow. */
  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] scalarLoadsPreferred() {
    for (int i = 0; i < SIZE; i += PREFERRED.length()) {
      var x = LongVector.fromArray(PREFERRED, in, i);
      x.add(TableLookup.scalarLoads(x, table, longs)).intoArray(out, i);
    }
    return out;
  }
}

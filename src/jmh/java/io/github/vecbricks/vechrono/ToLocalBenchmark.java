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
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneRules;
import java.time.zone.ZoneRulesProvider;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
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
 * The cost of one instant's local time, from an array of seconds to another, by steps and by {@code
 * java.time}. The zone is {@code America/New_York} and the values are in no order.
 *
 * <p>A row whose name ends in {@code 256}, {@code Preferred} or {@code Max} is a loop over vectors
 * of that species and must not allocate ({@code bench/alloc-check.py}).
 *
 * <p>No row is inlined into JMH's loop, which would hold its body twice: C2 stops inlining at a
 * graph of that size, and a row would then allocate where a caller's loop does not.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class ToLocalBenchmark {

  static final int SIZE = 4096;

  private static final VectorSpecies<Long> S256 = LongVector.SPECIES_256;
  private static final VectorSpecies<Long> PREFERRED = LongVector.SPECIES_PREFERRED;
  private static final VectorSpecies<Long> MAX = LongVector.SPECIES_MAX;

  static final ZoneId ZONE = ZoneId.of("America/New_York");

  /** A week with no change, a year of 2, and four years of 8. */
  @Param({"week", "year", "fouryears"})
  public String inputs;

  long[] in;
  long[] out;
  boolean[] live;
  private ZoneRules rules;
  private ZoneData data;
  private ZoneSteps steps;
  private ZoneSteps stepsOf8;
  private ZoneTable table;
  private int[] ints;
  private long[] longs;

  @Setup
  public void setUp() {
    long least = second(switch (inputs) {
      case "week" -> LocalDate.of(2025, 7, 7);
      case "year" -> LocalDate.of(2025, 1, 1);
      case "fouryears" -> LocalDate.of(2022, 1, 1);
      default -> throw new IllegalArgumentException("no such inputs: " + inputs);
    });
    long until = second(inputs.equals("week")
        ? LocalDate.of(2025, 7, 14) : LocalDate.of(2026, 1, 1));
    in = new SplittableRandom(679).longs(SIZE, least, until).toArray();
    out = new long[SIZE];
    live = new boolean[SIZE];
    for (int i = 0; i < SIZE; i++) {
      live[i] = i % 10 != 0;
    }
    rules = ZONE.getRules();
    data = Zones.of(rules);
    steps = ZoneSteps.of(data, least, until - 1);
    table = ZoneTable.of(data);
    ints = new int[2 * Math.max(S256.length(), MAX.length())];
    longs = new long[MAX.length()];
    stepsOf8 = ZoneSteps.of(data, least, until - 1, 8);
    System.out.println("# tzdb " + ZoneRulesProvider.getVersions(ZONE.getId()).lastEntry().getKey()
        + ", " + inputs + ": " + data.changes(least, until - 1) + " changes, "
        + steps.count() + " steps");
  }

  private static long second(LocalDate day) {
    return day.atStartOfDay().toEpochSecond(ZoneOffset.UTC);
  }

  // ---------------------------------------------------------------------------------------------
  // One value at a time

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
  public long[] scalarZoneData() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = VChrono.toLocal(in[i], data);
    }
    return out;
  }

  // ---------------------------------------------------------------------------------------------
  // The public form

  @CompilerControl(CompilerControl.Mode.INLINE)
  private long[] publicForm(VectorSpecies<Long> species, ZoneSteps s) {
    for (int i = 0; i < SIZE; i += species.length()) {
      VChrono.toLocal(LongVector.fromArray(species, in, i), s).intoArray(out, i);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] steps256() {
    return publicForm(S256, steps);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] stepsPreferred() {
    return publicForm(PREFERRED, steps);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] stepsMax() {
    return publicForm(MAX, steps);
  }

  /** What a caller pays for more steps than its range needs. */
  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] stepsOf8Preferred() {
    return publicForm(PREFERRED, stepsOf8);
  }

  /** One lane in ten is not live. */
  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] maskedPreferred() {
    for (int i = 0; i < SIZE; i += PREFERRED.length()) {
      VectorMask<Long> mask = VectorMask.fromArray(PREFERRED, live, i);
      VChrono.toLocal(LongVector.fromArray(PREFERRED, in, i), steps, mask).intoArray(out, i);
    }
    return out;
  }

  @CompilerControl(CompilerControl.Mode.INLINE)
  private long[] tableForm(VectorSpecies<Long> species) {
    for (int i = 0; i < SIZE; i += species.length()) {
      VChrono.toLocal(LongVector.fromArray(species, in, i), table, ints).intoArray(out, i);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] table256() {
    return tableForm(S256);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] tablePreferred() {
    return tableForm(PREFERRED);
  }

  // ---------------------------------------------------------------------------------------------
  // The arms the public form is judged against

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] tableByScalarLoadsPreferred() {
    for (int i = 0; i < SIZE; i += PREFERRED.length()) {
      var x = LongVector.fromArray(PREFERRED, in, i);
      x.add(TableLookup.scalarLoads(x, table, longs)).intoArray(out, i);
    }
    return out;
  }

  /** The arm with no mask, on every host. */
  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] noMaskPreferred() {
    for (int i = 0; i < SIZE; i += PREFERRED.length()) {
      var x = LongVector.fromArray(PREFERRED, in, i);
      x.add(ToLocal.noMaskOffset(x, steps)).intoArray(out, i);
    }
    return out;
  }

  /** The masked arm as a compiler writes it, each number broadcast once before the loop. */
  @CompilerControl(CompilerControl.Mode.INLINE)
  private long[] kernelShaped(VectorSpecies<Long> species) {
    ZoneSteps s = steps;
    int count = s.count();
    var base = LongVector.broadcast(species, s.base);
    var at0 = LongVector.broadcast(species, s.at0);
    var at1 = LongVector.broadcast(species, s.at1);
    var at2 = LongVector.broadcast(species, s.at2);
    var at3 = LongVector.broadcast(species, s.at3);
    var at4 = LongVector.broadcast(species, s.at4);
    var at5 = LongVector.broadcast(species, s.at5);
    var at6 = LongVector.broadcast(species, s.at6);
    var at7 = LongVector.broadcast(species, s.at7);
    var after0 = LongVector.broadcast(species, s.after0);
    var after1 = LongVector.broadcast(species, s.after1);
    var after2 = LongVector.broadcast(species, s.after2);
    var after3 = LongVector.broadcast(species, s.after3);
    var after4 = LongVector.broadcast(species, s.after4);
    var after5 = LongVector.broadcast(species, s.after5);
    var after6 = LongVector.broadcast(species, s.after6);
    var after7 = LongVector.broadcast(species, s.after7);
    for (int i = 0; i < SIZE; i += species.length()) {
      var x = LongVector.fromArray(species, in, i);
      var offset = base;
      if (count > 0) {
        offset = offset.blend(after0, x.compare(VectorOperators.GE, at0));
        offset = offset.blend(after1, x.compare(VectorOperators.GE, at1));
      }
      if (count == 8) {
        offset = offset.blend(after2, x.compare(VectorOperators.GE, at2));
        offset = offset.blend(after3, x.compare(VectorOperators.GE, at3));
        offset = offset.blend(after4, x.compare(VectorOperators.GE, at4));
        offset = offset.blend(after5, x.compare(VectorOperators.GE, at5));
        offset = offset.blend(after6, x.compare(VectorOperators.GE, at6));
        offset = offset.blend(after7, x.compare(VectorOperators.GE, at7));
      }
      x.add(offset).intoArray(out, i);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] kernelShaped256() {
    return kernelShaped(S256);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] kernelShapedPreferred() {
    return kernelShaped(PREFERRED);
  }
}

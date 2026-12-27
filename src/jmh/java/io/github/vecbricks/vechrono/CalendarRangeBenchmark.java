/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
package io.github.vecbricks.vechrono;

import static jdk.incubator.vector.VectorOperators.LSHR;
import static jdk.incubator.vector.VectorOperators.UNSIGNED_GT;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import jdk.incubator.vector.IntVector;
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
 * Three ways to find the year of a local time, to settle whether one form serves every year. The
 * first is {@link VChrono#getYear}, which finds the era of the day in doubles and takes every day.
 * The second finds it as {@code VarkaChrono} does, by a multiply and a shift on int lanes, and is
 * right only from 1 March -12800 to 29 February 42400. The third takes the second for a vector
 * whose days are all in that range, and the first for any other.
 *
 * <p>The rows are of 1900 to 2100 ({@code near}), of those with one at the end of the range
 * ({@code oneFar}), or of those with every 16th a long at random ({@code garbage}), as a row that
 * is not valid may hold. The second way is wrong past its range, so only its {@code near} row is a
 * form of the library.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class CalendarRangeBenchmark {

  static final int SIZE = 1024;
  /** Every row whose number is a multiple of this holds garbage in {@code garbage}. */
  static final int GARBAGE_EVERY = 16;

  private static final VectorSpecies<Long> SPECIES = LongVector.SPECIES_PREFERRED;

  /** The days from the first day of the narrow form to 1970-01-01: 32 eras, and March. */
  private static final long NARROW_BIAS =
      CalendarFields.MARCH_EPOCH_SHIFT + 32L * CalendarFields.ERA_DAYS;
  /** The last biased day that one carry makes right. */
  private static final long NARROW_LAST = 20_161_385;
  private static final int NARROW_ERA_M = 114;
  private static final int NARROW_ERA_K = 24;

  @Param({"near", "oneFar", "garbage"})
  public String rows;

  long[] in;
  long[] out;

  @Setup
  public void setUp() {
    var random = new SplittableRandom(679);
    long from = LocalDateTime.of(1900, 1, 1, 0, 0).toEpochSecond(ZoneOffset.UTC);
    long to = LocalDateTime.of(2100, 1, 1, 0, 0).toEpochSecond(ZoneOffset.UTC);
    in = random.longs(SIZE, from, to).toArray();
    out = new long[SIZE];
    switch (rows) {
      case "near" -> {
      }
      case "oneFar" -> in[SIZE / 2] = LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC);
      case "garbage" -> {
        for (int i = 0; i < SIZE; i += GARBAGE_EVERY) {
          in[i] = random.nextLong();
        }
      }
      default -> throw new IllegalArgumentException("rows: " + rows);
    }
  }

  /** The year as {@code VarkaChrono} finds it, for days in its range. */
  private static LongVector narrowYear(LongVector epochDay) {
    IntVector biased = epochDay.add(NARROW_BIAS).reinterpretAsInts();
    IntVector era = biased.mul(NARROW_ERA_M).lanewise(LSHR, NARROW_ERA_K);
    // One carry where the quotient is one short, as CalendarFields.julian has it.
    era = era.add(biased.sub(era.mul(CalendarFields.ERA_DAYS)).neg()
        .add(CalendarFields.ERA_DAYS - 1).lanewise(LSHR, 31));
    IntVector julian =
        CalendarFields.julian(biased.sub(era.mul(CalendarFields.ERA_DAYS)));
    IntVector yearOfEra = CalendarFields.yearOfEra(julian);
    return CalendarFields.signed(CalendarFields.year(
        era.sub(32), yearOfEra, CalendarFields.dayOfMarchYear(julian, yearOfEra)));
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] everyDay() {
    for (int i = 0; i < SIZE; i += SPECIES.length()) {
      VChrono.getYear(LongVector.fromArray(SPECIES, in, i)).intoArray(out, i);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] narrowOnly() {
    for (int i = 0; i < SIZE; i += SPECIES.length()) {
      var second = LongVector.fromArray(SPECIES, in, i);
      narrowYear(ClockFields.day(second)).intoArray(out, i);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] narrowWhereItCan() {
    for (int i = 0; i < SIZE; i += SPECIES.length()) {
      var day = ClockFields.day(LongVector.fromArray(SPECIES, in, i));
      // Unsigned, so that a day before the range is past its last too.
      if (day.add(NARROW_BIAS).compare(UNSIGNED_GT, NARROW_LAST).anyTrue()) {
        CalendarFields.year(day).intoArray(out, i);
      } else {
        narrowYear(day).intoArray(out, i);
      }
    }
    return out;
  }
}

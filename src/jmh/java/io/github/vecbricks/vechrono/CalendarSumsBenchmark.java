/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static jdk.incubator.vector.VectorOperators.ASHR;
import static jdk.incubator.vector.VectorOperators.EQ;
import static jdk.incubator.vector.VectorOperators.GE;
import static jdk.incubator.vector.VectorOperators.GT;
import static jdk.incubator.vector.VectorOperators.LE;
import static jdk.incubator.vector.VectorOperators.LSHL;
import static jdk.incubator.vector.VectorOperators.LSHR;
import static jdk.incubator.vector.VectorOperators.ULE;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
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
 * VChrono}, by {@code java.time} from the seconds and back, by a plain loop over longs for days and
 * months, and for months by the steps of Varka's kernel. The local times are of 1900 to 2100 and
 * the amounts small, as in a query. The rows are compiled as in {@link ToLocalBenchmark}.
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

  // ---------------------------------------------------------------------------------------------
  // Months and years

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] plusMonthsJavaTime() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = local(in[i]).plusMonths(amount[i]).toEpochSecond(ZoneOffset.UTC);
    }
    return out;
  }

  /** The steps of {@link CalendarSums} on one day, with the divisions left to C2. */
  private static long monthsLater(long day, long months) {
    long march = day + 719_468;
    long era = Math.floorDiv(march, 146_097L);
    long quad = 4 * (march - era * 146_097) + 3;
    long julian = quad + quad / 146_097 * 4;
    long numerator = julian % 1461 / 4 * 2141 + 197_913;
    long sum = julian / 1461 * 12 + (numerator >>> 16) - 3 + months;
    long eras = Math.floorDiv(sum, 4800L);
    long year = (sum - eras * 4800) / 12;
    long month = (sum - eras * 4800) % 12;
    long next = year + 1;
    long last = (next & 3) == 0 && (next % 100 != 0 || next == 400) ? 365 : 364;
    long dayOfYear = Math.min((979 * month + 18 >>> 5) + (numerator & 0xFFFF) / 2141,
        Math.min(979 * month + 965 >>> 5, last));
    return (era + eras) * 146_097 + year * 365 + year / 4 - year / 100 + dayOfYear - 719_468;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] plusMonthsScalar() {
    for (int i = 0; i < SIZE; i++) {
      long day = Math.floorDiv(in[i], SECONDS_PER_DAY);
      out[i] = in[i] + (monthsLater(day, amount[i]) - day) * SECONDS_PER_DAY;
    }
    return out;
  }

  @CompilerControl(CompilerControl.Mode.INLINE)
  private long[] plusMonths(VectorSpecies<Long> species) {
    for (int i = 0; i < SIZE; i += species.length()) {
      VChrono.plusMonths(LongVector.fromArray(species, in, i),
          LongVector.fromArray(species, amount, i)).intoArray(out, i);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] plusMonths256() {
    return plusMonths(S256);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] plusMonthsPreferred() {
    return plusMonths(PREFERRED);
  }

  /**
   * The sum as Varka's kernel of {@code add_months} makes it: the era on int lanes, the month
   * counted from January, and compares where it is before March. It is right for the years that
   * Varka takes and not for all of {@code LocalDateTime}'s.
   */
  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] plusMonthsVarka() {
    for (int i = 0; i < SIZE; i += PREFERRED.length()) {
      var second = LongVector.fromArray(PREFERRED, in, i);
      LongVector day = ClockFields.day(second);
      LongVector later = varkaMonthsLater(day.reinterpretAsInts(),
          LongVector.fromArray(PREFERRED, amount, i).reinterpretAsInts());
      second.add(later.sub(day).mul(SECONDS_PER_DAY)).intoArray(out, i);
    }
    return out;
  }

  private static LongVector varkaMonthsLater(IntVector day, IntVector months) {
    IntVector biased = day.add(719_468 + 32 * 146_097);
    IntVector era = biased.mul(114).lanewise(LSHR, 24);
    IntVector dayOfEra = biased.sub(era.mul(146_097));
    VectorMask<Integer> carry = dayOfEra.compare(GE, 146_097);
    era = era.add(1, carry);
    IntVector date = CalendarFields.marchDate(dayOfEra.sub(146_097, carry));
    IntVector numerator = date.and(511).mul(2141).add(197_913);
    IntVector marchMonth = numerator.lanewise(LSHR, 16);
    IntVector dayOfMonth = numerator.and(0xFFFF).mul(31_345).lanewise(LSHR, 26);
    VectorMask<Integer> january = marchMonth.compare(GT, 12);
    IntVector year = era.sub(32).mul(400).add(date.lanewise(LSHR, 9)).add(1, january);
    IntVector sum = marchMonth.sub(1).sub(12, january).add(months).add(24_000);
    IntVector years = sum.mul(43_691).lanewise(LSHR, 19);
    IntVector month = sum.sub(years.mul(12));
    year = year.add(years).sub(2000);
    VectorMask<Integer> early = month.compare(LE, 1);
    IntVector fromMarch = month.sub(2).add(12, early);
    IntVector start = fromMarch.mul(153).add(2).mul(52_429).lanewise(LSHR, 18);
    IntVector next = fromMarch.add(1).min(11).mul(153).add(2).mul(52_429).lanewise(LSHR, 18);
    VectorMask<Integer> leap = year.mul(1_073_750_999).and(0xC001F00F)
        .compare(ULE, 126_976);
    IntVector length = next.sub(start)
        .blend(start.neg().add(365).add(1, leap), fromMarch.compare(EQ, 11));
    IntVector marchYear = year.sub(1, early).add(12_800);
    IntVector toEra = marchYear.mul(5243).lanewise(LSHR, 21);
    IntVector yearOfEra = marchYear.sub(toEra.mul(400));
    return toEra.sub(32).mul(146_097).add(yearOfEra.mul(365)).add(yearOfEra.lanewise(LSHR, 2))
        .sub(yearOfEra.mul(41).lanewise(LSHR, 12)).add(start)
        .add(dayOfMonth.min(length.sub(1))).sub(719_468).reinterpretAsLongs()
        .lanewise(LSHL, 32).lanewise(ASHR, 32);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] plusYearsJavaTime() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = local(in[i]).plusYears(amount[i]).toEpochSecond(ZoneOffset.UTC);
    }
    return out;
  }

  @CompilerControl(CompilerControl.Mode.INLINE)
  private long[] plusYears(VectorSpecies<Long> species) {
    for (int i = 0; i < SIZE; i += species.length()) {
      VChrono.plusYears(LongVector.fromArray(species, in, i),
          LongVector.fromArray(species, amount, i)).intoArray(out, i);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] plusYears256() {
    return plusYears(S256);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long[] plusYearsPreferred() {
    return plusYears(PREFERRED);
  }
}

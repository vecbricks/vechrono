/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.Year;
import java.util.Arrays;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorShape;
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
 * What a program gains by making dates with {@link LocalDateVector#of}, and by taking days held as
 * ints to dates and back, a value. The rows are those of {@link LocalDateBenchmark}: {@code
 * javaTime*} makes an object a row, {@code scalarLongs*} is a loop over the longs, with the same
 * checks by hand, and {@code vechrono*} is the array type. Run them with C2's own choice of what to
 * inline ({@code -f inline=false} of {@code benchmark.yml}).
 *
 * <p>The days that are ints go through plain loops in the library, which C2 may make vectors of.
 * {@code lanes*} does them with the Vector API instead, and does not look at the range.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class LocalDateOfBenchmark {

  static final int VALUES = 4096;

  /** As many ints as a vector has longs. */
  private static final VectorSpecies<Integer> HALF =
      VectorSpecies.of(int.class, VectorShape.forBitSize(Rows.SPECIES.vectorBitSize() / 2));

  /** The fields of dates of 1900 to 2099 in no order. */
  @State(Scope.Thread)
  public static class Fields {

    @Param({"64", "1024", "4096"})
    public int size;

    long[] day;
    long[] year;
    long[] month;
    long[] dayOfMonth;
    long[] to;
    long[][][] in;
    LocalDateVector[] out;

    @Setup
    public void setUp() {
      var random = new SplittableRandom(679);
      day = random.longs(VALUES, LocalDate.of(1900, 1, 1).toEpochDay(),
          LocalDate.of(2100, 1, 1).toEpochDay()).toArray();
      LocalDate[] dates = Arrays.stream(day).mapToObj(LocalDate::ofEpochDay)
          .toArray(LocalDate[]::new);
      year = Arrays.stream(dates).mapToLong(LocalDate::getYear).toArray();
      month = Arrays.stream(dates).mapToLong(LocalDate::getMonthValue).toArray();
      dayOfMonth = Arrays.stream(dates).mapToLong(LocalDate::getDayOfMonth).toArray();
      to = new long[VALUES];
      in = new long[VALUES / size][][];
      Arrays.setAll(in, c -> new long[][] {JavaTimeBenchmark.part(year, c, size),
          JavaTimeBenchmark.part(month, c, size), JavaTimeBenchmark.part(dayOfMonth, c, size)});
      out = new LocalDateVector[VALUES / size];
      Arrays.setAll(out, c -> new LocalDateVector(size));
    }
  }

  private static long epochDay(long year, long month, long dayOfMonth) {
    if (year < Year.MIN_VALUE || year > Year.MAX_VALUE || month < 1 || month > 12
        || dayOfMonth < 1 || dayOfMonth > 31 || dayOfMonth > 28 && dayOfMonth > (month == 2
            ? Year.isLeap(year) ? 29 : 28 : 30 + ((month ^ month >>> 3) & 1))) {
      throw new DateTimeException("no date");
    }
    long y = month < 3 ? year - 1 : year;
    long m = month < 3 ? month + 12 : month;
    return 365 * y + (y >> 2) - Math.floorDiv(y, 100) + Math.floorDiv(y, 400)
        + (979 * m - 2919 >> 5) + dayOfMonth - 719_469;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDate[] javaTimeOf(Fields s) {
    var to = new LocalDate[VALUES];
    for (int i = 0; i < VALUES; i++) {
      to[i] = LocalDate.of((int) s.year[i], (int) s.month[i], (int) s.dayOfMonth[i]);
    }
    return to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsOf(Fields s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = epochDay(s.year[i], s.month[i], s.dayOfMonth[i]);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDateVector[] vechronoOf(Fields s) {
    for (int c = 0; c < s.in.length; c++) {
      LocalDateVector.of(s.in[c][0], s.in[c][1], s.in[c][2], s.out[c]);
    }
    return s.out;
  }

  /** The days of such dates as ints. */
  @State(Scope.Thread)
  public static class Ints {

    @Param({"64", "1024", "4096"})
    public int size;

    int[] flat;
    LocalDate[] dates;
    int[] to;
    int[][] in;
    LocalDateVector[] inDates;
    LocalDateVector[] out;
    int[][] outInts;

    @Setup
    public void setUp() {
      flat = new SplittableRandom(679).ints(VALUES,
          (int) LocalDate.of(1900, 1, 1).toEpochDay(),
          (int) LocalDate.of(2100, 1, 1).toEpochDay()).toArray();
      dates = Arrays.stream(flat).mapToObj(LocalDate::ofEpochDay).toArray(LocalDate[]::new);
      to = new int[VALUES];
      in = new int[VALUES / size][];
      Arrays.setAll(in, c -> Arrays.copyOfRange(flat, c * size, (c + 1) * size));
      inDates = Arrays.stream(in).map(LocalDateVector::ofEpochDay)
          .toArray(LocalDateVector[]::new);
      out = new LocalDateVector[in.length];
      Arrays.setAll(out, c -> new LocalDateVector(size));
      outInts = new int[in.length][size];
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDate[] javaTimeOfEpochDayInts(Ints s) {
    var to = new LocalDate[VALUES];
    for (int i = 0; i < VALUES; i++) {
      to[i] = LocalDate.ofEpochDay(s.flat[i]);
    }
    return to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDateVector[] vechronoOfEpochDayInts(Ints s) {
    for (int c = 0; c < s.in.length; c++) {
      LocalDateVector.ofEpochDay(s.in[c], s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDateVector[] lanesOfEpochDayInts(Ints s) {
    for (int c = 0; c < s.in.length; c++) {
      long[] to = s.out[c].epochDayArray();
      for (int i = 0; i < to.length; i += Rows.LANES) {
        IntVector.fromArray(HALF, s.in[c], i)
            .convertShape(VectorOperators.I2L, Rows.SPECIES, 0).reinterpretAsLongs()
            .intoArray(to, i);
      }
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public int[] javaTimeToEpochDayInt(Ints s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = Math.toIntExact(s.dates[i].toEpochDay());
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public int[][] vechronoToEpochDayInt(Ints s) {
    for (int c = 0; c < s.in.length; c++) {
      s.inDates[c].toEpochDayInt(s.outInts[c]);
    }
    return s.outInts;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public int[][] lanesToEpochDayInt(Ints s) {
    for (int c = 0; c < s.in.length; c++) {
      long[] from = s.inDates[c].epochDayArray();
      for (int i = 0; i < from.length; i += Rows.LANES) {
        LongVector.fromArray(Rows.SPECIES, from, i)
            .convertShape(VectorOperators.L2I, HALF, 0).reinterpretAsInts()
            .intoArray(s.outInts[c], i);
      }
    }
    return s.outInts;
  }
}

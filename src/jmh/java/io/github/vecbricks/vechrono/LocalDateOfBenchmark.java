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
 * What a program gains by making dates with {@link LocalDateVector#of}, a value. The rows are those
 * of {@link LocalDateBenchmark}: {@code javaTime*} makes an object a row, {@code scalarLongs*} is a
 * loop over the longs, with the same checks by hand, and {@code vechrono*} is the array type. Run
 * them with C2's own choice of what to inline ({@code -f inline=false} of {@code benchmark.yml}).
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class LocalDateOfBenchmark {

  static final int VALUES = 4096;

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
}

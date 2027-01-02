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
import java.time.LocalDateTime;
import java.time.ZoneOffset;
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
 * What a program gains by making local times with {@link LocalDateTimeVector#of}, a value. {@code
 * javaTime*} makes an object a row, {@code scalarLongs*} is a loop over the longs, with the same
 * checks by hand, and {@code vechrono*} is the array type. Run them with C2's own choice of what to
 * inline ({@code -f inline=false} of {@code benchmark.yml}).
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class LocalDateTimeOfBenchmark {

  static final int VALUES = 4096;

  /** The fields of local times of 1900 to 2099 in no order. */
  @State(Scope.Thread)
  public static class Fields {

    @Param({"64", "1024", "4096"})
    public int size;

    LocalDateTime[] local;
    long[][] field;
    long[] toSecond;
    long[] toNano;
    long[][][] in;
    LocalDateTimeVector[] out;

    @Setup
    public void setUp() {
      var random = new SplittableRandom(679);
      long first = LocalDateTime.of(1900, 1, 1, 0, 0).toEpochSecond(ZoneOffset.UTC);
      long end = LocalDateTime.of(2100, 1, 1, 0, 0).toEpochSecond(ZoneOffset.UTC);
      local = new LocalDateTime[VALUES];
      Arrays.setAll(local, i -> LocalDateTime.ofEpochSecond(
          random.nextLong(first, end), random.nextInt(1_000_000_000), ZoneOffset.UTC));
      field = new long[][] {
          Arrays.stream(local).mapToLong(LocalDateTime::getYear).toArray(),
          Arrays.stream(local).mapToLong(LocalDateTime::getMonthValue).toArray(),
          Arrays.stream(local).mapToLong(LocalDateTime::getDayOfMonth).toArray(),
          Arrays.stream(local).mapToLong(LocalDateTime::getHour).toArray(),
          Arrays.stream(local).mapToLong(LocalDateTime::getMinute).toArray(),
          Arrays.stream(local).mapToLong(LocalDateTime::getSecond).toArray(),
          Arrays.stream(local).mapToLong(LocalDateTime::getNano).toArray()};
      toSecond = new long[VALUES];
      toNano = new long[VALUES];
      in = new long[VALUES / size][][];
      Arrays.setAll(in, c -> Arrays.stream(field)
          .map(word -> JavaTimeBenchmark.part(word, c, size)).toArray(long[][]::new));
      out = new LocalDateTimeVector[VALUES / size];
      Arrays.setAll(out, c -> new LocalDateTimeVector(size));
    }
  }

  private static long epochSecond(
      long year, long month, long dayOfMonth, long hour, long minute, long second, long nano) {
    if (hour < 0 || hour > 23 || minute < 0 || minute > 59 || second < 0 || second > 59
        || nano < 0 || nano > 999_999_999) {
      throw new DateTimeException("no time");
    }
    return LocalDateOfBenchmark.epochDay(year, month, dayOfMonth) * 86_400
        + hour * 3600 + minute * 60 + second;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDateTime[] javaTimeOf(Fields s) {
    var to = new LocalDateTime[VALUES];
    long[][] f = s.field;
    for (int i = 0; i < VALUES; i++) {
      to[i] = LocalDateTime.of((int) f[0][i], (int) f[1][i], (int) f[2][i], (int) f[3][i],
          (int) f[4][i], (int) f[5][i], (int) f[6][i]);
    }
    return to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsOf(Fields s) {
    long[] year = s.field[0];
    long[] month = s.field[1];
    long[] dayOfMonth = s.field[2];
    long[] hour = s.field[3];
    long[] minute = s.field[4];
    long[] second = s.field[5];
    long[] nano = s.field[6];
    for (int i = 0; i < VALUES; i++) {
      s.toSecond[i] = epochSecond(
          year[i], month[i], dayOfMonth[i], hour[i], minute[i], second[i], nano[i]);
      s.toNano[i] = nano[i];
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDateTimeVector[] vechronoOf(Fields s) {
    for (int c = 0; c < s.in.length; c++) {
      long[][] f = s.in[c];
      LocalDateTimeVector.of(f[0], f[1], f[2], f[3], f[4], f[5], f[6], s.out[c]);
    }
    return s.out;
  }
}

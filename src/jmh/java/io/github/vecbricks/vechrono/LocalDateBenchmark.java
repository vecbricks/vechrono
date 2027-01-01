/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.LocalDate;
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
 * What a program gains by calling {@link LocalDateVector} and not {@code java.time}, a value. The
 * rows are those of {@link JavaTimeBenchmark}, over dates: {@code javaTimeAtStartOfDay} starts from
 * objects that are there, {@code scalarLongs*} is a loop over the longs, and {@code vechrono*} is
 * the array type, into a result that is there. A {@code LocalDateTime} holds its date, so {@code
 * toLocalDate} starts from seconds. Run them with C2's own choice of what to inline ({@code -f
 * inline=false} of {@code benchmark.yml}).
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class LocalDateBenchmark {

  static final int VALUES = 4096;

  /** Dates of 1900 to 2099 in no order, and a second of each. */
  @State(Scope.Thread)
  public static class Dates {

    @Param({"64", "1024", "4096"})
    public int size;

    long[] day;
    long[] second;
    long[] to;
    long[] toNano;
    LocalDate[] dates;
    LocalDateVector[] in;
    LocalDateTimeVector[] inLocal;
    LocalDateVector[] outDate;
    LocalDateTimeVector[] outLocal;

    @Setup
    public void setUp() {
      var random = new SplittableRandom(679);
      day = random.longs(VALUES, LocalDate.of(1900, 1, 1).toEpochDay(),
          LocalDate.of(2100, 1, 1).toEpochDay()).toArray();
      second = Arrays.stream(day).map(d -> d * 86_400 + random.nextInt(86_400)).toArray();
      to = new long[VALUES];
      toNano = new long[VALUES];
      dates = new LocalDate[VALUES];
      Arrays.setAll(dates, i -> LocalDate.ofEpochDay(day[i]));
      int calls = VALUES / size;
      in = new LocalDateVector[calls];
      Arrays.setAll(in, c -> LocalDateVector.wrap(JavaTimeBenchmark.part(day, c, size)));
      inLocal = new LocalDateTimeVector[calls];
      Arrays.setAll(inLocal, c -> LocalDateTimeVector.wrap(
          JavaTimeBenchmark.part(second, c, size), new long[size]));
      outDate = new LocalDateVector[calls];
      Arrays.setAll(outDate, c -> new LocalDateVector(size));
      outLocal = new LocalDateTimeVector[calls];
      Arrays.setAll(outLocal, c -> new LocalDateTimeVector(size));
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDateTime[] javaTimeAtStartOfDay(Dates s) {
    var to = new LocalDateTime[VALUES];
    for (int i = 0; i < VALUES; i++) {
      to[i] = s.dates[i].atStartOfDay();
    }
    return to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsAtStartOfDay(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.day[i] * 86_400;
      s.toNano[i] = 0;
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDateTimeVector[] vechronoAtStartOfDay(Dates s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].atStartOfDay(s.outLocal[c]);
    }
    return s.outLocal;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDate[] javaTimeToLocalDateOfSeconds(Dates s) {
    var to = new LocalDate[VALUES];
    for (int i = 0; i < VALUES; i++) {
      to[i] = LocalDateTime.ofEpochSecond(s.second[i], 0, ZoneOffset.UTC).toLocalDate();
    }
    return to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsToLocalDate(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = Math.floorDiv(s.second[i], 86_400L);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDateVector[] vechronoToLocalDate(Dates s) {
    for (int c = 0; c < s.in.length; c++) {
      s.inLocal[c].toLocalDate(s.outDate[c]);
    }
    return s.outDate;
  }
}

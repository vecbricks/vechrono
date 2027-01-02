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
import java.time.Year;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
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
 * rows are those of {@link JavaTimeBenchmark}, over dates: {@code javaTimeGetYear} reads objects
 * that are there, {@code javaTimeGetYearOfDays} makes each from its epoch day first, {@code
 * scalarLongs*} is a loop over the longs that computes the calendar by hand, and {@code vechrono*}
 * is the array type, into a result that is there. A {@code LocalDateTime} holds its date, so {@code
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
    long[] amount;
    long[] end;
    long[] to;
    long[] toNano;
    LocalDate[] dates;
    LocalDate[] ends;
    LocalDateVector[] in;
    long[][] amounts;
    LocalDateVector[] endIn;
    LocalDateTimeVector[] inLocal;
    long[][] out;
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
      amount = random.longs(VALUES, -40, 40).toArray();
      amounts = new long[calls][];
      Arrays.setAll(amounts, c -> JavaTimeBenchmark.part(amount, c, size));
      // Up to ten years away, either way.
      end = Arrays.stream(day).map(d -> d + random.nextInt(-3650, 3651)).toArray();
      ends = new LocalDate[VALUES];
      Arrays.setAll(ends, i -> LocalDate.ofEpochDay(end[i]));
      endIn = new LocalDateVector[calls];
      Arrays.setAll(endIn, c -> LocalDateVector.wrap(JavaTimeBenchmark.part(end, c, size)));
      out = new long[calls][size];
      outDate = new LocalDateVector[calls];
      Arrays.setAll(outDate, c -> new LocalDateVector(size));
      outLocal = new LocalDateTimeVector[calls];
      Arrays.setAll(outLocal, c -> new LocalDateTimeVector(size));
    }
  }

  private static long year(long day) {
    long march = day + 719_468;
    int julian = JavaTimeBenchmark.julian(march);
    return Math.floorDiv(march, 146_097L) * 400 + julian / 1461
        + (julian % 1461 / 4 >= 306 ? 1 : 0);
  }

  private static long dayOfMonth(long day) {
    int numerator = 2141 * (JavaTimeBenchmark.julian(day + 719_468) % 1461 / 4) + 197_913;
    return (numerator & 0xFFFF) / 2141 + 1;
  }

  private static long lengthOfMonth(long day) {
    int julian = JavaTimeBenchmark.julian(day + 719_468);
    int month = 2141 * (julian % 1461 / 4) + 197_913 >>> 16;
    return month == 14 ? Year.isLeap(julian / 1461 + 1) ? 29 : 28
        : month == 4 || month == 6 || month == 9 || month == 11 ? 30 : 31;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetYear(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.dates[i].getYear();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetYearOfDays(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = LocalDate.ofEpochDay(s.day[i]).getYear();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsGetYear(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = year(s.day[i]);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoGetYear(Dates s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].getYear(s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetDayOfMonth(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.dates[i].getDayOfMonth();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetDayOfMonthOfDays(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = LocalDate.ofEpochDay(s.day[i]).getDayOfMonth();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsGetDayOfMonth(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = dayOfMonth(s.day[i]);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoGetDayOfMonth(Dates s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].getDayOfMonth(s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeLengthOfMonth(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.dates[i].lengthOfMonth();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeLengthOfMonthOfDays(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = LocalDate.ofEpochDay(s.day[i]).lengthOfMonth();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsLengthOfMonth(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = lengthOfMonth(s.day[i]);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoLengthOfMonth(Dates s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].lengthOfMonth(s.out[c]);
    }
    return s.out;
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

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDate[] javaTimePlusDays(Dates s) {
    var to = new LocalDate[VALUES];
    for (int i = 0; i < VALUES; i++) {
      to[i] = s.dates[i].plusDays(s.amount[i]);
    }
    return to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsPlusDays(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.day[i] + s.amount[i];
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDateVector[] vechronoPlusDays(Dates s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].plusDays(s.amounts[c], s.outDate[c]);
    }
    return s.outDate;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDate[] javaTimePlusMonths(Dates s) {
    var to = new LocalDate[VALUES];
    for (int i = 0; i < VALUES; i++) {
      to[i] = s.dates[i].plusMonths(s.amount[i]);
    }
    return to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsPlusMonths(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = CalendarSumsBenchmark.monthsLater(s.day[i], s.amount[i]);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDateVector[] vechronoPlusMonths(Dates s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].plusMonths(s.amounts[c], s.outDate[c]);
    }
    return s.outDate;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDate[] javaTimePlusYears(Dates s) {
    var to = new LocalDate[VALUES];
    for (int i = 0; i < VALUES; i++) {
      to[i] = s.dates[i].plusYears(s.amount[i]);
    }
    return to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsPlusYears(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = CalendarSumsBenchmark.monthsLater(s.day[i], 12 * s.amount[i]);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDateVector[] vechronoPlusYears(Dates s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].plusYears(s.amounts[c], s.outDate[c]);
    }
    return s.outDate;
  }

  private static long monthsUntil(long day, long end) {
    return (CalendarUntilBenchmark.packed(end) - CalendarUntilBenchmark.packed(day)) / 32;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeUntilDays(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.dates[i].until(s.ends[i], ChronoUnit.DAYS);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsUntilDays(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.end[i] - s.day[i];
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoUntilDays(Dates s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].until(s.endIn[c], ChronoUnit.DAYS, s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeUntilMonths(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.dates[i].until(s.ends[i], ChronoUnit.MONTHS);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsUntilMonths(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = monthsUntil(s.day[i], s.end[i]);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoUntilMonths(Dates s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].until(s.endIn[c], ChronoUnit.MONTHS, s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeUntilYears(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.dates[i].until(s.ends[i], ChronoUnit.YEARS);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsUntilYears(Dates s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = monthsUntil(s.day[i], s.end[i]) / 12;
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoUntilYears(Dates s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].until(s.endIn[c], ChronoUnit.YEARS, s.out[c]);
    }
    return s.out;
  }
}

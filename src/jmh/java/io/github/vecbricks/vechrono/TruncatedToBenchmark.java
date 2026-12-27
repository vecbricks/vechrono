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
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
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
 * {@code truncatedTo} hours and days of local times of 1970 to 2038, and of date-times in New York
 * from 2020 on. Every row takes the same values and writes each word of each result, two or with a
 * zone's offset three, into arrays that are there.
 *
 * <p>{@code javaTime*} reads objects that are there, and {@code javaTime*OfSeconds} starts from the
 * longs that the other rows take; both make the object that {@code truncatedTo} returns, since
 * {@code java.time} has no other way. {@code scalarLongs*} is the same by {@code Math.floorMod}; a
 * zone has no such loop, since it needs the zone's rules.
 *
 * <p>These rows are for a program's own loop, so run them with C2's own choice of what to inline
 * ({@code -f inline=false} of {@code benchmark.yml}). A row does {@link #VALUES} values, and the
 * array type does them {@code size} a call.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class TruncatedToBenchmark {

  static final int VALUES = 4096;

  /** Local times, and arrays for their results. */
  @State(Scope.Thread)
  public static class Times {

    @Param({"64", "1024", "4096"})
    public int size;

    long[] second;
    long[] nano;
    long[] toSecond;
    long[] toNano;
    LocalDateTime[] locals;
    LocalDateTimeVector[] in;
    LocalDateTimeVector[] out;

    @Setup
    public void setUp() {
      var random = new SplittableRandom(679);
      second = random.longs(VALUES, 0, 1L << 31).toArray();
      nano = random.longs(VALUES, 0, 1_000_000_000).toArray();
      toSecond = new long[VALUES];
      toNano = new long[VALUES];
      locals = new LocalDateTime[VALUES];
      for (int i = 0; i < VALUES; i++) {
        locals[i] = LocalDateTime.ofEpochSecond(second[i], (int) nano[i], ZoneOffset.UTC);
      }
      in = new LocalDateTimeVector[VALUES / size];
      out = new LocalDateTimeVector[VALUES / size];
      for (int c = 0; c < in.length; c++) {
        in[c] = LocalDateTimeVector.wrap(Arrays.copyOfRange(second, c * size, (c + 1) * size),
            Arrays.copyOfRange(nano, c * size, (c + 1) * size));
        out[c] = LocalDateTimeVector.wrap(new long[size], new long[size]);
      }
    }
  }

  /**
   * Date-times of one zone, and arrays for their results. The range chooses the form, as in {@link
   * OfInstantBenchmark}: a year is 2 steps, four years 8, and a century a row at a time.
   */
  @State(Scope.Thread)
  public static class Zoned {

    private static final long YEAR = 31_556_952;
    private static final long Y2020 = 1_577_836_800;

    @Param({"64", "1024", "4096"})
    public int size;

    @Param({"year", "fouryears", "century"})
    public String range;

    final ZoneId zone = ZoneId.of("America/New_York");

    long[] second;
    long[] nano;
    long[] toSecond;
    long[] toNano;
    long[] toOffset;
    ZonedDateTime[] dateTimes;
    ZonedDateTimeVector[] in;
    ZonedDateTimeVector[] out;

    @Setup
    public void setUp() {
      long years = switch (range) {
        case "year" -> 1;
        case "fouryears" -> 4;
        case "century" -> 75;
        default -> throw new IllegalArgumentException("no such range: " + range);
      };
      var random = new SplittableRandom(679);
      second = random.longs(VALUES, Y2020, Y2020 + years * YEAR).toArray();
      nano = random.longs(VALUES, 0, 1_000_000_000).toArray();
      toSecond = new long[VALUES];
      toNano = new long[VALUES];
      toOffset = new long[VALUES];
      dateTimes = new ZonedDateTime[VALUES];
      for (int i = 0; i < VALUES; i++) {
        dateTimes[i] = Instant.ofEpochSecond(second[i], nano[i]).atZone(zone);
      }
      in = new ZonedDateTimeVector[VALUES / size];
      out = new ZonedDateTimeVector[VALUES / size];
      for (int c = 0; c < in.length; c++) {
        in[c] = InstantVector.wrap(Arrays.copyOfRange(second, c * size, (c + 1) * size),
            Arrays.copyOfRange(nano, c * size, (c + 1) * size)).atZone(zone);
        out[c] = InstantVector.wrap(new long[size], new long[size]).atZone(zone);
      }
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeToHour(Times s) {
    for (int i = 0; i < VALUES; i++) {
      LocalDateTime to = s.locals[i].truncatedTo(ChronoUnit.HOURS);
      s.toSecond[i] = to.toEpochSecond(ZoneOffset.UTC);
      s.toNano[i] = to.getNano();
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeToHourOfSeconds(Times s) {
    for (int i = 0; i < VALUES; i++) {
      LocalDateTime to = LocalDateTime
          .ofEpochSecond(s.second[i], (int) s.nano[i], ZoneOffset.UTC)
          .truncatedTo(ChronoUnit.HOURS);
      s.toSecond[i] = to.toEpochSecond(ZoneOffset.UTC);
      s.toNano[i] = to.getNano();
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsToHour(Times s) {
    for (int i = 0; i < VALUES; i++) {
      s.toSecond[i] = s.second[i] - Math.floorMod(s.second[i], 3600L);
      s.toNano[i] = 0;
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDateTimeVector[] vechronoToHour(Times s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].truncatedTo(ChronoUnit.HOURS, s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeToDay(Times s) {
    for (int i = 0; i < VALUES; i++) {
      LocalDateTime to = s.locals[i].truncatedTo(ChronoUnit.DAYS);
      s.toSecond[i] = to.toEpochSecond(ZoneOffset.UTC);
      s.toNano[i] = to.getNano();
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeToDayOfSeconds(Times s) {
    for (int i = 0; i < VALUES; i++) {
      LocalDateTime to = LocalDateTime
          .ofEpochSecond(s.second[i], (int) s.nano[i], ZoneOffset.UTC)
          .truncatedTo(ChronoUnit.DAYS);
      s.toSecond[i] = to.toEpochSecond(ZoneOffset.UTC);
      s.toNano[i] = to.getNano();
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsToDay(Times s) {
    for (int i = 0; i < VALUES; i++) {
      s.toSecond[i] = s.second[i] - Math.floorMod(s.second[i], 86_400L);
      s.toNano[i] = 0;
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDateTimeVector[] vechronoToDay(Times s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].truncatedTo(ChronoUnit.DAYS, s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeZonedToHour(Zoned s) {
    for (int i = 0; i < VALUES; i++) {
      ZonedDateTime to = s.dateTimes[i]
          .truncatedTo(ChronoUnit.HOURS);
      s.toSecond[i] = to.toEpochSecond();
      s.toNano[i] = to.getNano();
      s.toOffset[i] = to.getOffset().getTotalSeconds();
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeZonedToHourOfSeconds(Zoned s) {
    for (int i = 0; i < VALUES; i++) {
      ZonedDateTime to = Instant.ofEpochSecond(s.second[i], s.nano[i]).atZone(s.zone)
          .truncatedTo(ChronoUnit.HOURS);
      s.toSecond[i] = to.toEpochSecond();
      s.toNano[i] = to.getNano();
      s.toOffset[i] = to.getOffset().getTotalSeconds();
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public ZonedDateTimeVector[] vechronoZonedToHour(Zoned s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].truncatedTo(ChronoUnit.HOURS, s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeZonedToDay(Zoned s) {
    for (int i = 0; i < VALUES; i++) {
      ZonedDateTime to = s.dateTimes[i]
          .truncatedTo(ChronoUnit.DAYS);
      s.toSecond[i] = to.toEpochSecond();
      s.toNano[i] = to.getNano();
      s.toOffset[i] = to.getOffset().getTotalSeconds();
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeZonedToDayOfSeconds(Zoned s) {
    for (int i = 0; i < VALUES; i++) {
      ZonedDateTime to = Instant.ofEpochSecond(s.second[i], s.nano[i]).atZone(s.zone)
          .truncatedTo(ChronoUnit.DAYS);
      s.toSecond[i] = to.toEpochSecond();
      s.toNano[i] = to.getNano();
      s.toOffset[i] = to.getOffset().getTotalSeconds();
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public ZonedDateTimeVector[] vechronoZonedToDay(Zoned s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].truncatedTo(ChronoUnit.DAYS, s.out[c]);
    }
    return s.out;
  }
}

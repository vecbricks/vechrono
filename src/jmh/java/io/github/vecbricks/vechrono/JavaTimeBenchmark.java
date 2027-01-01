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
import java.time.Year;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.zone.ZoneRules;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.IsoFields;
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
 * What a program gains by calling an array type and not {@code java.time}, a value. The rows of a
 * method take the same values and leave the same ones: {@code javaTime*}, the loop over objects
 * that a user writes; {@code scalarLongs*}, a loop over arrays of longs, which asks {@code
 * ZoneRules}; {@code scalarSearch*}, the same loop with a search of the zone's changes in an array,
 * by this library's scalar code; and {@code vechrono*}, the array type, into a result that is
 * there.
 *
 * <p>The clock fields have no zone, so their {@code scalarLongs*} row takes the second of the day
 * with {@code Math.floorMod}. They have two rows of {@code java.time}: {@code javaTimeGetHour}
 * reads the field of objects that are there, and {@code javaTimeGetHourOfSeconds} starts from the
 * longs that the other rows take, so it makes each object first. The date fields'
 * {@code scalarLongs*} rows compute the calendar by hand.
 *
 * <p>These rows are for a program's own loop, so run them with C2's own choice of what to inline
 * ({@code -f inline=false} of {@code benchmark.yml}).
 *
 * <p>A row does {@link #VALUES} values, and the array type does them {@code size} a call: it checks
 * the rows and chooses a form once a call, which a short array pays for with fewer values.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class JavaTimeBenchmark {

  static final int VALUES = 4096;

  private static final long NANOS = 1_000_000_000;

  /** Values in no order, in {@code America/New_York}. */
  @State(Scope.Thread)
  public static class Zoned {

    /**
     * The years, by what the array type does with them: no change of the offset in a week of
     * January; 2 changes; 8, the most that steps take; the table; and, for two centuries, which
     * start before the table's years, a block of rows at a time. {@code oneforever} is {@code
     * fouryears} but for one 9999-12-31 in each array, which many data sets hold for "no date".
     * {@code atZone} and {@code ofLocal} of the local times do the same, by a table of their own.
     */
    @Param({"week", "year", "fouryears", "oneforever", "decade", "twocenturies"})
    public String inputs;

    @Param({"64", "1024", "4096"})
    public int size;

    ZoneId zone;
    ZoneRules rules;
    long[] second;
    long[] local;
    long[] offset;
    long[] nano;
    long[] toSecond;
    long[] toNano;
    Instant[] instants;
    LocalDateTime[] locals;
    InstantVector[] in;
    LocalDateTimeVector[] inLocal;
    long[][] inOffset;
    LocalDateTimeVector[] outLocal;
    ZonedDateTimeVector[] outZoned;
    InstantVector[] outInstant;
    ZoneData data;

    @Setup
    public void setUp() {
      zone = ZoneId.of("America/New_York");
      rules = zone.getRules();
      data = Zones.of(rules);
      var random = new SplittableRandom(679);
      second = switch (inputs) {
        case "week" -> random.longs(VALUES, start(2025), start(2025) + 7 * 86_400).toArray();
        case "year" -> random.longs(VALUES, start(2025), start(2026)).toArray();
        case "fouryears", "oneforever" ->
            random.longs(VALUES, start(2022), start(2026)).toArray();
        case "decade" -> random.longs(VALUES, start(2016), start(2026)).toArray();
        case "twocenturies" -> random.longs(VALUES, start(1850), start(2051)).toArray();
        default -> throw new IllegalArgumentException("no such inputs: " + inputs);
      };
      if (inputs.equals("oneforever")) {
        long forever = LocalDateTime.of(9999, 12, 31, 0, 0).toEpochSecond(ZoneOffset.UTC);
        for (int i = size / 2; i < VALUES; i += size) {
          second[i] = forever;
        }
      }
      nano = random.longs(VALUES, 0, NANOS).toArray();
      toSecond = new long[VALUES];
      toNano = new long[VALUES];
      instants = new Instant[VALUES];
      Arrays.setAll(instants, i -> Instant.ofEpochSecond(second[i], nano[i]));
      locals = new LocalDateTime[VALUES];
      Arrays.setAll(locals, i -> LocalDateTime.ofInstant(instants[i], zone));
      local = Arrays.stream(locals).mapToLong(l -> l.toEpochSecond(ZoneOffset.UTC)).toArray();
      offset = new long[VALUES];
      Arrays.setAll(offset, i -> local[i] - second[i]);
      int calls = VALUES / size;
      inOffset = new long[calls][];
      Arrays.setAll(inOffset, c -> part(offset, c, size));
      in = new InstantVector[calls];
      Arrays.setAll(in, c -> InstantVector.wrap(part(second, c, size), part(nano, c, size)));
      inLocal = new LocalDateTimeVector[calls];
      Arrays.setAll(inLocal,
          c -> LocalDateTimeVector.wrap(part(local, c, size), part(nano, c, size)));
      outLocal = new LocalDateTimeVector[calls];
      Arrays.setAll(outLocal,
          c -> LocalDateTimeVector.wrap(new long[size], new long[size]));
      outZoned = new ZonedDateTimeVector[calls];
      Arrays.setAll(outZoned, c -> new ZonedDateTimeVector(size));
      outInstant = new InstantVector[calls];
      Arrays.setAll(outInstant, c -> InstantVector.wrap(new long[size], new long[size]));
    }

    private static long start(int year) {
      return LocalDateTime.of(year, 1, 1, 5, 0).toEpochSecond(ZoneOffset.UTC);
    }
  }

  /** Instants of 1970 to 2038, each with a delta of up to a day. */
  @State(Scope.Thread)
  public static class Sums {

    @Param({"64", "1024", "4096"})
    public int size;

    long[] second;
    long[] nano;
    long[] delta;
    long[] toSecond;
    long[] toNano;
    Instant[] instants;
    InstantVector[] in;
    long[][] deltas;
    InstantVector[] out;

    @Setup
    public void setUp() {
      var random = new SplittableRandom(679);
      second = random.longs(VALUES, 0, 1L << 31).toArray();
      nano = random.longs(VALUES, 0, NANOS).toArray();
      delta = random.longs(VALUES, -86_400 * NANOS, 86_400 * NANOS).toArray();
      toSecond = new long[VALUES];
      toNano = new long[VALUES];
      instants = new Instant[VALUES];
      Arrays.setAll(instants, i -> Instant.ofEpochSecond(second[i], nano[i]));
      int calls = VALUES / size;
      in = new InstantVector[calls];
      Arrays.setAll(in, c -> InstantVector.wrap(part(second, c, size), part(nano, c, size)));
      deltas = new long[calls][];
      Arrays.setAll(deltas, c -> part(delta, c, size));
      out = new InstantVector[calls];
      Arrays.setAll(out, c -> InstantVector.wrap(new long[size], new long[size]));
    }
  }

  /** Local times of 1970 to 2038, for the clock, the date fields and the sum of months. */
  @State(Scope.Thread)
  public static class Clock {

    @Param({"64", "1024", "4096"})
    public int size;

    long[] local;
    long[] to;
    LocalDateTime[] locals;
    LocalDateTimeVector[] in;
    long[][] out;
    long[] month;
    long[][] months;
    LocalDateTimeVector[] outLocal;
    long[] end;
    LocalDateTime[] ends;
    LocalDateTimeVector[] endIn;

    @Setup
    public void setUp() {
      local = new SplittableRandom(679).longs(VALUES, 0, 1L << 31).toArray();
      to = new long[VALUES];
      locals = new LocalDateTime[VALUES];
      Arrays.setAll(locals, i -> LocalDateTime.ofEpochSecond(local[i], 0, ZoneOffset.UTC));
      int calls = VALUES / size;
      in = new LocalDateTimeVector[calls];
      Arrays.setAll(in,
          c -> LocalDateTimeVector.wrap(part(local, c, size), new long[size]));
      out = new long[calls][size];
      month = new SplittableRandom(680).longs(VALUES, -40, 41).toArray();
      months = new long[calls][];
      Arrays.setAll(months, c -> part(month, c, size));
      outLocal = new LocalDateTimeVector[calls];
      Arrays.setAll(outLocal, c -> new LocalDateTimeVector(size));
      end = new SplittableRandom(681).longs(VALUES, 0, 1L << 31).toArray();
      ends = new LocalDateTime[VALUES];
      Arrays.setAll(ends, i -> LocalDateTime.ofEpochSecond(end[i], 0, ZoneOffset.UTC));
      endIn = new LocalDateTimeVector[calls];
      Arrays.setAll(endIn, c -> LocalDateTimeVector.wrap(part(end, c, size), new long[size]));
    }
  }

  // The calendar by hand, over the longs of one value: the Julian map that the library's vector
  // forms use, with divisions by constants, which C2 makes multiplies.

  /** The days since 0000-03-01 of a count of seconds. */
  private static long marchDay(long second) {
    return Math.floorDiv(second, 86_400L) + 719_468;
  }

  /** The day of a 400-year era as a count in which every fourth year is leap. */
  private static int julian(long marchDay) {
    int quad = 4 * (int) Math.floorMod(marchDay, 146_097L) + 3;
    return quad + 4 * (quad / 146_097);
  }

  private static long year(long second) {
    long march = marchDay(second);
    int julian = julian(march);
    // January and February are from the 306th day of a year that begins with March.
    return Math.floorDiv(march, 146_097L) * 400 + julian / 1461
        + (julian % 1461 / 4 >= 306 ? 1 : 0);
  }

  /** Neri and Schneider's numerator: the month and the day of the month of a March year's day. */
  private static int numerator(long second) {
    return 2141 * (julian(marchDay(second)) % 1461 / 4) + 197_913;
  }

  private static long month(long second) {
    int month = numerator(second) >>> 16;
    return month > 12 ? month - 12 : month;
  }

  private static long dayOfMonth(long second) {
    return (numerator(second) & 0xFFFF) / 2141 + 1;
  }

  private static long dayOfYear(long second) {
    int julian = julian(marchDay(second));
    int day = julian % 1461 / 4;
    return day >= 306 ? day - 305 : day + 60 + (Year.isLeap(julian / 1461) ? 1 : 0);
  }

  /** The day of the week, Monday as 1: 1970-01-01 was a Thursday. */
  private static long dayOfWeek(long second) {
    return Math.floorMod(Math.floorDiv(second, 86_400L) + 3, 7L) + 1;
  }

  /** A second of the Thursday of the same week, which is always in the week-based year. */
  private static long thursday(long second) {
    return second + (4 - dayOfWeek(second)) * 86_400L;
  }

  private static long[] part(long[] all, int call, int size) {
    return Arrays.copyOfRange(all, call * size, (call + 1) * size);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDateTime[] javaTimeOfInstant(Zoned s) {
    var to = new LocalDateTime[VALUES];
    for (int i = 0; i < VALUES; i++) {
      to[i] = LocalDateTime.ofInstant(s.instants[i], s.zone);
    }
    return to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsOfInstant(Zoned s) {
    for (int i = 0; i < VALUES; i++) {
      long second = s.second[i];
      s.toSecond[i] = second + s.rules.getOffset(Instant.ofEpochSecond(second)).getTotalSeconds();
      s.toNano[i] = s.nano[i];
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarSearchOfInstant(Zoned s) {
    for (int i = 0; i < VALUES; i++) {
      long second = s.second[i];
      s.toSecond[i] = second + s.data.offsetSecondsAt(second);
      s.toNano[i] = s.nano[i];
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDateTimeVector[] vechronoOfInstant(Zoned s) {
    for (int c = 0; c < s.in.length; c++) {
      LocalDateTimeVector.ofInstant(s.in[c], s.zone, s.outLocal[c]);
    }
    return s.outLocal;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public Instant[] javaTimeAtZone(Zoned s) {
    var to = new Instant[VALUES];
    for (int i = 0; i < VALUES; i++) {
      to[i] = s.locals[i].atZone(s.zone).toInstant();
    }
    return to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsAtZone(Zoned s) {
    for (int i = 0; i < VALUES; i++) {
      long local = s.local[i];
      s.toSecond[i] = local - s.rules.getOffset(
          LocalDateTime.ofEpochSecond(local, 0, ZoneOffset.UTC)).getTotalSeconds();
      s.toNano[i] = s.nano[i];
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarSearchAtZone(Zoned s) {
    for (int i = 0; i < VALUES; i++) {
      s.toSecond[i] = s.data.instantOf(Resolve.EARLIER, s.local[i], 0);
      s.toNano[i] = s.nano[i];
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public InstantVector[] vechronoAtZone(Zoned s) {
    for (int c = 0; c < s.inLocal.length; c++) {
      s.inLocal[c].atZone(s.zone, s.outZoned[c]).toInstant(s.outInstant[c]);
    }
    return s.outInstant;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public Instant[] javaTimeOfLocal(Zoned s) {
    var to = new Instant[VALUES];
    for (int i = 0; i < VALUES; i++) {
      to[i] = ZonedDateTime.ofLocal(
          s.locals[i], s.zone, ZoneOffset.ofTotalSeconds((int) s.offset[i])).toInstant();
    }
    return to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsOfLocal(Zoned s) {
    for (int i = 0; i < VALUES; i++) {
      LocalDateTime local = LocalDateTime.ofEpochSecond(s.local[i], 0, ZoneOffset.UTC);
      ZoneOffset kept = ZoneOffset.ofTotalSeconds((int) s.offset[i]);
      ZoneOffset offset = s.rules.isValidOffset(local, kept) ? kept : s.rules.getOffset(local);
      s.toSecond[i] = s.local[i] - offset.getTotalSeconds();
      s.toNano[i] = s.nano[i];
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarSearchOfLocal(Zoned s) {
    for (int i = 0; i < VALUES; i++) {
      s.toSecond[i] = s.data.instantOf(Resolve.KEPT, s.local[i], s.offset[i]);
      s.toNano[i] = s.nano[i];
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public ZonedDateTimeVector[] vechronoOfLocal(Zoned s) {
    for (int c = 0; c < s.inLocal.length; c++) {
      ZonedDateTimeVector.ofLocal(s.inLocal[c], s.zone, s.inOffset[c], s.outZoned[c]);
    }
    return s.outZoned;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public Instant[] javaTimePlusNanos(Sums s) {
    var to = new Instant[VALUES];
    for (int i = 0; i < VALUES; i++) {
      to[i] = s.instants[i].plusNanos(s.delta[i]);
    }
    return to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsPlusNanos(Sums s) {
    for (int i = 0; i < VALUES; i++) {
      long delta = s.delta[i];
      long seconds = delta / NANOS;
      long nano = s.nano[i] + (delta - seconds * NANOS);
      // The rest has the sign of the delta, so the sum may be a second too low or too high.
      long borrow = nano >> 63;
      nano += NANOS & borrow;
      long none = (nano - NANOS) >> 63;
      s.toNano[i] = nano - (NANOS & ~none);
      s.toSecond[i] = s.second[i] + seconds + borrow + 1 + none;
    }
    return s.toSecond;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public InstantVector[] vechronoPlusNanos(Sums s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].plusNanos(s.deltas[c], s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDateTime[] javaTimePlusMonths(Clock s) {
    var to = new LocalDateTime[VALUES];
    for (int i = 0; i < VALUES; i++) {
      to[i] = s.locals[i].plusMonths(s.month[i]);
    }
    return to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsPlusMonths(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      long day = Math.floorDiv(s.local[i], 86_400L);
      s.to[i] = s.local[i]
          + (CalendarSumsBenchmark.monthsLater(day, s.month[i]) - day) * 86_400;
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public LocalDateTimeVector[] vechronoPlusMonths(Clock s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].plusMonths(s.months[c], s.outLocal[c]);
    }
    return s.outLocal;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeUntilMonths(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.locals[i].until(s.ends[i], ChronoUnit.MONTHS);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsUntilMonths(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = CalendarUntilBenchmark.wholeMonths(s.local[i], s.end[i]);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoUntilMonths(Clock s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].until(s.endIn[c], ChronoUnit.MONTHS, s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetHour(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.locals[i].getHour();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetHourOfSeconds(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = LocalDateTime.ofEpochSecond(s.local[i], 0, ZoneOffset.UTC).getHour();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsGetHour(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      long second = Math.floorMod(s.local[i], 86_400L);
      s.to[i] = second / 3600;
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoGetHour(Clock s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].getHour(s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetMinute(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.locals[i].getMinute();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetMinuteOfSeconds(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = LocalDateTime.ofEpochSecond(s.local[i], 0, ZoneOffset.UTC).getMinute();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsGetMinute(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      long second = Math.floorMod(s.local[i], 86_400L);
      s.to[i] = second / 60 % 60;
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoGetMinute(Clock s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].getMinute(s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetSecond(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.locals[i].getSecond();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetSecondOfSeconds(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = LocalDateTime.ofEpochSecond(s.local[i], 0, ZoneOffset.UTC).getSecond();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsGetSecond(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      long second = Math.floorMod(s.local[i], 86_400L);
      s.to[i] = second % 60;
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoGetSecond(Clock s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].getSecond(s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetYear(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.locals[i].getYear();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetYearOfSeconds(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = LocalDateTime.ofEpochSecond(s.local[i], 0, ZoneOffset.UTC).getYear();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsGetYear(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = year(s.local[i]);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoGetYear(Clock s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].getYear(s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetMonthValue(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.locals[i].getMonthValue();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetMonthValueOfSeconds(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = LocalDateTime.ofEpochSecond(s.local[i], 0, ZoneOffset.UTC).getMonthValue();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsGetMonthValue(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = month(s.local[i]);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoGetMonthValue(Clock s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].getMonthValue(s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetDayOfMonth(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.locals[i].getDayOfMonth();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetDayOfMonthOfSeconds(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = LocalDateTime.ofEpochSecond(s.local[i], 0, ZoneOffset.UTC).getDayOfMonth();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsGetDayOfMonth(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = dayOfMonth(s.local[i]);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoGetDayOfMonth(Clock s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].getDayOfMonth(s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetDayOfYear(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.locals[i].getDayOfYear();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetDayOfYearOfSeconds(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = LocalDateTime.ofEpochSecond(s.local[i], 0, ZoneOffset.UTC).getDayOfYear();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsGetDayOfYear(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = dayOfYear(s.local[i]);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoGetDayOfYear(Clock s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].getDayOfYear(s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetDayOfWeek(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.locals[i].getDayOfWeek().getValue();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetDayOfWeekOfSeconds(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = LocalDateTime.ofEpochSecond(s.local[i], 0, ZoneOffset.UTC)
          .getDayOfWeek().getValue();
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsGetDayOfWeek(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = dayOfWeek(s.local[i]);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoGetDayOfWeek(Clock s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].get(ChronoField.DAY_OF_WEEK, s.out[c]);
    }
    return s.out;
  }

  /** The quarter as a user would write it for speed, from the month. */
  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetQuarterOfYear(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = (s.locals[i].getMonthValue() + 2) / 3;
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetQuarterOfYearOfSeconds(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = (LocalDateTime.ofEpochSecond(s.local[i], 0, ZoneOffset.UTC).getMonthValue()
          + 2) / 3;
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsGetQuarterOfYear(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = (month(s.local[i]) + 2) / 3;
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoGetQuarterOfYear(Clock s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].get(IsoFields.QUARTER_OF_YEAR, s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetWeekOfWeekBasedYear(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.locals[i].get(IsoFields.WEEK_OF_WEEK_BASED_YEAR);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetWeekOfWeekBasedYearOfSeconds(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = LocalDateTime.ofEpochSecond(s.local[i], 0, ZoneOffset.UTC)
          .get(IsoFields.WEEK_OF_WEEK_BASED_YEAR);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsGetWeekOfWeekBasedYear(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = (dayOfYear(thursday(s.local[i])) - 1) / 7 + 1;
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoGetWeekOfWeekBasedYear(Clock s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].get(IsoFields.WEEK_OF_WEEK_BASED_YEAR, s.out[c]);
    }
    return s.out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetWeekBasedYear(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = s.locals[i].get(IsoFields.WEEK_BASED_YEAR);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] javaTimeGetWeekBasedYearOfSeconds(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = LocalDateTime.ofEpochSecond(s.local[i], 0, ZoneOffset.UTC)
          .get(IsoFields.WEEK_BASED_YEAR);
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[] scalarLongsGetWeekBasedYear(Clock s) {
    for (int i = 0; i < VALUES; i++) {
      s.to[i] = year(thursday(s.local[i]));
    }
    return s.to;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoGetWeekBasedYear(Clock s) {
    for (int c = 0; c < s.in.length; c++) {
      s.in[c].get(IsoFields.WEEK_BASED_YEAR, s.out[c]);
    }
    return s.out;
  }
}

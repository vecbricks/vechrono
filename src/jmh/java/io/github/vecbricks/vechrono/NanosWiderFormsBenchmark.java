/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.temporal.ChronoUnit;
import java.util.concurrent.TimeUnit;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.CompilerControl;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;

/**
 * The operations of {@link NanosFormsBenchmark} in two forms that hold every timestamp of Apache
 * Spark: {@code Seconds}, the seconds since the epoch and the nanosecond of the second, as {@code
 * java.time} counts, and {@code Days}, the days since the epoch and the nanosecond of the day. The
 * rows are named as there, and none ends in a name that {@code bench/alloc-check.py} runs. Values
 * that arrive in one of these forms are two longs, and a timestamp that is computed of them is
 * stored as two.
 *
 * <p>A row that turns seconds or days into microseconds declines a value outside the range in which
 * the product and the sum are a long.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class NanosWiderFormsBenchmark extends NanosFormsState {

  private static final long MICROS_PER_SECOND = 1_000_000;
  private static final long NANOS_PER_SECOND = 1_000_000_000;
  private static final long NANOS_PER_MINUTE = 60 * NANOS_PER_SECOND;
  private static final long NANOS_PER_HOUR = 60 * NANOS_PER_MINUTE;

  /** The two words of {@code LITERAL}. */
  private static final long LITERAL_SECOND = LITERAL / MICROS_PER_SECOND;
  private static final long LITERAL_NANO = LITERAL % MICROS_PER_SECOND * 1000;

  /** The seconds whose microseconds are a long, whatever the nanosecond. */
  private static final long LEAST_SECOND = -9_223_372_036_854L;
  private static final long GREATEST_SECOND = 9_223_372_036_853L;

  /** The days whose microseconds are a long, whatever the time of day. */
  private static final long LEAST_DAY = -106_751_991;
  private static final long GREATEST_DAY = 106_751_990;

  /** The nanosecond of the second of Spark's two words, given the second. */
  private static LongVector nanoOfSecond(LongVector micro, LongVector second, short[] nanos,
      int i) {
    return VChrono.splitMicrosNano(micro, second).add(loadNano(nanos, i));
  }

  /** The nanoseconds within {@code micro}, the microsecond of a second and its nanosecond. */
  private static LongVector nanoOfMicro(LongVector second, LongVector nano, LongVector micro) {
    return nanoOf(nano, micro.sub(second.mul(MICROS_PER_SECOND)));
  }

  /** Stores a second and its nanosecond as Spark's two words. */
  private void storeSeconds(LongVector second, LongVector nano, int i) {
    LongVector micro = VChrono.joinMicros(second, nano);
    micro.intoArray(out, i);
    storeNano(nanoOfMicro(second, nano, micro), outNano, i);
  }

  /**
   * {@code nano / unit}, rounded down, for a nanosecond of a day. It is under 2^47, so the error of
   * {@link ClockFields#quotient}, under {@code nano / unit * 2^-52}, is under {@code 1 / (2 unit)}.
   */
  private static LongVector over(LongVector nano, long unit) {
    return ClockFields.quotient(nano, (unit - 1) / 2.0, 1.0 / unit);
  }

  /** The nanosecond of the day of Spark's two words, given the day. */
  private static LongVector nanoOfDay(LongVector micro, LongVector day, short[] nanos, int i) {
    return micro.sub(day.mul(MICROS_PER_DAY)).mul(1000).add(loadNano(nanos, i));
  }

  /** The microsecond that the hour of a day and its nanosecond starts at. */
  private static LongVector microOfHour(LongVector day, LongVector nano) {
    return day.mul(MICROS_PER_DAY).add(over(nano, NANOS_PER_HOUR).mul(MICROS_PER_HOUR));
  }

  /** Stores a day and its nanosecond as Spark's two words. */
  private void storeDays(LongVector day, LongVector nano, int i) {
    LongVector micro = over(nano, 1000);
    day.mul(MICROS_PER_DAY).add(micro).intoArray(out, i);
    storeNano(nanoOf(nano, micro), outNano, i);
  }

  // ---------------------------------------------------------------------------------------------
  // Seconds and the nanosecond of the second, from Spark's parts and back to them

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long lessSeconds() {
    long word = 0;
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector bm = load(m2, i);
      LongVector a = VChrono.splitMicros(am);
      LongVector b = VChrono.splitMicros(bm);
      LongVector aNano = nanoOfSecond(am, a, n, i);
      LongVector bNano = nanoOfSecond(bm, b, n2, i);
      long less = NO_MASK ? bitsOf(lessSign(a, aNano, b, bNano))
          : less(a, aNano, b, bNano).toLong();
      word |= less << (i & 63);
      if ((i + LANES & 63) == 0) {
        bits[i >>> 6] = word;
        word = 0;
      }
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long chooseSeconds() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector bm = load(m2, i);
      LongVector a = VChrono.splitMicros(am);
      LongVector b = VChrono.splitMicros(bm);
      LongVector aNano = nanoOfSecond(am, a, n, i);
      LongVector bNano = nanoOfSecond(bm, b, n2, i);
      LongVector first;
      LongVector second;
      if (NO_MASK) {
        LongVector less = lessSign(a, aNano, b, bNano);
        first = choose(b, a, less);
        second = choose(bNano, aNano, less);
      } else {
        VectorMask<Long> less = less(a, aNano, b, bNano);
        first = b.blend(a, less);
        second = bNano.blend(aNano, less);
      }
      bad = bad.or(outside(first, LEAST_SECOND, GREATEST_SECOND));
      storeSeconds(first, second, i);
    }
    return declined(bad);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long addSeconds() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector a = VChrono.splitMicros(am);
      LongVector aNano = nanoOfSecond(am, a, n, i);
      LongVector by = load(q, i);
      LongVector delta = VChrono.splitMicros(by);
      LongVector deltaNano = VChrono.splitMicrosNano(by, delta);
      // One carry for both words: made twice, it could take the loop past C2's limit on a graph.
      LongVector over = PlusNanos.overUnit(aNano, deltaNano, NANOS_PER_SECOND);
      LongVector borrow = PlusNanos.borrow(over);
      LongVector first = PlusNanos.first(a, delta, borrow);
      LongVector second = over.add(borrow.and(NANOS_PER_SECOND));
      bad = bad.or(outside(first, LEAST_SECOND, GREATEST_SECOND));
      storeSeconds(first, second, i);
    }
    return declined(bad);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long hourSeconds() {
    for (int i = 0; i < SIZE; i += LANES) {
      VChrono.getHour(VChrono.splitMicros(load(m, i))).intoArray(out, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long secondSeconds() {
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector a = VChrono.splitMicros(am);
      LongVector aNano = nanoOfSecond(am, a, n, i);
      EpochUnits.mulHalves(VChrono.getSecond(a).and(LOW32), 1_000_000_000).add(aNano)
          .intoArray(out, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long yearSeconds() {
    for (int i = 0; i < SIZE; i += LANES) {
      VChrono.getYear(VChrono.splitMicros(load(m, i))).intoArray(out, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long truncateSeconds() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector first = TruncatedTo.second(VChrono.splitMicros(load(m, i)), ChronoUnit.HOURS);
      bad = bad.or(outside(first, LEAST_SECOND, GREATEST_SECOND));
      first.mul(MICROS_PER_SECOND).intoArray(out, i);
      zeroNano(outNano, i);
    }
    return declined(bad);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long zoneSeconds() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector a = VChrono.splitMicros(am);
      LongVector aNano = nanoOfSecond(am, a, n, i);
      LongVector first = VChrono.toLocal(a, secondSteps);
      bad = bad.or(outside(first, LEAST_SECOND, GREATEST_SECOND));
      storeSeconds(first, aNano, i);
    }
    return declined(bad);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long microsSeconds() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector a = VChrono.splitMicros(am);
      LongVector aNano = nanoOfSecond(am, a, n, i);
      bad = bad.or(outside(a, LEAST_SECOND, GREATEST_SECOND));
      VChrono.joinMicros(a, aNano).intoArray(out, i);
    }
    return declined(bad);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long chainSeconds() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector bm = load(m2, i);
      LongVector a = VChrono.splitMicros(am);
      LongVector b = VChrono.splitMicros(bm);
      LongVector aNano = nanoOfSecond(am, a, n, i);
      LongVector bNano = nanoOfSecond(bm, b, n2, i);
      LongVector first;
      LongVector second;
      if (NO_MASK) {
        LongVector less = lessSign(a, aNano, b, bNano);
        first = choose(b, a, less);
        second = choose(bNano, aNano, less);
      } else {
        VectorMask<Long> less = less(a, aNano, b, bNano);
        first = b.blend(a, less);
        second = bNano.blend(aNano, less);
      }
      LongVector sum = VChrono.plusNanos(first, second, first.broadcast(LITERAL_SECOND),
          second.broadcast(LITERAL_NANO));
      LongVector floor = TruncatedTo.second(sum, ChronoUnit.HOURS);
      bad = bad.or(outside(floor, LEAST_SECOND, GREATEST_SECOND));
      floor.mul(MICROS_PER_SECOND).intoArray(out, i);
      zeroNano(outNano, i);
    }
    return declined(bad);
  }

  // ---------------------------------------------------------------------------------------------
  // Values that arrive as seconds and the nanosecond of the second

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long lessSecondsFromSeconds() {
    long word = 0;
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(s, i);
      LongVector b = load(s2, i);
      LongVector aNano = load(f, i);
      LongVector bNano = load(f2, i);
      long less = NO_MASK ? bitsOf(lessSign(a, aNano, b, bNano))
          : less(a, aNano, b, bNano).toLong();
      word |= less << (i & 63);
      if ((i + LANES & 63) == 0) {
        bits[i >>> 6] = word;
        word = 0;
      }
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long lessPartsFromSeconds() {
    long word = 0;
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector ax = load(s, i);
      LongVector bx = load(s2, i);
      bad = bad.or(outside(ax, LEAST_SECOND, GREATEST_SECOND))
          .or(outside(bx, LEAST_SECOND, GREATEST_SECOND));
      LongVector ay = load(f, i);
      LongVector by = load(f2, i);
      LongVector a = VChrono.joinMicros(ax, ay);
      LongVector b = VChrono.joinMicros(bx, by);
      LongVector aNano = nanoOfMicro(ax, ay, a);
      LongVector bNano = nanoOfMicro(bx, by, b);
      long less = NO_MASK ? bitsOf(lessSign(a, aNano, b, bNano))
          : less(a, aNano, b, bNano).toLong();
      word |= less << (i & 63);
      if ((i + LANES & 63) == 0) {
        bits[i >>> 6] = word;
        word = 0;
      }
    }
    return declined(bad);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long chainSecondsFromSeconds() {
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(s, i);
      LongVector b = load(s2, i);
      LongVector aNano = load(f, i);
      LongVector bNano = load(f2, i);
      LongVector first;
      LongVector second;
      if (NO_MASK) {
        LongVector less = lessSign(a, aNano, b, bNano);
        first = choose(b, a, less);
        second = choose(bNano, aNano, less);
      } else {
        VectorMask<Long> less = less(a, aNano, b, bNano);
        first = b.blend(a, less);
        second = bNano.blend(aNano, less);
      }
      LongVector sum = VChrono.plusNanos(first, second, first.broadcast(LITERAL_SECOND),
          second.broadcast(LITERAL_NANO));
      TruncatedTo.second(sum, ChronoUnit.HOURS).intoArray(out, i);
      LongVector.zero(LONGS).intoArray(outSecond, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long chainPartsFromSeconds() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector ax = load(s, i);
      LongVector bx = load(s2, i);
      bad = bad.or(outside(ax, LEAST_SECOND, GREATEST_SECOND))
          .or(outside(bx, LEAST_SECOND, GREATEST_SECOND));
      LongVector ay = load(f, i);
      LongVector by = load(f2, i);
      LongVector a = VChrono.joinMicros(ax, ay);
      LongVector b = VChrono.joinMicros(bx, by);
      LongVector aNano = nanoOfMicro(ax, ay, a);
      LongVector bNano = nanoOfMicro(bx, by, b);
      LongVector first = NO_MASK ? choose(b, a, lessSign(a, aNano, b, bNano))
          : b.blend(a, less(a, aNano, b, bNano));
      LongVector sum = first.add(LITERAL);
      bad = bad.or(wrapped(first, first.broadcast(LITERAL), sum));
      VChrono.splitMicros(TruncatedTo.micro(sum, ChronoUnit.HOURS)).intoArray(out, i);
      LongVector.zero(LONGS).intoArray(outSecond, i);
    }
    return declined(bad);
  }

  // ---------------------------------------------------------------------------------------------
  // From seconds and the nanosecond of the second to another form and back

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long convertPartsToSeconds() {
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector a = VChrono.splitMicros(am);
      a.intoArray(out, i);
      nanoOfSecond(am, a, n, i).intoArray(outSecond, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long convertSecondsToParts() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(s, i);
      bad = bad.or(outside(a, LEAST_SECOND, GREATEST_SECOND));
      storeSeconds(a, load(f, i), i);
    }
    return declined(bad);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long convertOneLongToSeconds() {
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector nanos = load(x, i);
      LongVector a = VChrono.splitNanos(nanos);
      a.intoArray(out, i);
      VChrono.splitNanosNano(nanos, a).intoArray(outSecond, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long convertSecondsToOneLong() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(s, i);
      bad = bad.or(outside(a, -9_223_372_036L, 9_223_372_035L));
      a.mul(NANOS_PER_SECOND).add(load(f, i)).intoArray(out, i);
    }
    return declined(bad);
  }

  // ---------------------------------------------------------------------------------------------
  // Days and the nanosecond of the day, from Spark's parts and back to them

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long lessDays() {
    long word = 0;
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector bm = load(m2, i);
      LongVector a = ClockFields.dayMicros(am);
      LongVector b = ClockFields.dayMicros(bm);
      LongVector aNano = nanoOfDay(am, a, n, i);
      LongVector bNano = nanoOfDay(bm, b, n2, i);
      long less = NO_MASK ? bitsOf(lessSign(a, aNano, b, bNano))
          : less(a, aNano, b, bNano).toLong();
      word |= less << (i & 63);
      if ((i + LANES & 63) == 0) {
        bits[i >>> 6] = word;
        word = 0;
      }
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long chooseDays() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector bm = load(m2, i);
      LongVector a = ClockFields.dayMicros(am);
      LongVector b = ClockFields.dayMicros(bm);
      LongVector aNano = nanoOfDay(am, a, n, i);
      LongVector bNano = nanoOfDay(bm, b, n2, i);
      LongVector first;
      LongVector second;
      if (NO_MASK) {
        LongVector less = lessSign(a, aNano, b, bNano);
        first = choose(b, a, less);
        second = choose(bNano, aNano, less);
      } else {
        VectorMask<Long> less = less(a, aNano, b, bNano);
        first = b.blend(a, less);
        second = bNano.blend(aNano, less);
      }
      bad = bad.or(outside(first, LEAST_DAY, GREATEST_DAY));
      storeDays(first, second, i);
    }
    return declined(bad);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long addDays() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector a = ClockFields.dayMicros(am);
      LongVector aNano = nanoOfDay(am, a, n, i);
      LongVector by = load(q, i);
      LongVector delta = ClockFields.dayMicros(by);
      LongVector deltaNano = by.sub(delta.mul(MICROS_PER_DAY)).mul(1000);
      LongVector over = PlusNanos.overUnit(aNano, deltaNano, NANOS_PER_DAY);
      LongVector borrow = PlusNanos.borrow(over);
      LongVector first = PlusNanos.first(a, delta, borrow);
      LongVector second = over.add(borrow.and(NANOS_PER_DAY));
      bad = bad.or(outside(first, LEAST_DAY, GREATEST_DAY));
      storeDays(first, second, i);
    }
    return declined(bad);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long hourDays() {
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      over(nanoOfDay(am, ClockFields.dayMicros(am), n, i), NANOS_PER_HOUR).intoArray(out, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long secondDays() {
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector a = ClockFields.dayMicros(am);
      LongVector aNano = nanoOfDay(am, a, n, i);
      aNano.sub(over(aNano, NANOS_PER_MINUTE).mul(NANOS_PER_MINUTE)).intoArray(out, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long yearDays() {
    for (int i = 0; i < SIZE; i += LANES) {
      CalendarFields.year(ClockFields.dayMicros(load(m, i))).intoArray(out, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long truncateDays() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector a = ClockFields.dayMicros(am);
      bad = bad.or(outside(a, LEAST_DAY, GREATEST_DAY));
      microOfHour(a, nanoOfDay(am, a, n, i)).intoArray(out, i);
      zeroNano(outNano, i);
    }
    return declined(bad);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long zoneDays() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector a = ClockFields.dayMicros(am);
      LongVector aNano = nanoOfDay(am, a, n, i);
      // The offset after the last change that the value has reached, from the last to the first.
      LongVector day = a.broadcast(after1Day);
      LongVector nano = a.broadcast(after1Nano);
      LongVector day1 = a.broadcast(at1Day);
      LongVector nano1 = a.broadcast(at1Nano);
      LongVector day0 = a.broadcast(at0Day);
      LongVector nano0 = a.broadcast(at0Nano);
      if (NO_MASK) {
        LongVector before1 = lessSign(a, aNano, day1, nano1);
        LongVector before0 = lessSign(a, aNano, day0, nano0);
        day = choose(day, a.broadcast(after0Day), before1);
        day = choose(day, a.broadcast(baseDay), before0);
        nano = choose(nano, a.broadcast(after0Nano), before1);
        nano = choose(nano, a.broadcast(baseNano), before0);
      } else {
        VectorMask<Long> before1 = less(a, aNano, day1, nano1);
        VectorMask<Long> before0 = less(a, aNano, day0, nano0);
        day = day.blend(after0Day, before1).blend(baseDay, before0);
        nano = nano.blend(after0Nano, before1).blend(baseNano, before0);
      }
      LongVector over = PlusNanos.overUnit(aNano, nano, NANOS_PER_DAY);
      LongVector borrow = PlusNanos.borrow(over);
      LongVector first = PlusNanos.first(a, day, borrow);
      LongVector second = over.add(borrow.and(NANOS_PER_DAY));
      bad = bad.or(outside(first, LEAST_DAY, GREATEST_DAY));
      storeDays(first, second, i);
    }
    return declined(bad);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long microsDays() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector a = ClockFields.dayMicros(am);
      LongVector aNano = nanoOfDay(am, a, n, i);
      bad = bad.or(outside(a, LEAST_DAY, GREATEST_DAY));
      a.mul(MICROS_PER_DAY).add(over(aNano, 1000)).intoArray(out, i);
    }
    return declined(bad);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long chainDays() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector bm = load(m2, i);
      LongVector a = ClockFields.dayMicros(am);
      LongVector b = ClockFields.dayMicros(bm);
      LongVector aNano = nanoOfDay(am, a, n, i);
      LongVector bNano = nanoOfDay(bm, b, n2, i);
      LongVector first;
      LongVector second;
      if (NO_MASK) {
        LongVector less = lessSign(a, aNano, b, bNano);
        first = choose(b, a, less);
        second = choose(bNano, aNano, less);
      } else {
        VectorMask<Long> less = less(a, aNano, b, bNano);
        first = b.blend(a, less);
        second = bNano.blend(aNano, less);
      }
      LongVector literal = first.broadcast(1000 * LITERAL);
      LongVector over = PlusNanos.overUnit(second, literal, NANOS_PER_DAY);
      LongVector borrow = PlusNanos.borrow(over);
      LongVector day = PlusNanos.first(first, LongVector.zero(LONGS), borrow);
      bad = bad.or(outside(day, LEAST_DAY, GREATEST_DAY));
      microOfHour(day, over.add(borrow.and(NANOS_PER_DAY))).intoArray(out, i);
      zeroNano(outNano, i);
    }
    return declined(bad);
  }

  // ---------------------------------------------------------------------------------------------
  // Values that arrive as days and the nanosecond of the day

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long lessDaysFromDays() {
    long word = 0;
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(d, i);
      LongVector b = load(d2, i);
      LongVector aNano = load(t, i);
      LongVector bNano = load(t2, i);
      long less = NO_MASK ? bitsOf(lessSign(a, aNano, b, bNano))
          : less(a, aNano, b, bNano).toLong();
      word |= less << (i & 63);
      if ((i + LANES & 63) == 0) {
        bits[i >>> 6] = word;
        word = 0;
      }
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long lessPartsFromDays() {
    long word = 0;
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector ax = load(d, i);
      LongVector bx = load(d2, i);
      bad = bad.or(outside(ax, LEAST_DAY, GREATEST_DAY))
          .or(outside(bx, LEAST_DAY, GREATEST_DAY));
      LongVector ay = load(t, i);
      LongVector by = load(t2, i);
      LongVector aMicro = over(ay, 1000);
      LongVector bMicro = over(by, 1000);
      LongVector a = ax.mul(MICROS_PER_DAY).add(aMicro);
      LongVector b = bx.mul(MICROS_PER_DAY).add(bMicro);
      LongVector aNano = nanoOf(ay, aMicro);
      LongVector bNano = nanoOf(by, bMicro);
      long less = NO_MASK ? bitsOf(lessSign(a, aNano, b, bNano))
          : less(a, aNano, b, bNano).toLong();
      word |= less << (i & 63);
      if ((i + LANES & 63) == 0) {
        bits[i >>> 6] = word;
        word = 0;
      }
    }
    return declined(bad);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long chainDaysFromDays() {
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(d, i);
      LongVector b = load(d2, i);
      LongVector aNano = load(t, i);
      LongVector bNano = load(t2, i);
      LongVector first;
      LongVector second;
      if (NO_MASK) {
        LongVector less = lessSign(a, aNano, b, bNano);
        first = choose(b, a, less);
        second = choose(bNano, aNano, less);
      } else {
        VectorMask<Long> less = less(a, aNano, b, bNano);
        first = b.blend(a, less);
        second = bNano.blend(aNano, less);
      }
      LongVector literal = first.broadcast(1000 * LITERAL);
      LongVector over = PlusNanos.overUnit(second, literal, NANOS_PER_DAY);
      LongVector borrow = PlusNanos.borrow(over);
      PlusNanos.first(first, LongVector.zero(LONGS), borrow).intoArray(out, i);
      over(over.add(borrow.and(NANOS_PER_DAY)), NANOS_PER_HOUR).mul(NANOS_PER_HOUR)
          .intoArray(outSecond, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long chainPartsFromDays() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector ax = load(d, i);
      LongVector bx = load(d2, i);
      bad = bad.or(outside(ax, LEAST_DAY, GREATEST_DAY))
          .or(outside(bx, LEAST_DAY, GREATEST_DAY));
      LongVector ay = load(t, i);
      LongVector by = load(t2, i);
      LongVector aMicro = over(ay, 1000);
      LongVector bMicro = over(by, 1000);
      LongVector a = ax.mul(MICROS_PER_DAY).add(aMicro);
      LongVector b = bx.mul(MICROS_PER_DAY).add(bMicro);
      LongVector aNano = nanoOf(ay, aMicro);
      LongVector bNano = nanoOf(by, bMicro);
      LongVector first = NO_MASK ? choose(b, a, lessSign(a, aNano, b, bNano))
          : b.blend(a, less(a, aNano, b, bNano));
      // No sum wraps: the last day that the guards leave ends 14,000 seconds before a long does.
      LongVector result = TruncatedTo.micro(first.add(LITERAL), ChronoUnit.HOURS);
      LongVector day = ClockFields.dayMicros(result);
      day.intoArray(out, i);
      result.sub(day.mul(MICROS_PER_DAY)).mul(1000).intoArray(outSecond, i);
    }
    return declined(bad);
  }

  // ---------------------------------------------------------------------------------------------
  // From days and the nanosecond of the day to another form and back

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long convertPartsToDays() {
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector a = ClockFields.dayMicros(am);
      a.intoArray(out, i);
      nanoOfDay(am, a, n, i).intoArray(outSecond, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long convertDaysToParts() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(d, i);
      bad = bad.or(outside(a, LEAST_DAY, GREATEST_DAY));
      storeDays(a, load(t, i), i);
    }
    return declined(bad);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long convertOneLongToDays() {
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector nanos = load(x, i);
      LongVector a = ClockFields.dayNanos(nanos);
      a.intoArray(out, i);
      nanos.sub(a.mul(NANOS_PER_DAY)).intoArray(outSecond, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long convertDaysToOneLong() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(d, i);
      bad = bad.or(outside(a, -106_751, 106_750));
      a.mul(NANOS_PER_DAY).add(load(t, i)).intoArray(out, i);
    }
    return declined(bad);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long convertSecondsToDays() {
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(s, i);
      LongVector day = ClockFields.day(a);
      day.intoArray(out, i);
      LongVector secondOfDay = a.sub(day.mul(SECONDS_PER_DAY));
      EpochUnits.mulHalves(secondOfDay.and(LOW32), NANOS_PER_SECOND).add(load(f, i))
          .intoArray(outSecond, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long convertDaysToSeconds() {
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector nano = load(t, i);
      LongVector secondOfDay = over(nano, NANOS_PER_SECOND);
      load(d, i).mul(SECONDS_PER_DAY).add(secondOfDay).intoArray(out, i);
      nano.sub(EpochUnits.mulHalves(secondOfDay.and(LOW32), NANOS_PER_SECOND))
          .intoArray(outSecond, i);
    }
    return 0;
  }
}

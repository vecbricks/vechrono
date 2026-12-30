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
 * The operations of {@link NanosFormsBenchmark} in a form that holds every timestamp of Apache
 * Spark: {@code Seconds}, the seconds since the epoch and the nanosecond of the second, as {@code
 * java.time} counts. The rows are named as there, and none ends in a name that {@code
 * bench/alloc-check.py} runs. Values that arrive in this form are two longs, and a timestamp that
 * is computed of them is stored as two.
 *
 * <p>A row that turns seconds into microseconds declines a value outside the range in which the
 * product and the sum are a long.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class NanosWiderFormsBenchmark extends NanosFormsState {

  private static final long MICROS_PER_SECOND = 1_000_000;
  private static final long NANOS_PER_SECOND = 1_000_000_000;

  /** The two words of {@code LITERAL}. */
  private static final long LITERAL_SECOND = LITERAL / MICROS_PER_SECOND;
  private static final long LITERAL_NANO = LITERAL % MICROS_PER_SECOND * 1000;

  /** The seconds whose microseconds are a long, whatever the nanosecond. */
  private static final long LEAST_SECOND = -9_223_372_036_854L;
  private static final long GREATEST_SECOND = 9_223_372_036_853L;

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
}

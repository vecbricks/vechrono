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
import static jdk.incubator.vector.VectorOperators.L2S;
import static jdk.incubator.vector.VectorOperators.LSHR;
import static jdk.incubator.vector.VectorOperators.LT;
import static jdk.incubator.vector.VectorOperators.OR;
import static jdk.incubator.vector.VectorOperators.XOR;

import java.time.temporal.ChronoUnit;
import java.util.concurrent.TimeUnit;
import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.ShortVector;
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
 * One operation on timestamps of nanoseconds in two forms: {@code Parts}, epoch microseconds and
 * the nanoseconds within one, and {@code OneLong}, epoch nanoseconds in a long. A row is named
 * {@code <operation><form>[Narrow|Scalar][From<arrival>]}, where the form is the one it computes
 * in. The values of a row with no {@code From} arrive as Apache Spark keeps them, a long and a
 * short, and a timestamp is stored in the form its operands arrived in. {@code Narrow} chooses
 * between the shorts as shorts, where the other rows widen them, and {@code Scalar} is a plain
 * loop. The {@code convert} rows name both forms.
 *
 * <p>No name ends in {@code Preferred}, {@code 256} or {@code Max}: {@code bench/alloc-check.py}
 * would run such a row with C2's own choice of what to inline. CI runs the rows that are not
 * {@code Scalar} by that script with the library inlined, and fails on one that allocates a byte a
 * value or more: it has a call that C2 did not inline, and its time is not its form's.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class NanosFormsBenchmark extends NanosFormsState {

  private static final long NANOS_PER_HOUR = 1000 * MICROS_PER_HOUR;

  // ---------------------------------------------------------------------------------------------
  // Microseconds and the nanoseconds within one, from Spark's parts

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long copyParts() {
    for (int i = 0; i < SIZE; i += LANES) {
      load(m, i).intoArray(out, i);
      copyNano(n, outNano, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long lessParts() {
    long word = 0;
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(m, i);
      LongVector b = load(m2, i);
      LongVector aNano = loadNano(n, i);
      LongVector bNano = loadNano(n2, i);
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
  public long chooseParts() {
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(m, i);
      LongVector b = load(m2, i);
      LongVector aNano = loadNano(n, i);
      LongVector bNano = loadNano(n2, i);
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
      first.intoArray(out, i);
      storeNano(second, outNano, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long choosePartsNarrow() {
    if (LANES == 2) {
      // A mask of two longs has no species of as many shorts.
      return chooseParts();
    }
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(m, i);
      LongVector b = load(m2, i);
      VectorMask<Long> less = less(a, loadNano(n, i), b, loadNano(n2, i));
      b.blend(a, less).intoArray(out, i);
      ShortVector.fromArray(SHORTS, n2, i)
          .blend(ShortVector.fromArray(SHORTS, n, i), less.cast(SHORTS)).intoArray(outNano, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long addParts() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(m, i);
      LongVector delta = load(q, i);
      LongVector sum = a.add(delta);
      bad = wrapped(a, delta, sum).or(bad);
      sum.intoArray(out, i);
      copyNano(n, outNano, i);
    }
    return bad.reduceLanes(OR);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long hourParts() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockFields.quotient(ClockFields.microOfDay(load(m, i)),
          (MICROS_PER_HOUR - 1) / 2.0, 1.0 / MICROS_PER_HOUR).intoArray(out, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long secondParts() {
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(m, i);
      LongVector rest = a.sub(TruncatedTo.micro(a, ChronoUnit.MINUTES));
      EpochUnits.mulHalves(rest.and(LOW32), 1000).add(loadNano(n, i)).intoArray(out, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long yearParts() {
    for (int i = 0; i < SIZE; i += LANES) {
      VChrono.getYearMicros(load(m, i)).intoArray(out, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long truncateParts() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(m, i);
      LongVector floor = TruncatedTo.micro(a, ChronoUnit.HOURS);
      // A floor that wrapped is positive, and its value is negative.
      bad = a.and(floor.not()).or(bad);
      floor.intoArray(out, i);
      ShortVector.zero(SHORTS).intoArray(outNano, i);
    }
    return bad.reduceLanes(OR);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long zoneParts() {
    for (int i = 0; i < SIZE; i += LANES) {
      VChrono.toLocalMicros(load(m, i), microSteps).intoArray(out, i);
      copyNano(n, outNano, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long microsParts() {
    for (int i = 0; i < SIZE; i += LANES) {
      load(m, i).intoArray(out, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long chainParts() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(m, i);
      LongVector b = load(m2, i);
      LongVector aNano = loadNano(n, i);
      LongVector bNano = loadNano(n2, i);
      LongVector first = NO_MASK ? choose(b, a, lessSign(a, aNano, b, bNano))
          : b.blend(a, less(a, aNano, b, bNano));
      LongVector sum = first.add(LITERAL);
      bad = wrapped(first, first.broadcast(LITERAL), sum).or(bad);
      // TruncatedTo.micro, written out.
      LongVector day = sum.lanewise(ASHR, 13).add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .sub(5_273_437.0).mul(1.0 / 10_546_875).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      DoubleVector micro = sum.sub(day.mul(MICROS_PER_DAY)).add(SHIFT_BITS).reinterpretAsDoubles()
          .sub(SHIFT);
      DoubleVector hour = micro.sub((MICROS_PER_HOUR - 1) / 2.0).mul(1.0 / MICROS_PER_HOUR)
          .add(SHIFT).sub(SHIFT);
      LongVector result = sum.sub(micro.sub(hour.mul((double) MICROS_PER_HOUR)).add(SHIFT)
          .reinterpretAsLongs().sub(SHIFT_BITS));
      result.intoArray(out, i);
      ShortVector.zero(SHORTS).intoArray(outNano, i);
    }
    return bad.reduceLanes(OR);
  }

  // ---------------------------------------------------------------------------------------------
  // One long of nanoseconds, from Spark's parts and back to them

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long lessOneLong() {
    long word = 0;
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector bm = load(m2, i);
      bad = outside(am, LEAST_MICRO, GREATEST_MICRO)
          .or(outside(bm, LEAST_MICRO, GREATEST_MICRO)).or(bad);
      LongVector a = ofParts(am, loadNano(n, i));
      LongVector b = ofParts(bm, loadNano(n2, i));
      long less = NO_MASK ? bitsOf(lessSign(a, b)) : a.compare(LT, b).toLong();
      word |= less << (i & 63);
      if ((i + LANES & 63) == 0) {
        bits[i >>> 6] = word;
        word = 0;
      }
    }
    return bad.reduceLanes(OR);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long chooseOneLong() {
    LongVector bad = LongVector.zero(LONGS);
    LongVector rest = half(TWO32 % 125);
    LongVector times = half(TWO32 / 125);
    LongVector thousand = half(1000);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector bm = load(m2, i);
      bad = outside(am, LEAST_MICRO, GREATEST_MICRO)
          .or(outside(bm, LEAST_MICRO, GREATEST_MICRO)).or(bad);
      LongVector a = ofParts(am, loadNano(n, i));
      LongVector b = ofParts(bm, loadNano(n2, i));
      LongVector least = NO_MASK ? choose(b, a, lessSign(a, b))
          : b.blend(a, a.compare(LT, b));
      // microOf and nanoOf, written out.
      LongVector v = least.lanewise(XOR, Long.MIN_VALUE).lanewise(LSHR, 3);
      LongVector high = v.lanewise(LSHR, 32);
      LongVector low = high.mul(rest).add(v.and(LOW32)).sub(BIAS_125 % 125);
      LongVector floor = low.add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .mul(1.0 / 125).sub(HALF_125).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      LongVector micro = high.mul(times).add(floor).sub(BIAS_125 / 125);
      micro.intoArray(out, i);
      LongVector nano = least.sub(micro.and(LOW32).mul(thousand)).and(LOW32);
      ((ShortVector) nano.convertShape(L2S, SHORTS, 0)).intoArray(outNano, i);
    }
    return bad.reduceLanes(OR);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long addOneLong() {
    LongVector bad = LongVector.zero(LONGS);
    LongVector rest = half(TWO32 % 125);
    LongVector times = half(TWO32 / 125);
    LongVector thousand = half(1000);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector by = load(q, i);
      bad = outside(am, LEAST_MICRO, GREATEST_MICRO)
          .or(outside(by, LEAST_MICRO, GREATEST_MICRO)).or(bad);
      LongVector a = ofParts(am, loadNano(n, i));
      LongVector delta = by.mul(1000);
      LongVector sum = a.add(delta);
      bad = wrapped(a, delta, sum).or(bad);
      // microOf and nanoOf, written out.
      LongVector v = sum.lanewise(XOR, Long.MIN_VALUE).lanewise(LSHR, 3);
      LongVector high = v.lanewise(LSHR, 32);
      LongVector low = high.mul(rest).add(v.and(LOW32)).sub(BIAS_125 % 125);
      LongVector floor = low.add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .mul(1.0 / 125).sub(HALF_125).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      LongVector micro = high.mul(times).add(floor).sub(BIAS_125 / 125);
      micro.intoArray(out, i);
      LongVector nano = sum.sub(micro.and(LOW32).mul(thousand)).and(LOW32);
      ((ShortVector) nano.convertShape(L2S, SHORTS, 0)).intoArray(outNano, i);
    }
    return bad.reduceLanes(OR);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long chainOneLong() {
    LongVector bad = LongVector.zero(LONGS);
    LongVector rest = half(TWO32 % 125);
    LongVector times = half(TWO32 / 125);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector bm = load(m2, i);
      bad = outside(am, LEAST_MICRO, GREATEST_MICRO)
          .or(outside(bm, LEAST_MICRO, GREATEST_MICRO)).or(bad);
      LongVector a = ofParts(am, loadNano(n, i));
      LongVector b = ofParts(bm, loadNano(n2, i));
      LongVector least = NO_MASK ? choose(b, a, lessSign(a, b))
          : b.blend(a, a.compare(LT, b));
      LongVector sum = least.add(LITERAL * 1000);
      bad = wrapped(least, least.broadcast(LITERAL * 1000), sum).or(bad);
      // TruncatedTo.oneLong and microOf, written out.
      LongVector day = sum.lanewise(ASHR, 16).add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .sub(659_179_687.0).mul(1.0 / 1_318_359_375).add(SHIFT).reinterpretAsLongs()
          .sub(SHIFT_BITS);
      DoubleVector nano = sum.sub(day.mul(NANOS_PER_DAY)).add(SHIFT_BITS).reinterpretAsDoubles()
          .sub(SHIFT);
      DoubleVector hour = nano.sub((NANOS_PER_HOUR - 1) / 2.0).mul(1.0 / NANOS_PER_HOUR)
          .add(SHIFT).sub(SHIFT);
      LongVector truncated = sum.sub(nano.sub(hour.mul((double) NANOS_PER_HOUR)).add(SHIFT)
          .reinterpretAsLongs().sub(SHIFT_BITS));
      LongVector v = truncated.lanewise(XOR, Long.MIN_VALUE).lanewise(LSHR, 3);
      LongVector high = v.lanewise(LSHR, 32);
      LongVector low = high.mul(rest).add(v.and(LOW32)).sub(BIAS_125 % 125);
      LongVector floor = low.add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .mul(1.0 / 125).sub(HALF_125).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      LongVector micro = high.mul(times).add(floor).sub(BIAS_125 / 125);
      micro.intoArray(out, i);
      ShortVector.zero(SHORTS).intoArray(outNano, i);
    }
    return bad.reduceLanes(OR);
  }

  // ---------------------------------------------------------------------------------------------
  // Values that arrive as one long of nanoseconds

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long lessOneLongFromOneLong() {
    long word = 0;
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(x, i);
      LongVector b = load(x2, i);
      long less = NO_MASK ? bitsOf(lessSign(a, b)) : a.compare(LT, b).toLong();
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
  public long lessPartsFromOneLong() {
    long word = 0;
    LongVector rest = half(TWO32 % 125);
    LongVector times = half(TWO32 / 125);
    LongVector thousand = half(1000);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector ax = load(x, i);
      LongVector bx = load(x2, i);
      LongVector a = microOf(ax);
      LongVector aNano = nanoOf(ax, a);
      // The same of bx, written out.
      LongVector v = bx.lanewise(XOR, Long.MIN_VALUE).lanewise(LSHR, 3);
      LongVector high = v.lanewise(LSHR, 32);
      LongVector low = high.mul(rest).add(v.and(LOW32)).sub(BIAS_125 % 125);
      LongVector floor = low.add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .mul(1.0 / 125).sub(HALF_125).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      LongVector b = high.mul(times).add(floor).sub(BIAS_125 / 125);
      LongVector bNano = bx.sub(b.and(LOW32).mul(thousand)).and(LOW32);
      long less;
      if (NO_MASK) {
        LongVector borrow = aNano.sub(bNano).lanewise(ASHR, 63);
        less = a.and(b.not()).or(a.lanewise(XOR, b).not().and(a.sub(b).add(borrow)))
            .lanewise(ASHR, 63).and(BIT_OF_LANE).reduceLanes(OR);
      } else {
        less = a.compare(LT, b).or(a.compare(EQ, b).and(aNano.compare(LT, bNano))).toLong();
      }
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
  public long chainOneLongFromOneLong() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(x, i);
      LongVector b = load(x2, i);
      LongVector least = NO_MASK ? choose(b, a, lessSign(a, b))
          : b.blend(a, a.compare(LT, b));
      LongVector sum = least.add(LITERAL * 1000);
      bad = wrapped(least, least.broadcast(LITERAL * 1000), sum).or(bad);
      TruncatedTo.oneLong(sum, ChronoUnit.HOURS).intoArray(out, i);
    }
    return bad.reduceLanes(OR);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long chainPartsFromOneLong() {
    LongVector bad = LongVector.zero(LONGS);
    LongVector rest = half(TWO32 % 125);
    LongVector times = half(TWO32 / 125);
    LongVector thousand = half(1000);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector ax = load(x, i);
      LongVector bx = load(x2, i);
      LongVector a = microOf(ax);
      LongVector aNano = nanoOf(ax, a);
      // The same of bx, written out.
      LongVector v = bx.lanewise(XOR, Long.MIN_VALUE).lanewise(LSHR, 3);
      LongVector high = v.lanewise(LSHR, 32);
      LongVector low = high.mul(rest).add(v.and(LOW32)).sub(BIAS_125 % 125);
      LongVector floor = low.add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .mul(1.0 / 125).sub(HALF_125).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      LongVector b = high.mul(times).add(floor).sub(BIAS_125 / 125);
      LongVector bNano = bx.sub(b.and(LOW32).mul(thousand)).and(LOW32);
      LongVector first;
      if (NO_MASK) {
        LongVector borrow = aNano.sub(bNano).lanewise(ASHR, 63);
        LongVector less = a.and(b.not())
            .or(a.lanewise(XOR, b).not().and(a.sub(b).add(borrow))).lanewise(ASHR, 63);
        first = b.lanewise(XOR, b.lanewise(XOR, a).and(less));
      } else {
        first = b.blend(a, a.compare(LT, b).or(a.compare(EQ, b).and(aNano.compare(LT, bNano))));
      }
      // No sum wraps: the microsecond of a long of nanoseconds is far from a long's ends.
      LongVector sum = first.add(LITERAL);
      // TruncatedTo.micro, written out.
      LongVector day = sum.lanewise(ASHR, 13).add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .sub(5_273_437.0).mul(1.0 / 10_546_875).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      DoubleVector micro = sum.sub(day.mul(MICROS_PER_DAY)).add(SHIFT_BITS).reinterpretAsDoubles()
          .sub(SHIFT);
      DoubleVector hour = micro.sub((MICROS_PER_HOUR - 1) / 2.0).mul(1.0 / MICROS_PER_HOUR)
          .add(SHIFT).sub(SHIFT);
      LongVector result = sum.sub(micro.sub(hour.mul((double) MICROS_PER_HOUR)).add(SHIFT)
          .reinterpretAsLongs().sub(SHIFT_BITS));
      bad = result.sub(LEAST_MICRO).or(result.broadcast(GREATEST_MICRO).sub(result)).or(bad);
      result.mul(1000).intoArray(out, i);
    }
    return bad.reduceLanes(OR);
  }

  // ---------------------------------------------------------------------------------------------
  // From one form to the other

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long convertPartsToOneLong() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(m, i);
      bad = outside(a, LEAST_MICRO, GREATEST_MICRO).or(bad);
      ofParts(a, loadNano(n, i)).intoArray(out, i);
    }
    return bad.reduceLanes(OR);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long convertOneLongToParts() {
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = load(x, i);
      LongVector micro = microOf(a);
      micro.intoArray(out, i);
      storeNano(nanoOf(a, micro), outNano, i);
    }
    return 0;
  }

  // ---------------------------------------------------------------------------------------------
  // Plain loops over Spark's parts

  private static long outside(long v) {
    return v - LEAST_MICRO | GREATEST_MICRO - v;
  }

  private static long wrapped(long a, long b, long sum) {
    return (a ^ sum) & (b ^ sum);
  }

  /** As in {@link ZonedFieldsBenchmark}, from the day. */
  private static long year(long epochDay) {
    long march = epochDay + 719_468;
    int quad = 4 * (int) Math.floorMod(march, 146_097L) + 3;
    int julian = quad + 4 * (quad / 146_097);
    // January and February are from the 306th day of a year that begins with March.
    return Math.floorDiv(march, 146_097L) * 400 + julian / 1461
        + (julian % 1461 / 4 >= 306 ? 1 : 0);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long lessPartsScalar() {
    for (int i = 0; i < SIZE; i += 64) {
      long word = 0;
      for (int j = i; j < i + 64; j++) {
        boolean less = m[j] < m2[j] || m[j] == m2[j] && n[j] < n2[j];
        word |= (less ? 1L : 0L) << j;
      }
      bits[i >>> 6] = word;
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long choosePartsScalar() {
    for (int i = 0; i < SIZE; i++) {
      boolean less = m[i] < m2[i] || m[i] == m2[i] && n[i] < n2[i];
      out[i] = less ? m[i] : m2[i];
      outNano[i] = less ? n[i] : n2[i];
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long addPartsScalar() {
    long bad = 0;
    for (int i = 0; i < SIZE; i++) {
      long sum = m[i] + q[i];
      bad |= wrapped(m[i], q[i], sum);
      out[i] = sum;
      outNano[i] = n[i];
    }
    return bad;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long hourPartsScalar() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = Math.floorMod(m[i], MICROS_PER_DAY) / MICROS_PER_HOUR;
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long secondPartsScalar() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = Math.floorMod(m[i], 60_000_000L) * 1000 + n[i];
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long yearPartsScalar() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = year(Math.floorDiv(m[i], MICROS_PER_DAY));
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long truncatePartsScalar() {
    long bad = 0;
    for (int i = 0; i < SIZE; i++) {
      long floor = m[i] - Math.floorMod(m[i], MICROS_PER_HOUR);
      bad |= m[i] & ~floor;
      out[i] = floor;
      outNano[i] = 0;
    }
    return bad;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long zonePartsScalar() {
    long base = microSteps.base;
    long at0 = microSteps.at0;
    long at1 = microSteps.at1;
    long after0 = microSteps.after0;
    long after1 = microSteps.after1;
    for (int i = 0; i < SIZE; i++) {
      long at = m[i];
      out[i] = at + (at < at0 ? base : at < at1 ? after0 : after1);
      outNano[i] = n[i];
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long microsPartsScalar() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = m[i];
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long chainPartsScalar() {
    long bad = 0;
    for (int i = 0; i < SIZE; i++) {
      long first = m[i] < m2[i] || m[i] == m2[i] && n[i] < n2[i] ? m[i] : m2[i];
      long sum = first + LITERAL;
      bad |= wrapped(first, LITERAL, sum);
      out[i] = sum - Math.floorMod(sum, MICROS_PER_HOUR);
      outNano[i] = 0;
    }
    return bad;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long lessOneLongScalar() {
    long bad = 0;
    for (int i = 0; i < SIZE; i += 64) {
      long word = 0;
      for (int j = i; j < i + 64; j++) {
        bad |= outside(m[j]) | outside(m2[j]);
        boolean less = m[j] * 1000 + n[j] < m2[j] * 1000 + n2[j];
        word |= (less ? 1L : 0L) << j;
      }
      bits[i >>> 6] = word;
    }
    return bad;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long chooseOneLongScalar() {
    long bad = 0;
    for (int i = 0; i < SIZE; i++) {
      bad |= outside(m[i]) | outside(m2[i]);
      long a = m[i] * 1000 + n[i];
      long b = m2[i] * 1000 + n2[i];
      long least = a < b ? a : b;
      long micro = Math.floorDiv(least, 1000L);
      out[i] = micro;
      outNano[i] = (short) (least - micro * 1000);
    }
    return bad;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long addOneLongScalar() {
    long bad = 0;
    for (int i = 0; i < SIZE; i++) {
      bad |= outside(m[i]) | outside(q[i]);
      long a = m[i] * 1000 + n[i];
      long delta = q[i] * 1000;
      long sum = a + delta;
      bad |= wrapped(a, delta, sum);
      long micro = Math.floorDiv(sum, 1000L);
      out[i] = micro;
      outNano[i] = (short) (sum - micro * 1000);
    }
    return bad;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long chainOneLongScalar() {
    long bad = 0;
    for (int i = 0; i < SIZE; i++) {
      bad |= outside(m[i]) | outside(m2[i]);
      long a = m[i] * 1000 + n[i];
      long b = m2[i] * 1000 + n2[i];
      long least = a < b ? a : b;
      long sum = least + LITERAL * 1000;
      bad |= wrapped(least, LITERAL * 1000, sum);
      out[i] = Math.floorDiv(sum - Math.floorMod(sum, NANOS_PER_HOUR), 1000L);
      outNano[i] = 0;
    }
    return bad;
  }
}

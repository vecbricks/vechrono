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
import static jdk.incubator.vector.VectorOperators.LSHL;
import static jdk.incubator.vector.VectorOperators.LSHR;
import static jdk.incubator.vector.VectorOperators.LT;
import static jdk.incubator.vector.VectorOperators.OR;
import static jdk.incubator.vector.VectorOperators.S2L;
import static jdk.incubator.vector.VectorOperators.XOR;

import java.util.concurrent.TimeUnit;
import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.IntVector;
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
 * The operations of {@link NanosFormsBenchmark} in two forms that hold every timestamp of Apache
 * Spark: {@code Seconds}, the seconds since the epoch and the nanosecond of the second, as {@code
 * java.time} counts, and {@code Days}, the days since the epoch and the nanosecond of the day. The
 * rows are named as there and checked for allocation as there. Values that arrive in one of these
 * forms are two longs, and a timestamp that is computed of them is stored as two.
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
    LongVector rest = half(TWO32 % 15_625);
    LongVector times = half(TWO32 / 15_625);
    LongVector million = half(MICROS_PER_SECOND);
    LongVector thousand = half(1000);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector bm = load(m2, i);
      LongVector aShort = loadNano(n, i);
      LongVector bShort = loadNano(n2, i);
      LongVector a = VChrono.splitMicros(am);
      // The same of bm, and nanoOfSecond of each, written out.
      LongVector v = bm.lanewise(XOR, Long.MIN_VALUE).lanewise(LSHR, 6);
      LongVector high = v.lanewise(LSHR, 32);
      LongVector low = high.mul(rest).add(v.and(LOW32)).sub(BIAS_15625 % 15_625);
      LongVector floor = low.add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .mul(1.0 / 15_625).sub(HALF_15625).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      LongVector b = high.mul(times).add(floor).sub(BIAS_15625 / 15_625);
      LongVector aNano = am.sub(a.and(LOW32).mul(million)).and(LOW32).mul(thousand)
          .add(aShort);
      LongVector bNano = bm.sub(b.and(LOW32).mul(million)).and(LOW32).mul(thousand)
          .add(bShort);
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
  public long chooseSeconds() {
    LongVector bad = LongVector.zero(LONGS);
    LongVector rest = half(TWO32 % 15_625);
    LongVector times = half(TWO32 / 15_625);
    LongVector million = half(MICROS_PER_SECOND);
    LongVector thousand = half(1000);
    LongVector by125 = half(BY_125);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector bm = load(m2, i);
      LongVector aShort = loadNano(n, i);
      LongVector bShort = loadNano(n2, i);
      LongVector a = VChrono.splitMicros(am);
      // The same of bm, and nanoOfSecond of each, written out.
      LongVector v = bm.lanewise(XOR, Long.MIN_VALUE).lanewise(LSHR, 6);
      LongVector high = v.lanewise(LSHR, 32);
      LongVector low = high.mul(rest).add(v.and(LOW32)).sub(BIAS_15625 % 15_625);
      LongVector floor = low.add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .mul(1.0 / 15_625).sub(HALF_15625).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      LongVector b = high.mul(times).add(floor).sub(BIAS_15625 / 15_625);
      LongVector aNano = am.sub(a.and(LOW32).mul(million)).and(LOW32).mul(thousand)
          .add(aShort);
      LongVector bNano = bm.sub(b.and(LOW32).mul(million)).and(LOW32).mul(thousand)
          .add(bShort);
      LongVector first;
      LongVector second;
      if (NO_MASK) {
        LongVector borrow = aNano.sub(bNano).lanewise(ASHR, 63);
        LongVector less = a.and(b.not())
            .or(a.lanewise(XOR, b).not().and(a.sub(b).add(borrow))).lanewise(ASHR, 63);
        first = b.lanewise(XOR, b.lanewise(XOR, a).and(less));
        second = bNano.lanewise(XOR, bNano.lanewise(XOR, aNano).and(less));
      } else {
        VectorMask<Long> less =
            a.compare(LT, b).or(a.compare(EQ, b).and(aNano.compare(LT, bNano)));
        first = b.blend(a, less);
        second = bNano.blend(aNano, less);
      }
      bad = first.sub(LEAST_SECOND).or(first.broadcast(GREATEST_SECOND).sub(first)).or(bad);
      // storeSeconds, written out.
      LongVector whole = first.mul(MICROS_PER_SECOND);
      LongVector micro = whole
          .add(second.lanewise(LSHR, 3).and(LOW32).mul(by125).lanewise(LSHR, 34));
      micro.intoArray(out, i);
      LongVector nano =
          second.sub(micro.sub(whole).and(LOW32).mul(thousand)).and(LOW32);
      ((ShortVector) nano.convertShape(L2S, SHORTS, 0)).intoArray(outNano, i);
    }
    return bad.reduceLanes(OR);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long addSeconds() {
    LongVector bad = LongVector.zero(LONGS);
    LongVector rest = half(TWO32 % 15_625);
    LongVector times = half(TWO32 / 15_625);
    LongVector million = half(MICROS_PER_SECOND);
    LongVector thousand = half(1000);
    LongVector by125 = half(BY_125);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector by = load(q, i);
      LongVector aShort = loadNano(n, i);
      LongVector a = VChrono.splitMicros(am);
      // The same of by, and VChrono.splitMicrosNano of each, written out.
      LongVector v = by.lanewise(XOR, Long.MIN_VALUE).lanewise(LSHR, 6);
      LongVector high = v.lanewise(LSHR, 32);
      LongVector low = high.mul(rest).add(v.and(LOW32)).sub(BIAS_15625 % 15_625);
      LongVector floor = low.add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .mul(1.0 / 15_625).sub(HALF_15625).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      LongVector delta = high.mul(times).add(floor).sub(BIAS_15625 / 15_625);
      LongVector aNano = am.sub(a.and(LOW32).mul(million)).and(LOW32).mul(thousand)
          .add(aShort);
      LongVector deltaNano =
          by.sub(delta.and(LOW32).mul(million)).and(LOW32).mul(thousand);
      // The sum of PlusNanos, one carry for both words.
      LongVector over = aNano.add(deltaNano).sub(NANOS_PER_SECOND);
      LongVector borrow = over.lanewise(ASHR, 63);
      LongVector first = a.add(delta).add(1).add(borrow);
      LongVector second = over.add(borrow.and(NANOS_PER_SECOND));
      bad = first.sub(LEAST_SECOND).or(first.broadcast(GREATEST_SECOND).sub(first)).or(bad);
      // storeSeconds, written out.
      LongVector whole = first.mul(MICROS_PER_SECOND);
      LongVector micro = whole
          .add(second.lanewise(LSHR, 3).and(LOW32).mul(by125).lanewise(LSHR, 34));
      micro.intoArray(out, i);
      LongVector nano =
          second.sub(micro.sub(whole).and(LOW32).mul(thousand)).and(LOW32);
      ((ShortVector) nano.convertShape(L2S, SHORTS, 0)).intoArray(outNano, i);
    }
    return bad.reduceLanes(OR);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long hourSeconds() {
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector ofDay = ClockFields.secondOfDay(VChrono.splitMicros(load(m, i)));
      // ClockFields.hour, written out.
      ofDay.lanewise(LSHR, 4).reinterpretAsInts().mul(9321).lanewise(LSHR, 21)
          .reinterpretAsLongs().intoArray(out, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long secondSeconds() {
    LongVector billion = half(NANOS_PER_SECOND);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector a = VChrono.splitMicros(am);
      LongVector aNano = nanoOfSecond(am, a, n, i);
      // VChrono.getSecond, written out: the day, the second of the day, and that of the minute.
      LongVector day = a.lanewise(ASHR, 7).add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .sub(337.0).mul(1.0 / 675).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      IntVector ofDay = a.sub(day.mul(SECONDS_PER_DAY)).reinterpretAsInts();
      IntVector minute = ofDay.lanewise(LSHR, 2).mul(34_953).lanewise(LSHR, 19);
      LongVector second = ofDay.sub(minute.mul(60)).reinterpretAsLongs();
      second.and(LOW32).mul(billion).add(aNano).intoArray(out, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long yearSeconds() {
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector day = ClockFields.day(VChrono.splitMicros(load(m, i)));
      // CalendarFields.year, written out.
      LongVector march = day.add(719_468);
      LongVector era = march.add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .sub(73_048.0).mul(1.0 / 146_097).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      IntVector quad = march.reinterpretAsInts().sub(era.reinterpretAsInts().mul(146_097))
          .mul(4).add(3);
      IntVector century = quad.mul(1837).lanewise(LSHR, 28);
      century = century.add(
          quad.sub(century.mul(146_097)).neg().add(146_096).lanewise(LSHR, 31));
      IntVector julian = quad.add(century.mul(4));
      IntVector year = julian.mul(2870).lanewise(LSHR, 22);
      year = year.add(julian.sub(year.mul(1461)).neg().add(1460).lanewise(LSHR, 31));
      IntVector dayOfYear = julian.sub(year.mul(1461)).lanewise(LSHR, 2);
      IntVector date = year.lanewise(LSHL, 9).add(dayOfYear);
      IntVector january = date.and(511).neg().add(305).lanewise(LSHR, 31);
      era.reinterpretAsInts().mul(400).add(date.lanewise(LSHR, 9)).add(january)
          .reinterpretAsLongs().lanewise(LSHL, 32).lanewise(ASHR, 32).intoArray(out, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long truncateSeconds() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector a = VChrono.splitMicros(load(m, i));
      // TruncatedTo.second, written out.
      LongVector day = a.lanewise(ASHR, 7).add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .sub(337.0).mul(1.0 / 675).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      DoubleVector ofDay = a.sub(day.mul(SECONDS_PER_DAY)).add(SHIFT_BITS)
          .reinterpretAsDoubles().sub(SHIFT);
      DoubleVector hour = ofDay.sub(3599 / 2.0).mul(1.0 / 3600).add(SHIFT).sub(SHIFT);
      LongVector first = a.sub(
          ofDay.sub(hour.mul(3600.0)).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS));
      bad = first.sub(LEAST_SECOND).or(first.broadcast(GREATEST_SECOND).sub(first)).or(bad);
      first.mul(MICROS_PER_SECOND).intoArray(out, i);
      ShortVector.zero(SHORTS).intoArray(outNano, i);
    }
    return bad.reduceLanes(OR);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long zoneSeconds() {
    LongVector bad = LongVector.zero(LONGS);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector a = VChrono.splitMicros(am);
      LongVector first = VChrono.toLocal(a, secondSteps);
      // loadNano, half and nanoOfSecond, written out: with no mask, the zone takes the graph near
      // the limit.
      LongVector aShort =
          (LongVector) ShortVector.fromArray(SHORTS, n, i).convertShape(S2L, LONGS, 0);
      LongVector million = a.broadcast(MICROS_PER_SECOND << 32).lanewise(LSHR, 32);
      LongVector thousand = a.broadcast(1000L << 32).lanewise(LSHR, 32);
      LongVector by125 = a.broadcast(BY_125 << 32).lanewise(LSHR, 32);
      LongVector aNano = am.sub(a.and(LOW32).mul(million)).and(LOW32).mul(thousand)
          .add(aShort);
      bad = first.sub(LEAST_SECOND).or(first.broadcast(GREATEST_SECOND).sub(first)).or(bad);
      // storeSeconds, written out.
      LongVector whole = first.mul(MICROS_PER_SECOND);
      LongVector micro = whole
          .add(aNano.lanewise(LSHR, 3).and(LOW32).mul(by125).lanewise(LSHR, 34));
      micro.intoArray(out, i);
      LongVector nano =
          aNano.sub(micro.sub(whole).and(LOW32).mul(thousand)).and(LOW32);
      ((ShortVector) nano.convertShape(L2S, SHORTS, 0)).intoArray(outNano, i);
    }
    return bad.reduceLanes(OR);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long microsSeconds() {
    LongVector bad = LongVector.zero(LONGS);
    LongVector by125 = half(BY_125);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector a = VChrono.splitMicros(am);
      LongVector aNano = nanoOfSecond(am, a, n, i);
      bad = a.sub(LEAST_SECOND).or(a.broadcast(GREATEST_SECOND).sub(a)).or(bad);
      // VChrono.joinMicros, written out.
      a.mul(MICROS_PER_SECOND)
          .add(aNano.lanewise(LSHR, 3).and(LOW32).mul(by125).lanewise(LSHR, 34))
          .intoArray(out, i);
    }
    return bad.reduceLanes(OR);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long chainSeconds() {
    LongVector bad = LongVector.zero(LONGS);
    LongVector rest = half(TWO32 % 15_625);
    LongVector times = half(TWO32 / 15_625);
    LongVector million = half(MICROS_PER_SECOND);
    LongVector thousand = half(1000);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector bm = load(m2, i);
      LongVector aShort = loadNano(n, i);
      LongVector bShort = loadNano(n2, i);
      LongVector a = VChrono.splitMicros(am);
      // The same of bm, and nanoOfSecond of each, written out.
      LongVector v = bm.lanewise(XOR, Long.MIN_VALUE).lanewise(LSHR, 6);
      LongVector high = v.lanewise(LSHR, 32);
      LongVector low = high.mul(rest).add(v.and(LOW32)).sub(BIAS_15625 % 15_625);
      LongVector floor = low.add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .mul(1.0 / 15_625).sub(HALF_15625).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      LongVector b = high.mul(times).add(floor).sub(BIAS_15625 / 15_625);
      LongVector aNano = am.sub(a.and(LOW32).mul(million)).and(LOW32).mul(thousand)
          .add(aShort);
      LongVector bNano = bm.sub(b.and(LOW32).mul(million)).and(LOW32).mul(thousand)
          .add(bShort);
      LongVector first;
      LongVector second;
      if (NO_MASK) {
        LongVector borrow = aNano.sub(bNano).lanewise(ASHR, 63);
        LongVector less = a.and(b.not())
            .or(a.lanewise(XOR, b).not().and(a.sub(b).add(borrow))).lanewise(ASHR, 63);
        first = b.lanewise(XOR, b.lanewise(XOR, a).and(less));
        second = bNano.lanewise(XOR, bNano.lanewise(XOR, aNano).and(less));
      } else {
        VectorMask<Long> less =
            a.compare(LT, b).or(a.compare(EQ, b).and(aNano.compare(LT, bNano)));
        first = b.blend(a, less);
        second = bNano.blend(aNano, less);
      }
      // VChrono.plusNanos and TruncatedTo.second, written out.
      LongVector sum = first.add(LITERAL_SECOND).add(1)
          .add(second.add(LITERAL_NANO).sub(NANOS_PER_SECOND).lanewise(ASHR, 63));
      LongVector day = sum.lanewise(ASHR, 7).add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .sub(337.0).mul(1.0 / 675).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      DoubleVector ofDay = sum.sub(day.mul(SECONDS_PER_DAY)).add(SHIFT_BITS)
          .reinterpretAsDoubles().sub(SHIFT);
      DoubleVector hour = ofDay.sub(3599 / 2.0).mul(1.0 / 3600).add(SHIFT).sub(SHIFT);
      LongVector result = sum.sub(
          ofDay.sub(hour.mul(3600.0)).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS));
      bad = result.sub(LEAST_SECOND).or(result.broadcast(GREATEST_SECOND).sub(result)).or(bad);
      result.mul(MICROS_PER_SECOND).intoArray(out, i);
      ShortVector.zero(SHORTS).intoArray(outNano, i);
    }
    return bad.reduceLanes(OR);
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
    LongVector thousand = half(1000);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector ax = load(s, i);
      LongVector bx = load(s2, i);
      bad = outside(ax, LEAST_SECOND, GREATEST_SECOND)
          .or(outside(bx, LEAST_SECOND, GREATEST_SECOND)).or(bad);
      LongVector ay = load(f, i);
      LongVector by = load(f2, i);
      LongVector a = VChrono.joinMicros(ax, ay);
      LongVector b = VChrono.joinMicros(bx, by);
      // nanoOfMicro of each, written out.
      LongVector aNano =
          ay.sub(a.sub(ax.mul(MICROS_PER_SECOND)).and(LOW32).mul(thousand)).and(LOW32);
      LongVector bNano =
          by.sub(b.sub(bx.mul(MICROS_PER_SECOND)).and(LOW32).mul(thousand)).and(LOW32);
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
    return bad.reduceLanes(OR);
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
      // TruncatedTo.second, written out.
      LongVector day = sum.lanewise(ASHR, 7).add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .sub(337.0).mul(1.0 / 675).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      DoubleVector ofDay = sum.sub(day.mul(SECONDS_PER_DAY)).add(SHIFT_BITS)
          .reinterpretAsDoubles().sub(SHIFT);
      DoubleVector hour = ofDay.sub(3599 / 2.0).mul(1.0 / 3600).add(SHIFT).sub(SHIFT);
      LongVector result = sum.sub(
          ofDay.sub(hour.mul(3600.0)).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS));
      result.intoArray(out, i);
      LongVector.zero(LONGS).intoArray(outSecond, i);
    }
    return 0;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long chainPartsFromSeconds() {
    LongVector bad = LongVector.zero(LONGS);
    LongVector rest = half(TWO32 % 15_625);
    LongVector times = half(TWO32 / 15_625);
    LongVector thousand = half(1000);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector ax = load(s, i);
      LongVector bx = load(s2, i);
      bad = outside(ax, LEAST_SECOND, GREATEST_SECOND)
          .or(outside(bx, LEAST_SECOND, GREATEST_SECOND)).or(bad);
      LongVector ay = load(f, i);
      LongVector by = load(f2, i);
      LongVector a = VChrono.joinMicros(ax, ay);
      LongVector b = VChrono.joinMicros(bx, by);
      // nanoOfMicro of each, written out.
      LongVector aNano =
          ay.sub(a.sub(ax.mul(MICROS_PER_SECOND)).and(LOW32).mul(thousand)).and(LOW32);
      LongVector bNano =
          by.sub(b.sub(bx.mul(MICROS_PER_SECOND)).and(LOW32).mul(thousand)).and(LOW32);
      LongVector first;
      if (NO_MASK) {
        LongVector borrow = aNano.sub(bNano).lanewise(ASHR, 63);
        LongVector less = a.and(b.not())
            .or(a.lanewise(XOR, b).not().and(a.sub(b).add(borrow))).lanewise(ASHR, 63);
        first = b.lanewise(XOR, b.lanewise(XOR, a).and(less));
      } else {
        first = b.blend(a, a.compare(LT, b).or(a.compare(EQ, b).and(aNano.compare(LT, bNano))));
      }
      LongVector sum = first.add(LITERAL);
      bad = first.lanewise(XOR, sum).and(first.broadcast(LITERAL).lanewise(XOR, sum)).or(bad);
      // TruncatedTo.micro and VChrono.splitMicros, written out.
      LongVector day = sum.lanewise(ASHR, 13).add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .sub(5_273_437.0).mul(1.0 / 10_546_875).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      DoubleVector ofDay = sum.sub(day.mul(MICROS_PER_DAY)).add(SHIFT_BITS).reinterpretAsDoubles()
          .sub(SHIFT);
      DoubleVector hour = ofDay.sub((MICROS_PER_HOUR - 1) / 2.0).mul(1.0 / MICROS_PER_HOUR)
          .add(SHIFT).sub(SHIFT);
      LongVector hours = sum.sub(ofDay.sub(hour.mul((double) MICROS_PER_HOUR)).add(SHIFT)
          .reinterpretAsLongs().sub(SHIFT_BITS));
      LongVector v = hours.lanewise(XOR, Long.MIN_VALUE).lanewise(LSHR, 6);
      LongVector high = v.lanewise(LSHR, 32);
      LongVector low = high.mul(rest).add(v.and(LOW32)).sub(BIAS_15625 % 15_625);
      LongVector floor = low.add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .mul(1.0 / 15_625).sub(HALF_15625).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      LongVector result = high.mul(times).add(floor).sub(BIAS_15625 / 15_625);
      result.intoArray(out, i);
      LongVector.zero(LONGS).intoArray(outSecond, i);
    }
    return bad.reduceLanes(OR);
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
      bad = outside(a, LEAST_SECOND, GREATEST_SECOND).or(bad);
      storeSeconds(a, load(f, i), i);
    }
    return bad.reduceLanes(OR);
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
      bad = outside(a, -9_223_372_036L, 9_223_372_035L).or(bad);
      a.mul(NANOS_PER_SECOND).add(load(f, i)).intoArray(out, i);
    }
    return bad.reduceLanes(OR);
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
  public long chooseDays() {
    LongVector bad = LongVector.zero(LONGS);
    LongVector thousand = half(1000);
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
        LongVector borrow = aNano.sub(bNano).lanewise(ASHR, 63);
        LongVector less = a.and(b.not())
            .or(a.lanewise(XOR, b).not().and(a.sub(b).add(borrow))).lanewise(ASHR, 63);
        first = b.lanewise(XOR, b.lanewise(XOR, a).and(less));
        second = bNano.lanewise(XOR, bNano.lanewise(XOR, aNano).and(less));
      } else {
        VectorMask<Long> less =
            a.compare(LT, b).or(a.compare(EQ, b).and(aNano.compare(LT, bNano)));
        first = b.blend(a, less);
        second = bNano.blend(aNano, less);
      }
      bad = first.sub(LEAST_DAY).or(first.broadcast(GREATEST_DAY).sub(first)).or(bad);
      // storeDays, written out.
      LongVector micro = second.add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .sub(999 / 2.0).mul(1.0 / 1000).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      first.mul(MICROS_PER_DAY).add(micro).intoArray(out, i);
      LongVector nano = second.sub(micro.and(LOW32).mul(thousand)).and(LOW32);
      ((ShortVector) nano.convertShape(L2S, SHORTS, 0)).intoArray(outNano, i);
    }
    return bad.reduceLanes(OR);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long addDays() {
    LongVector bad = LongVector.zero(LONGS);
    LongVector thousand = half(1000);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector am = load(m, i);
      LongVector a = ClockFields.dayMicros(am);
      LongVector aNano = nanoOfDay(am, a, n, i);
      LongVector by = load(q, i);
      LongVector delta = ClockFields.dayMicros(by);
      LongVector deltaNano = by.sub(delta.mul(MICROS_PER_DAY)).mul(1000);
      // The sum of PlusNanos, one carry for both words.
      LongVector over = aNano.add(deltaNano).sub(NANOS_PER_DAY);
      LongVector borrow = over.lanewise(ASHR, 63);
      LongVector first = a.add(delta).add(1).add(borrow);
      LongVector second = over.add(borrow.and(NANOS_PER_DAY));
      bad = first.sub(LEAST_DAY).or(first.broadcast(GREATEST_DAY).sub(first)).or(bad);
      // storeDays, written out.
      LongVector micro = second.add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .sub(999 / 2.0).mul(1.0 / 1000).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      first.mul(MICROS_PER_DAY).add(micro).intoArray(out, i);
      LongVector nano = second.sub(micro.and(LOW32).mul(thousand)).and(LOW32);
      ((ShortVector) nano.convertShape(L2S, SHORTS, 0)).intoArray(outNano, i);
    }
    return bad.reduceLanes(OR);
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
      bad = outside(a, LEAST_DAY, GREATEST_DAY).or(bad);
      microOfHour(a, nanoOfDay(am, a, n, i)).intoArray(out, i);
      ShortVector.zero(SHORTS).intoArray(outNano, i);
    }
    return bad.reduceLanes(OR);
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(SIZE)
  public long zoneDays() {
    LongVector bad = LongVector.zero(LONGS);
    LongVector thousand = half(1000);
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
        LongVector before1 = a.and(day1.not()).or(a.lanewise(XOR, day1).not()
            .and(a.sub(day1).add(aNano.sub(nano1).lanewise(ASHR, 63)))).lanewise(ASHR, 63);
        LongVector before0 = a.and(day0.not()).or(a.lanewise(XOR, day0).not()
            .and(a.sub(day0).add(aNano.sub(nano0).lanewise(ASHR, 63)))).lanewise(ASHR, 63);
        day = day.lanewise(XOR, day.lanewise(XOR, a.broadcast(after0Day)).and(before1));
        day = day.lanewise(XOR, day.lanewise(XOR, a.broadcast(baseDay)).and(before0));
        nano = nano.lanewise(XOR, nano.lanewise(XOR, a.broadcast(after0Nano)).and(before1));
        nano = nano.lanewise(XOR, nano.lanewise(XOR, a.broadcast(baseNano)).and(before0));
      } else {
        VectorMask<Long> before1 =
            a.compare(LT, day1).or(a.compare(EQ, day1).and(aNano.compare(LT, nano1)));
        VectorMask<Long> before0 =
            a.compare(LT, day0).or(a.compare(EQ, day0).and(aNano.compare(LT, nano0)));
        day = day.blend(after0Day, before1).blend(baseDay, before0);
        nano = nano.blend(after0Nano, before1).blend(baseNano, before0);
      }
      // The sum of PlusNanos, one carry for both words.
      LongVector over = aNano.add(nano).sub(NANOS_PER_DAY);
      LongVector borrow = over.lanewise(ASHR, 63);
      LongVector first = a.add(day).add(1).add(borrow);
      LongVector second = over.add(borrow.and(NANOS_PER_DAY));
      bad = first.sub(LEAST_DAY).or(first.broadcast(GREATEST_DAY).sub(first)).or(bad);
      // storeDays, written out.
      LongVector micro = second.add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .sub(999 / 2.0).mul(1.0 / 1000).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      first.mul(MICROS_PER_DAY).add(micro).intoArray(out, i);
      LongVector within = second.sub(micro.and(LOW32).mul(thousand)).and(LOW32);
      ((ShortVector) within.convertShape(L2S, SHORTS, 0)).intoArray(outNano, i);
    }
    return bad.reduceLanes(OR);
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
      bad = outside(a, LEAST_DAY, GREATEST_DAY).or(bad);
      a.mul(MICROS_PER_DAY).add(over(aNano, 1000)).intoArray(out, i);
    }
    return bad.reduceLanes(OR);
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
        LongVector borrow = aNano.sub(bNano).lanewise(ASHR, 63);
        LongVector less = a.and(b.not())
            .or(a.lanewise(XOR, b).not().and(a.sub(b).add(borrow))).lanewise(ASHR, 63);
        first = b.lanewise(XOR, b.lanewise(XOR, a).and(less));
        second = bNano.lanewise(XOR, bNano.lanewise(XOR, aNano).and(less));
      } else {
        VectorMask<Long> less =
            a.compare(LT, b).or(a.compare(EQ, b).and(aNano.compare(LT, bNano)));
        first = b.blend(a, less);
        second = bNano.blend(aNano, less);
      }
      // The sum of PlusNanos and microOfHour, written out.
      LongVector over = second.add(first.broadcast(1000 * LITERAL)).sub(NANOS_PER_DAY);
      LongVector borrow = over.lanewise(ASHR, 63);
      LongVector day = first.add(LongVector.zero(LONGS)).add(1).add(borrow);
      bad = day.sub(LEAST_DAY).or(day.broadcast(GREATEST_DAY).sub(day)).or(bad);
      LongVector hour = over.add(borrow.and(NANOS_PER_DAY)).add(SHIFT_BITS)
          .reinterpretAsDoubles().sub(SHIFT).sub((NANOS_PER_HOUR - 1) / 2.0)
          .mul(1.0 / NANOS_PER_HOUR).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      day.mul(MICROS_PER_DAY).add(hour.mul(MICROS_PER_HOUR)).intoArray(out, i);
      ShortVector.zero(SHORTS).intoArray(outNano, i);
    }
    return bad.reduceLanes(OR);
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
    LongVector thousand = half(1000);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector ax = load(d, i);
      LongVector bx = load(d2, i);
      bad = outside(ax, LEAST_DAY, GREATEST_DAY)
          .or(outside(bx, LEAST_DAY, GREATEST_DAY)).or(bad);
      LongVector ay = load(t, i);
      LongVector by = load(t2, i);
      LongVector aMicro = over(ay, 1000);
      LongVector bMicro = over(by, 1000);
      LongVector a = ax.mul(MICROS_PER_DAY).add(aMicro);
      LongVector b = bx.mul(MICROS_PER_DAY).add(bMicro);
      // nanoOf of each, written out.
      LongVector aNano = ay.sub(aMicro.and(LOW32).mul(thousand)).and(LOW32);
      LongVector bNano = by.sub(bMicro.and(LOW32).mul(thousand)).and(LOW32);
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
    return bad.reduceLanes(OR);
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
    LongVector thousand = half(1000);
    for (int i = 0; i < SIZE; i += LANES) {
      LongVector ax = load(d, i);
      LongVector bx = load(d2, i);
      bad = outside(ax, LEAST_DAY, GREATEST_DAY)
          .or(outside(bx, LEAST_DAY, GREATEST_DAY)).or(bad);
      LongVector ay = load(t, i);
      LongVector by = load(t2, i);
      LongVector aMicro = over(ay, 1000);
      LongVector bMicro = over(by, 1000);
      LongVector a = ax.mul(MICROS_PER_DAY).add(aMicro);
      LongVector b = bx.mul(MICROS_PER_DAY).add(bMicro);
      // nanoOf of each, written out.
      LongVector aNano = ay.sub(aMicro.and(LOW32).mul(thousand)).and(LOW32);
      LongVector bNano = by.sub(bMicro.and(LOW32).mul(thousand)).and(LOW32);
      LongVector first;
      if (NO_MASK) {
        LongVector borrow = aNano.sub(bNano).lanewise(ASHR, 63);
        LongVector less = a.and(b.not())
            .or(a.lanewise(XOR, b).not().and(a.sub(b).add(borrow))).lanewise(ASHR, 63);
        first = b.lanewise(XOR, b.lanewise(XOR, a).and(less));
      } else {
        first = b.blend(a, a.compare(LT, b).or(a.compare(EQ, b).and(aNano.compare(LT, bNano))));
      }
      // No sum wraps: the last day that the guards leave ends 14,000 seconds before a long does.
      LongVector sum = first.add(LITERAL);
      // TruncatedTo.micro and ClockForms.dayMicrosToday, written out.
      LongVector sumDay = sum.lanewise(ASHR, 13).add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT)
          .sub(5_273_437.0).mul(1.0 / 10_546_875).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
      DoubleVector ofDay = sum.sub(sumDay.mul(MICROS_PER_DAY)).add(SHIFT_BITS)
          .reinterpretAsDoubles().sub(SHIFT);
      DoubleVector hour = ofDay.sub((MICROS_PER_HOUR - 1) / 2.0).mul(1.0 / MICROS_PER_HOUR)
          .add(SHIFT).sub(SHIFT);
      LongVector result = sum.sub(ofDay.sub(hour.mul((double) MICROS_PER_HOUR)).add(SHIFT)
          .reinterpretAsLongs().sub(SHIFT_BITS));
      LongVector day = result.lanewise(ASHR, 13).add(SHIFT_BITS).reinterpretAsDoubles()
          .sub(SHIFT).sub(5_273_437.0).mul(1.0 / 10_546_875).add(SHIFT).reinterpretAsLongs()
          .sub(SHIFT_BITS);
      day.intoArray(out, i);
      result.sub(day.mul(MICROS_PER_DAY)).mul(1000).intoArray(outSecond, i);
    }
    return bad.reduceLanes(OR);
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
      bad = outside(a, LEAST_DAY, GREATEST_DAY).or(bad);
      storeDays(a, load(t, i), i);
    }
    return bad.reduceLanes(OR);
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
      bad = outside(a, -106_751, 106_750).or(bad);
      a.mul(NANOS_PER_DAY).add(load(t, i)).intoArray(out, i);
    }
    return bad.reduceLanes(OR);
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

/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.util.SplittableRandom;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.ShortVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * The data of the benchmarks of a nanosecond timestamp's forms, and what their loops share. A
 * timestamp arrives as epoch microseconds in a long and the nanoseconds within one in a short, as
 * one long of nanoseconds, or as two longs: epoch seconds and the nanosecond of the second, or
 * epoch days and the nanosecond of the day. A loop returns a negative number if a row was outside
 * the range of what it computes, and then no row of its result counts.
 *
 * <p><b>What a loop may call.</b> C2 inlines a method of ours, unless it is trivial, only while it
 * has made at most 18,000 nodes for the loop, dead ones among them ({@code
 * NodeCountInliningCutoff}, which no option of a product JVM moves). A call past that stays a call,
 * and each vector it takes or returns is an object in every step. The Vector API's own methods are
 * exempt: C2 inlines them later. One of them makes 400 to 650 nodes, and a division to seconds
 * 11,000. So a loop that would come near the limit calls our methods for its first conversions
 * alone, and writes out what comes after in calls of the Vector API, as a code generator does. What
 * is written out is the library's arithmetic, operation by operation. CI fails on a loop that
 * allocates.
 *
 * <p>A loop that carries a vector passes it as an argument, as in {@code x.or(bad)}, and calls no
 * method of it: C2 knows the class of a carried vector from a profile alone.
 */
@State(Scope.Thread)
public abstract class NanosFormsState {

  /** So that the arrays of any one row stay in the first cache. */
  static final int SIZE = 512;

  static final VectorSpecies<Long> LONGS = LongVector.SPECIES_PREFERRED;
  static final int LANES = LONGS.length();

  /** The shorts beside the longs of one vector. For two longs it holds four, two unused. */
  static final VectorSpecies<Short> SHORTS =
      LANES == 8 ? ShortVector.SPECIES_128 : ShortVector.SPECIES_64;

  /** Room past the last row for the two unused shorts. */
  static final int PAD = 4;

  /** C2 has no instructions for a mask of two long lanes on x86. */
  static final boolean NO_MASK = ToLocal.X86 && LANES == 2;

  /** 1:00:01.5, in microseconds. */
  static final long LITERAL = 3_601_500_000L;

  static final long MICROS_PER_HOUR = 3_600_000_000L;
  static final long SECONDS_PER_DAY = 86_400;
  static final long MICROS_PER_DAY = 86_400_000_000L;
  static final long NANOS_PER_DAY = 86_400_000_000_000L;
  static final long LOW32 = 0xFFFF_FFFFL;

  /** The microseconds whose nanoseconds are a long, whatever the second word. */
  static final long LEAST_MICRO = -9_223_372_036_854_775L;
  static final long GREATEST_MICRO = 9_223_372_036_854_774L;

  static final LongVector BIT_OF_LANE =
      LongVector.fromArray(LONGS, new long[] {1, 2, 4, 8, 16, 32, 64, 128}, 0);

  /** As in {@link SplitNanos}: added to a whole number under 2^51, it leaves it in the low bits. */
  static final double SHIFT = SplitNanos.SHIFT;
  static final long SHIFT_BITS = SplitNanos.SHIFT_BITS;

  // floor(v / 1000) and floor(v / 1000000), as EpochUnits.floorDivide makes them: by 125 and by
  // 15,625, after a shift by 3 and by 6 of v + 2^63, which adds a bias of 2^60 and of 2^57.
  static final long BIAS_125 = 1L << 60;
  static final long BIAS_15625 = 1L << 57;
  static final double HALF_125 = 124 / 250.0;
  static final double HALF_15625 = 15_624 / 31_250.0;
  static final long TWO32 = 1L << 32;
  /** {@code n * 137438954 >>> 34} is {@code n / 125} for {@code n} under 125,000,000. */
  static final long BY_125 = 137_438_954;

  long[] m = new long[SIZE];
  long[] m2 = new long[SIZE];
  short[] n = new short[SIZE + PAD];
  short[] n2 = new short[SIZE + PAD];
  long[] x = new long[SIZE];
  long[] x2 = new long[SIZE];
  long[] s = new long[SIZE];
  long[] s2 = new long[SIZE];
  long[] f = new long[SIZE];
  long[] f2 = new long[SIZE];
  long[] d = new long[SIZE];
  long[] d2 = new long[SIZE];
  long[] t = new long[SIZE];
  long[] t2 = new long[SIZE];
  long[] q = new long[SIZE];

  long[] out = new long[SIZE];
  short[] outNano = new short[SIZE + PAD];
  long[] outSecond = new long[SIZE];
  long[] bits = new long[SIZE / 64];

  ZoneSteps microSteps;
  ZoneSteps secondSteps;

  /** The two changes of {@code microSteps}, as a day and the nanosecond of the day. */
  long at0Day, at0Nano, at1Day, at1Nano;

  /** The offset before the first change and after each, as a day, 0 or -1, and the rest of it. */
  long baseDay, baseNano, after0Day, after0Nano, after1Day, after1Nano;

  /** Days of 2025, two of them left out at each end, so that every result is in 2025. */
  @Setup
  public void setUp() {
    long least = 1_735_862_400_000_000L;
    long until = 1_767_052_800_000_000L;
    var random = new SplittableRandom(662);
    for (int i = 0; i < SIZE; i++) {
      m[i] = random.nextLong(least, until);
      n[i] = (short) random.nextInt(1000);
      // Of 16 pairs one is equal, one is equal in the first word alone, and one is a microsecond
      // apart there, where a borrow of the wrong size would show.
      int tie = random.nextInt(16);
      m2[i] = tie < 2 ? m[i] : tie == 2 ? m[i] + 1 : random.nextLong(least, until);
      n2[i] = tie == 0 ? n[i] : (short) random.nextInt(1000);
      q[i] = random.nextLong(-86_400_000_000L, 86_400_000_001L);
    }
    fillForms();
    ZoneData zone = Zones.of(ToLocalBenchmark.ZONE.getRules());
    microSteps = ZoneSteps.ofMicros(zone, least, until - 1);
    secondSteps = ZoneSteps.of(zone, least / 1_000_000, (until - 1) / 1_000_000);
    at0Day = Math.floorDiv(microSteps.at0, MICROS_PER_DAY);
    at0Nano = Math.floorMod(microSteps.at0, MICROS_PER_DAY) * 1000;
    at1Day = Math.floorDiv(microSteps.at1, MICROS_PER_DAY);
    at1Nano = Math.floorMod(microSteps.at1, MICROS_PER_DAY) * 1000;
    baseDay = Math.floorDiv(microSteps.base, MICROS_PER_DAY);
    baseNano = Math.floorMod(microSteps.base, MICROS_PER_DAY) * 1000;
    after0Day = Math.floorDiv(microSteps.after0, MICROS_PER_DAY);
    after0Nano = Math.floorMod(microSteps.after0, MICROS_PER_DAY) * 1000;
    after1Day = Math.floorDiv(microSteps.after1, MICROS_PER_DAY);
    after1Nano = Math.floorMod(microSteps.after1, MICROS_PER_DAY) * 1000;
  }

  /** Writes the values of Spark's parts in the other forms. */
  void fillForms() {
    for (int i = 0; i < SIZE; i++) {
      x[i] = m[i] * 1000 + n[i];
      x2[i] = m2[i] * 1000 + n2[i];
      s[i] = Math.floorDiv(m[i], 1_000_000L);
      s2[i] = Math.floorDiv(m2[i], 1_000_000L);
      f[i] = Math.floorMod(m[i], 1_000_000L) * 1000 + n[i];
      f2[i] = Math.floorMod(m2[i], 1_000_000L) * 1000 + n2[i];
      d[i] = Math.floorDiv(m[i], MICROS_PER_DAY);
      d2[i] = Math.floorDiv(m2[i], MICROS_PER_DAY);
      t[i] = Math.floorMod(m[i], MICROS_PER_DAY) * 1000 + n[i];
      t2[i] = Math.floorMod(m2[i], MICROS_PER_DAY) * 1000 + n2[i];
    }
  }

  static LongVector load(long[] values, int i) {
    return LongVector.fromArray(LONGS, values, i);
  }

  static LongVector loadNano(short[] nanos, int i) {
    return (LongVector) ShortVector.fromArray(SHORTS, nanos, i)
        .convertShape(VectorOperators.S2L, LONGS, 0);
  }

  static void storeNano(LongVector nano, short[] nanos, int i) {
    ((ShortVector) nano.convertShape(VectorOperators.L2S, SHORTS, 0)).intoArray(nanos, i);
  }

  static void copyNano(short[] from, short[] to, int i) {
    ShortVector.fromArray(SHORTS, from, i).intoArray(to, i);
  }

  /** Negative in a lane outside {@code least} to {@code greatest}, which are under 2^63 apart. */
  static LongVector outside(LongVector v, long least, long greatest) {
    return v.sub(least).or(v.broadcast(greatest).sub(v));
  }

  /** Negative in a lane whose {@code sum} of {@code a} and {@code b} wrapped. */
  static LongVector wrapped(LongVector a, LongVector b, LongVector sum) {
    return a.lanewise(VectorOperators.XOR, sum).and(b.lanewise(VectorOperators.XOR, sum));
  }

  /**
   * {@code c}, below 2^32, in each lane, for a product written out. As in
   * {@link EpochUnits#mulHalves}, the shift shows C2 that the upper half is zero.
   */
  static LongVector half(long c) {
    return LongVector.broadcast(LONGS, c << 32).lanewise(VectorOperators.LSHR, 32);
  }

  static LongVector ofParts(LongVector micro, LongVector nano) {
    return micro.mul(1000).add(nano);
  }

  /** The microsecond of a count of nanoseconds: the division of milliseconds to seconds. */
  static LongVector microOf(LongVector nanos) {
    return EpochUnits.secondOfMillis(nanos);
  }

  /** What {@code micro} leaves of {@code nanos}, which its low 32 bits give. */
  static LongVector nanoOf(LongVector nanos, LongVector micro) {
    return nanos.sub(EpochUnits.mulHalves(micro.and(LOW32), 1000)).and(LOW32);
  }

  /** Whether {@code (a, b)} is before {@code (a2, b2)}, by the first word and then the second. */
  static VectorMask<Long> less(LongVector a, LongVector b, LongVector a2, LongVector b2) {
    return a.compare(VectorOperators.LT, a2)
        .or(a.compare(VectorOperators.EQ, a2).and(b.compare(VectorOperators.LT, b2)));
  }

  /**
   * As {@code less} with no mask: -1 in a lane that is before and 0 in the others. The second
   * words are from 0 to under 2^47. Their borrow makes an equal first word less by one.
   */
  static LongVector lessSign(LongVector a, LongVector b, LongVector a2, LongVector b2) {
    return sign(a, a2, a.sub(a2).add(b.sub(b2).lanewise(VectorOperators.ASHR, 63)));
  }

  static LongVector lessSign(LongVector a, LongVector a2) {
    return sign(a, a2, a.sub(a2));
  }

  /** The sign of {@code a - a2} where that did not wrap, and else which of them is negative. */
  private static LongVector sign(LongVector a, LongVector a2, LongVector difference) {
    LongVector differ = a.lanewise(VectorOperators.XOR, a2);
    return a.and(a2.not()).or(differ.not().and(difference))
        .lanewise(VectorOperators.ASHR, 63);
  }

  /** The bits of lanes that are -1 or 0. */
  static long bitsOf(LongVector sign) {
    return sign.and(BIT_OF_LANE).reduceLanes(VectorOperators.OR);
  }

  /** {@code yes} where {@code sign} is -1, and {@code no} where it is 0. */
  static LongVector choose(LongVector no, LongVector yes, LongVector sign) {
    return no.lanewise(VectorOperators.XOR,
        no.lanewise(VectorOperators.XOR, yes).and(sign));
  }
}

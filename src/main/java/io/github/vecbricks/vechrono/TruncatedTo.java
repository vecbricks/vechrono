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
import java.time.temporal.ChronoUnit;
import java.time.temporal.UnsupportedTemporalTypeException;
import java.util.Arrays;
import java.util.Objects;
import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorOperators;

/**
 * {@code truncatedTo} a unit of a day or less: a value less its rest, where the rest is the
 * remainder of the division by the unit of a number that is not negative and is short enough for a
 * double to hold it.
 *
 * <p>That number is the second, the microsecond or the nanosecond of the day ({@link ClockFields}),
 * or a second word of a value. Every unit up to a day goes into a day a whole number of times, so
 * the rest of the value of the day is the rest of the value.
 *
 * <p><b>Hours, half days and days, over arrays of seconds</b>, take one division and not two. Such
 * a unit is {@code m 2^k} seconds with {@code m} odd and {@code k} 4 or more, so the result is
 * {@code floorDiv(s >> k, m)} times the unit: an arithmetic shift rounds down, as the division
 * does. {@code s >> k} is under 2^51 either way for every second of an {@code Instant}, so {@link
 * ClockFields#quotient} is exact: its error is under {@code (|s >> k| + m/2) 2^-52 / m}, which is
 * under {@code 1/(2 m)}. Minutes, with a {@code k} of 2, are past that bound. The forms of one
 * vector do not choose between the two ways: a loop that met both arms left its vectors on the
 * heap.
 *
 * <p><b>The same with AVX2 instructions alone</b> ({@link Form#NARROW}). {@code s + 2^55} is from 0
 * to under 2^56, so a shift that brings in zeros does for {@code s >> k}, and leaves a number under
 * 2^52, which becomes a double by the bits of 2^52 set over it. What was added is taken away there,
 * with {@code (m - 1) / 2} in one exact subtraction. The quotient stays a double: its product with
 * {@code m} is a whole number under 2^51, so it is exact, and a shift to the left by {@code k}
 * makes the result of it.
 *
 * <p><b>The plain loops</b> ({@link Form#PLAIN}) are one for each unit, since C2 divides by a
 * multiplication only where it sees the divisor in the loop.
 *
 * <p><b>The rest.</b> With {@code r = u q + m} and {@code m} from 0 to {@code u - 1}, {@code (r -
 * (u - 1) / 2) / u} is {@code q} and at most {@code 1/2 - 1/(2 u)} either way, so its nearest whole
 * number is {@code q}. The subtraction is exact, and two roundings, of {@code 1 / u} and of the
 * product, leave an error of less than {@code q 2^-52}, which is under {@code 1/(2 u)} for every
 * {@code r} under 2^51. {@code q u} is at most {@code r}, so it and {@code r - q u} are exact.
 *
 * <p>The unit is a number of an array, so no method chooses between units for a vector. The types
 * over arrays choose once a call which of their two words need a loop.
 */
final class TruncatedTo {

  private static final boolean HALF_SHORT = Faults.is("truncatedTo.halfShort");

  private static final boolean NARROW_HALF_LOST = Faults.is("truncatedTo.narrowHalfLost");

  private static final boolean PLAIN_TRUNCATES = Faults.is("truncatedTo.plainTruncates");

  private static final boolean MINUTES_KEPT = Faults.is("truncatedTo.minutesKept");

  /** The greatest unit that keeps the seconds. */
  private static final ChronoUnit KEEPS_SECONDS =
      MINUTES_KEPT ? ChronoUnit.MINUTES : ChronoUnit.SECONDS;

  private static final long NANOS_PER_SECOND = 1_000_000_000;
  private static final long NANOS_PER_MICRO = 1000;

  /** The greatest unit there is a form for. */
  private static final int LAST = ChronoUnit.DAYS.ordinal();

  /**
   * A unit as a count of what a word counts, at least 1, with the two numbers that the division by
   * it takes: {@code (unit - 1) / 2} and {@code 1 / unit}.
   */
  private record Divisor(double unit, double half, double inverse) {
    static Divisor of(long unit) {
      return new Divisor(unit, (unit - 1) / 2.0 - (HALF_SHORT ? 1 : 0), 1.0 / unit);
    }
  }

  // The divisor of each unit, from NANOS to DAYS by their ordinals, for each word.
  private static final Divisor[] SECONDS = new Divisor[LAST + 1];
  private static final Divisor[] NANO_OF_SECOND = new Divisor[LAST + 1];
  private static final Divisor[] MICROS = new Divisor[LAST + 1];
  private static final Divisor[] NANO_OF_MICRO = new Divisor[LAST + 1];
  private static final Divisor[] ONE_LONG = new Divisor[LAST + 1];
  // The seconds of each unit as an odd number times a power of two, for the units over MINUTES.
  private static final int MINUTES = ChronoUnit.MINUTES.ordinal();
  private static final Divisor[] ODD = new Divisor[LAST + 1];
  private static final int[] TWOS = new int[LAST + 1];

  static {
    for (int i = 0; i <= LAST; i++) {
      long nanos = ChronoUnit.values()[i].getDuration().toNanos();
      // A word that the unit is finer than keeps all of it: the divisor is 1. A word that the unit
      // covers loses all of it: the divisor is its bound.
      SECONDS[i] = Divisor.of(Math.max(1, nanos / NANOS_PER_SECOND));
      NANO_OF_SECOND[i] = Divisor.of(Math.min(NANOS_PER_SECOND, nanos));
      MICROS[i] = Divisor.of(Math.max(1, nanos / NANOS_PER_MICRO));
      NANO_OF_MICRO[i] = Divisor.of(Math.min(NANOS_PER_MICRO, nanos));
      ONE_LONG[i] = Divisor.of(nanos);
      long seconds = (long) SECONDS[i].unit;
      TWOS[i] = Long.numberOfTrailingZeros(seconds);
      ODD[i] = Divisor.of(seconds >> TWOS[i]);
    }
  }

  /** 1.5 * 2^52, as in {@link ClockFields}. */
  private static final double SHIFT = 0x1.8p52;
  private static final long SHIFT_BITS = Double.doubleToRawLongBits(SHIFT);

  /** Over the seconds of every {@code Instant} and {@code LocalDateTime}, either way. */
  private static final long SECOND_BIAS = 1L << 55;
  /** 2^52. Set over a whole number from 0 to under 2^52, its bits make the double of the sum. */
  private static final double WHOLE = 0x1p52;
  private static final long WHOLE_BITS = Double.doubleToRawLongBits(WHOLE);

  private TruncatedTo() {}

  static LongVector second(LongVector second, ChronoUnit unit) {
    Divisor d = SECONDS[index(unit)];
    return second.sub(rest(ClockFields.secondOfDay(second), d));
  }

  /** As {@link #second} for a unit over {@code MINUTES}, by one division. */
  private static LongVector wholeUnits(LongVector second, int unit) {
    Divisor odd = ODD[unit];
    LongVector high = second.lanewise(VectorOperators.ASHR, TWOS[unit]);
    return ClockFields.quotient(high, odd.half, odd.inverse).mul((long) SECONDS[unit].unit);
  }

  /** As {@link #wholeUnits}, with no product of longs and no shift that keeps the sign. */
  private static LongVector wholeUnitsNarrow(LongVector second, int unit) {
    Divisor odd = ODD[unit];
    int twos = TWOS[unit];
    double away = WHOLE + (SECOND_BIAS >> twos) + (NARROW_HALF_LOST ? 0 : odd.half);
    DoubleVector less = second.add(SECOND_BIAS).lanewise(VectorOperators.LSHR, twos)
        .or(WHOLE_BITS).reinterpretAsDoubles().sub(away);
    DoubleVector quotient = less.mul(odd.inverse).add(SHIFT).sub(SHIFT);
    return quotient.mul(odd.unit).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS)
        .lanewise(VectorOperators.LSHL, twos);
  }

  static LongVector nanoOfSecond(LongVector nano, ChronoUnit unit) {
    return nano.sub(rest(nano, NANO_OF_SECOND[index(unit)]));
  }

  static LongVector micro(LongVector micro, ChronoUnit unit) {
    Divisor d = MICROS[index(unit)];
    return micro.sub(rest(ClockFields.microOfDay(micro), d));
  }

  static LongVector nanoOfMicro(LongVector nano, ChronoUnit unit) {
    return nano.sub(rest(nano, NANO_OF_MICRO[index(unit)]));
  }

  static LongVector oneLong(LongVector nano, ChronoUnit unit) {
    Divisor d = ONE_LONG[index(unit)];
    return nano.sub(rest(ClockFields.nanoOfDay(nano), d));
  }

  // ---------------------------------------------------------------------------------------------
  // The arrays of a type

  /**
   * Whether a call over {@code length} rows has words to make.
   *
   * @return false for a unit that {@code java.time} refuses and no valid row, which refuses nothing
   * @throws UnsupportedTemporalTypeException for such a unit and a valid row
   */
  static boolean rows(ChronoUnit unit, int length, long[] valid) {
    Objects.requireNonNull(unit, "unit");
    if (unit.ordinal() <= LAST) {
      return true;
    }
    for (int i = 0; i < length; i++) {
      if (Rows.isValid(valid, i)) {
        // The message is java.time's, which says the same for every value.
        try {
          Instant.EPOCH.truncatedTo(unit);
        } catch (UnsupportedTemporalTypeException e) {
          throw new UnsupportedTemporalTypeException(
              "row " + i + ", " + unit + ": " + e.getMessage(), e);
        }
      }
    }
    return false;
  }

  /**
   * Truncates the two words of every row, for a unit that {@link #rows} takes. A result may be the
   * array of the same word.
   */
  static void words(
      ChronoUnit unit, long[] second, long[] nano, long[] toSecond, long[] toNano) {
    words(unit, second, nano, toSecond, toNano, chosen(unit));
  }

  /**
   * The form of the loops for a unit. One below a second divides the nanoseconds, by vectors that
   * AVX2 has every instruction for, and no result says that a plain loop is faster there.
   */
  static Form chosen(ChronoUnit unit) {
    return unit != null && unit.compareTo(ChronoUnit.SECONDS) < 0 ? Form.WIDE : Form.CHOSEN;
  }

  /**
   * As the other, by the loops of {@code form}. {@link Form#NARROW} has one of its own for the
   * seconds of an hour or more, and takes those of {@link Form#WIDE} for the rest.
   */
  static void words(ChronoUnit unit, long[] second, long[] nano, long[] toSecond, long[] toNano,
      Form form) {
    if (unit.compareTo(KEEPS_SECONDS) <= 0) {
      System.arraycopy(second, 0, toSecond, 0, second.length);
    } else if (form == Form.PLAIN) {
      plainSeconds(unit, second, toSecond);
    } else if (unit.ordinal() > MINUTES) {
      hours(unit.ordinal(), second, toSecond, form);
    } else {
      seconds(unit, second, toSecond);
    }
    // A unit of a second or more leaves no nanoseconds.
    if (unit.compareTo(ChronoUnit.SECONDS) >= 0) {
      Arrays.fill(toNano, 0);
    } else if (form == Form.PLAIN) {
      plainNanos(unit, nano, toNano);
    } else {
      nanos(unit, nano, toNano);
    }
  }

  // A method for each loop: C2 takes a NotInlined loop into the graph of a method that calls it
  // itself, and two loops in one graph can pass its limit, which leaves vectors on the heap.

  /** The one place that runs the loop of the seconds. */
  private static void seconds(ChronoUnit unit, long[] second, long[] to) {
    Rows.Workspace w = Rows.workspace();
    w.start(second, null, null, to, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.seconds(w.words[0], unit, w.words[3], w.end);
    }
  }

  /** The one place that runs the loop of the seconds for an hour or more. */
  private static void hours(int unit, long[] second, long[] to, Form form) {
    Rows.Workspace w = Rows.workspace();
    w.start(second, null, null, to, null);
    for (boolean more = true; more; more = w.again()) {
      if (form == Form.NARROW) {
        Loops.hoursNarrow(w.words[0], unit, w.words[3], w.end);
      } else {
        Loops.hours(w.words[0], unit, w.words[3], w.end);
      }
    }
  }

  /** The one place that runs the loop of the nanoseconds. */
  private static void nanos(ChronoUnit unit, long[] nano, long[] to) {
    Rows.Workspace w = Rows.workspace();
    w.start(nano, null, null, to, null);
    for (boolean more = true; more; more = w.again()) {
      Loops.nanos(w.words[0], unit, w.words[3], w.end);
    }
  }

  /** Truncates the seconds with no vectors, to a unit over {@code SECONDS}. */
  private static void plainSeconds(ChronoUnit unit, long[] second, long[] to) {
    switch (unit) {
      case MINUTES -> Plain.minutes(second, to);
      case HOURS -> Plain.hours(second, to);
      case HALF_DAYS -> Plain.halfDays(second, to);
      case DAYS -> Plain.days(second, to);
      default -> throw new AssertionError(unit);
    }
  }

  /** Truncates the nanoseconds of the second with no vectors, to a unit under {@code SECONDS}. */
  private static void plainNanos(ChronoUnit unit, long[] nano, long[] to) {
    switch (unit) {
      case NANOS -> System.arraycopy(nano, 0, to, 0, nano.length);
      case MICROS -> Plain.micros(nano, to);
      case MILLIS -> Plain.millis(nano, to);
      default -> throw new AssertionError(unit);
    }
  }

  /**
   * The loops with no vectors, one for each unit, over every row. They have no branch a row, which
   * {@code Math.floorMod} has for the sign.
   */
  @SuppressWarnings("serial")
  private static final class Plain extends NotInlined {

    static void minutes(long[] second, long[] to) {
      for (int i = 0; i < second.length; i++) {
        to[i] = less(second[i], second[i] % 60, 60);
      }
    }

    static void hours(long[] second, long[] to) {
      for (int i = 0; i < second.length; i++) {
        to[i] = less(second[i], second[i] % 3600, 3600);
      }
    }

    static void halfDays(long[] second, long[] to) {
      for (int i = 0; i < second.length; i++) {
        to[i] = less(second[i], second[i] % 43_200, 43_200);
      }
    }

    static void days(long[] second, long[] to) {
      for (int i = 0; i < second.length; i++) {
        to[i] = less(second[i], second[i] % 86_400, 86_400);
      }
    }

    /** {@code s} less its rest, where {@code %} gives a rest below zero for one below zero. */
    private static long less(long s, long rest, long unit) {
      return s - rest - (PLAIN_TRUNCATES ? 0 : unit & rest >> 63);
    }

    // A nanosecond of the second is never below zero.

    static void micros(long[] nano, long[] to) {
      for (int i = 0; i < nano.length; i++) {
        to[i] = nano[i] - nano[i] % 1000;
      }
    }

    static void millis(long[] nano, long[] to) {
      for (int i = 0; i < nano.length; i++) {
        to[i] = nano[i] - nano[i] % 1_000_000;
      }
    }
  }

  /** The loops over whole vectors, one for each word. */
  @SuppressWarnings("serial")
  private static final class Loops extends NotInlined {

    static void seconds(long[] second, ChronoUnit unit, long[] to, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.truncatedTo(LongVector.fromArray(Rows.SPECIES, second, i), unit).intoArray(to, i);
      }
    }

    static void hours(long[] second, int unit, long[] to, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        wholeUnits(LongVector.fromArray(Rows.SPECIES, second, i), unit).intoArray(to, i);
      }
    }

    static void hoursNarrow(long[] second, int unit, long[] to, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        wholeUnitsNarrow(LongVector.fromArray(Rows.SPECIES, second, i), unit).intoArray(to, i);
      }
    }

    static void nanos(long[] nano, ChronoUnit unit, long[] to, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        VChrono.truncatedToNano(LongVector.fromArray(Rows.SPECIES, nano, i), unit)
            .intoArray(to, i);
      }
    }
  }

  // ---------------------------------------------------------------------------------------------
  // The forms of one vector

  /** The place of a unit that a value can be truncated to. */
  private static int index(ChronoUnit unit) {
    Objects.requireNonNull(unit, "unit");
    int i = unit.ordinal();
    if (i > LAST) {
      throw new UnsupportedTemporalTypeException("cannot truncate to " + unit);
    }
    return i;
  }

  /** {@code r % unit} for {@code r} from 0 to under 2^51. */
  private static LongVector rest(LongVector r, Divisor d) {
    DoubleVector v = r.add(SHIFT_BITS).reinterpretAsDoubles().sub(SHIFT);
    DoubleVector q = v.sub(d.half).mul(d.inverse).add(SHIFT).sub(SHIFT);
    return v.sub(q.mul(d.unit)).add(SHIFT).reinterpretAsLongs().sub(SHIFT_BITS);
  }
}

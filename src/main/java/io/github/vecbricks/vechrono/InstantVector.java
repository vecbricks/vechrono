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
import java.time.ZoneId;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import jdk.incubator.vector.LongVector;

/**
 * An array of {@code Instant}s: the seconds since the epoch and the nanosecond of the second of
 * each row, and a bitmap of the rows that are valid. A method does to each valid row what the
 * {@code Instant} method of its name does.
 *
 * <p>Each method has a form that makes its result and one that writes it into its last argument,
 * which must have as many rows and may be the receiver: another length throws {@code
 * IllegalArgumentException}. Where one array holds two different words of a call, the result is
 * unspecified. After warm-up this form allocates nothing, but for the bitmap that a result without
 * one needs once, what a call in another zone than the last looks up, and what {@code ZoneRules}
 * makes for a zone that {@link ZoneData#served} says is not served.
 *
 * <p>A bitmap has a bit a row, the lowest bit of the first {@code long} first; null means that
 * every row is valid. A row of a result is valid where it is in each input. The words of a row that
 * is not valid are unspecified, and such a row never makes a call throw.
 *
 * <p>A call throws what the {@code Instant} method throws for the first valid row it throws for:
 * {@code DateTimeException} past {@code Instant.MIN} or {@code Instant.MAX}, and {@code
 * ArithmeticException} where a long overflows. The arrays of the result are then unspecified.
 *
 * <p>An object is as safe to share between threads as its arrays are.
 */
public final class InstantVector {

  private static final long NANOS_PER_SECOND = 1_000_000_000;
  private static final long MIN_SECOND = Instant.MIN.getEpochSecond();
  private static final long MAX_SECOND = Instant.MAX.getEpochSecond();

  /** More seconds than a long of nanoseconds holds, either way, with one carried. */
  private static final long MOST_SECONDS_OF_NANOS = Long.MAX_VALUE / 1_000_000_000 + 2;

  private final long[] second;
  private final long[] nano;

  /** Null until the object has a row that is not valid, unless it was made over a bitmap. */
  private long[] valid;

  private InstantVector(long[] second, long[] nano, long[] valid) {
    this.second = second;
    this.nano = nano;
    this.valid = valid;
  }

  InstantVector(int length) {
    this(new long[length], new long[length], null);
  }

  // ---------------------------------------------------------------------------------------------
  // Making one

  /** {@code Instant.ofEpochSecond(epochSecond, nanoAdjustment)} for each row. */
  public static InstantVector ofEpochSecond(long[] epochSecond, long[] nanoAdjustment) {
    return ofEpochSecond(epochSecond, nanoAdjustment, (long[]) null);
  }

  /** As {@link #ofEpochSecond(long[], long[])}, into {@code result}. */
  public static InstantVector ofEpochSecond(
      long[] epochSecond, long[] nanoAdjustment, InstantVector result) {
    return ofEpochSecond(epochSecond, nanoAdjustment, null, result);
  }

  /** As {@link #ofEpochSecond(long[], long[])}, where {@code valid} is the bitmap of both. */
  public static InstantVector ofEpochSecond(
      long[] epochSecond, long[] nanoAdjustment, long[] valid) {
    return ofEpochSecond(
        epochSecond, nanoAdjustment, valid, new InstantVector(epochSecond.length));
  }

  /** As {@link #ofEpochSecond(long[], long[], long[])}, into {@code result}. */
  public static InstantVector ofEpochSecond(
      long[] epochSecond, long[] nanoAdjustment, long[] valid, InstantVector result) {
    int length = epochSecond.length;
    Rows.requireLength("nanoAdjustment", nanoAdjustment.length, length);
    Rows.requireValid(valid, length);
    Rows.requireLength("result", result.length(), length);
    Rows.Workspace w = Rows.workspace();
    if (nearAnEnd(epochSecond, valid, null, w)) {
      Rows.check(length, valid, null, i -> epochSecond[i] + " s and " + nanoAdjustment[i] + " ns",
          i -> Instant.ofEpochSecond(epochSecond[i], nanoAdjustment[i]));
    }
    w.start(epochSecond, nanoAdjustment, null, result.second, result.nano);
    for (boolean more = true; more; more = w.again()) {
      Loops.split(w.words[0], w.words[1], w.words[3], w.words[4], w.end);
    }
    result.valid = Rows.and(valid, null, result.valid, length);
    return result;
  }

  /**
   * An object over the arrays themselves, with no copy: what is written to one is seen in the
   * other.
   *
   * @throws java.time.DateTimeException if a nanosecond is not from 0 to 999,999,999, or the
   *     seconds are past {@code Instant.MIN} or {@code Instant.MAX}. Whoever writes to the arrays
   *     later keeps to that: past it, the results are unspecified
   */
  public static InstantVector wrap(long[] epochSecond, long[] nano) {
    return wrap(epochSecond, nano, null);
  }

  /** As {@link #wrap(long[], long[])}, where {@code valid} is the bitmap of both. */
  public static InstantVector wrap(long[] epochSecond, long[] nano, long[] valid) {
    int length = epochSecond.length;
    Rows.requireLength("nano", nano.length, length);
    Rows.requireValid(valid, length);
    Rows.Workspace w = Rows.workspace();
    Rows.range(epochSecond, valid, null, w);
    boolean outside = w.least < MIN_SECOND || w.greatest > MAX_SECOND;
    Rows.range(nano, valid, null, w);
    if (outside || w.least < 0 || w.greatest > 999_999_999) {
      Rows.check(length, valid, null, i -> epochSecond[i] + " s and " + nano[i] + " ns", i -> {
        ChronoField.NANO_OF_SECOND.checkValidValue(nano[i]);
        Instant.ofEpochSecond(epochSecond[i]);
      });
    }
    return new InstantVector(epochSecond, nano, valid);
  }

  // ---------------------------------------------------------------------------------------------
  // The rows

  /** The number of rows. */
  public int length() {
    return second.length;
  }

  /** {@code Instant.getEpochSecond()} of each row, in a new array. */
  public long[] getEpochSecond() {
    return second.clone();
  }

  /** As {@link #getEpochSecond()}, into {@code result}. */
  public long[] getEpochSecond(long[] result) {
    return Rows.copy(second, result);
  }

  /** {@code Instant.getNano()} of each row, in a new array. */
  public long[] getNano() {
    return nano.clone();
  }

  /** As {@link #getNano()}, into {@code result}. */
  public long[] getNano(long[] result) {
    return Rows.copy(nano, result);
  }

  /** Makes the valid rows those of {@code from}. */
  void setValid(long[] from) {
    valid = Rows.and(from, null, valid, length());
  }

  /** The array of the seconds itself, not a copy. */
  public long[] secondArray() {
    return second;
  }

  /** The array of the nanoseconds itself, not a copy. */
  public long[] nanoArray() {
    return nano;
  }

  /** The bitmap itself, not a copy, or null when the object has none and every row is valid. */
  public long[] validArray() {
    return valid;
  }

  // ---------------------------------------------------------------------------------------------
  // The sums

  /** {@code Instant.plusSeconds(secondsToAdd)} of each row. */
  public InstantVector plusSeconds(long secondsToAdd) {
    return plusSeconds(secondsToAdd, sameLength());
  }

  /** As {@link #plusSeconds(long)}, into {@code result}. */
  public InstantVector plusSeconds(long secondsToAdd, InstantVector result) {
    Rows.requireLength("result", result.length(), length());
    if (leaves(secondsToAdd, 0)) {
      check(null, i -> secondsToAdd + " s", i -> instant(i).plusSeconds(secondsToAdd));
    }
    return plus(secondsToAdd, 0, result);
  }

  /** {@code Instant.plusSeconds(secondsToAdd[row])} of each row. */
  public InstantVector plusSeconds(long[] secondsToAdd) {
    return plusSeconds(secondsToAdd, null, sameLength());
  }

  /** As {@link #plusSeconds(long[])}, into {@code result}. */
  public InstantVector plusSeconds(long[] secondsToAdd, InstantVector result) {
    return plusSeconds(secondsToAdd, null, result);
  }

  /** As {@link #plusSeconds(long[])}, where {@code valid} is the bitmap of {@code secondsToAdd}. */
  public InstantVector plusSeconds(long[] secondsToAdd, long[] valid) {
    return plusSeconds(secondsToAdd, valid, sameLength());
  }

  /** As {@link #plusSeconds(long[], long[])}, into {@code result}. */
  public InstantVector plusSeconds(long[] secondsToAdd, long[] valid, InstantVector result) {
    require(secondsToAdd, valid, result);
    Rows.Workspace w = Rows.workspace();
    Rows.range(second, this.valid, valid, w);
    long least = MIN_SECOND - w.least;
    long greatest = MAX_SECOND - w.greatest;
    Rows.range(secondsToAdd, this.valid, valid, w);
    if (w.least < least || w.greatest > greatest) {
      check(valid, i -> secondsToAdd[i] + " s", i -> instant(i).plusSeconds(secondsToAdd[i]));
    }
    w.start(second, nano, secondsToAdd, result.second, result.nano);
    for (boolean more = true; more; more = w.again()) {
      Loops.addSeconds(w.words[0], w.words[1], w.words[2], w.words[3], w.words[4], w.end);
    }
    result.valid = Rows.and(this.valid, valid, result.valid, length());
    return result;
  }

  /** {@code Instant.plusNanos(nanosToAdd)} of each row. */
  public InstantVector plusNanos(long nanosToAdd) {
    return plusNanos(nanosToAdd, sameLength());
  }

  /** As {@link #plusNanos(long)}, into {@code result}. */
  public InstantVector plusNanos(long nanosToAdd, InstantVector result) {
    Rows.requireLength("result", result.length(), length());
    long seconds = Math.floorDiv(nanosToAdd, NANOS_PER_SECOND);
    long nanos = Math.floorMod(nanosToAdd, NANOS_PER_SECOND);
    if (leaves(seconds, nanos)) {
      check(null, i -> nanosToAdd + " ns", i -> instant(i).plusNanos(nanosToAdd));
    }
    return plus(seconds, nanos, result);
  }

  /** {@code Instant.plusNanos(nanosToAdd[row])} of each row. */
  public InstantVector plusNanos(long[] nanosToAdd) {
    return plusNanos(nanosToAdd, null, sameLength());
  }

  /** As {@link #plusNanos(long[])}, into {@code result}. */
  public InstantVector plusNanos(long[] nanosToAdd, InstantVector result) {
    return plusNanos(nanosToAdd, null, result);
  }

  /** As {@link #plusNanos(long[])}, where {@code valid} is the bitmap of {@code nanosToAdd}. */
  public InstantVector plusNanos(long[] nanosToAdd, long[] valid) {
    return plusNanos(nanosToAdd, valid, sameLength());
  }

  /** As {@link #plusNanos(long[], long[])}, into {@code result}. */
  public InstantVector plusNanos(long[] nanosToAdd, long[] valid, InstantVector result) {
    require(nanosToAdd, valid, result);
    Rows.Workspace w = Rows.workspace();
    if (nearAnEnd(second, this.valid, valid, w)) {
      check(valid, i -> nanosToAdd[i] + " ns", i -> instant(i).plusNanos(nanosToAdd[i]));
    }
    w.start(second, nano, nanosToAdd, result.second, result.nano);
    for (boolean more = true; more; more = w.again()) {
      Loops.addNanos(w.words[0], w.words[1], w.words[2], w.words[3], w.words[4], w.end);
    }
    result.valid = Rows.and(this.valid, valid, result.valid, length());
    return result;
  }

  /** Whether one delta of two words could take a valid row past an end. */
  private boolean leaves(long deltaSecond, long deltaNano) {
    Rows.Workspace w = Rows.workspace();
    Rows.range(second, valid, null, w);
    // The nanoseconds may carry one second more.
    long carry = deltaNano == 0 ? 0 : 1;
    return deltaSecond < MIN_SECOND - w.least || deltaSecond > MAX_SECOND - w.greatest - carry;
  }

  /** Adds one delta of two words to every row. */
  private InstantVector plus(long deltaSecond, long deltaNano, InstantVector result) {
    Rows.Workspace w = Rows.workspace();
    w.start(second, nano, null, result.second, result.nano);
    for (boolean more = true; more; more = w.again()) {
      Loops.add(w.words[0], w.words[1], deltaSecond, deltaNano, w.words[3], w.words[4], w.end);
    }
    result.valid = Rows.and(valid, null, result.valid, length());
    return result;
  }

  // ---------------------------------------------------------------------------------------------
  // Truncating

  /**
   * {@code Instant.truncatedTo(unit)} of each row, for a unit from {@code NANOS} to {@code DAYS}.
   *
   * @throws java.time.temporal.UnsupportedTemporalTypeException for another unit, if a row is valid
   */
  public InstantVector truncatedTo(ChronoUnit unit) {
    return truncatedTo(unit, sameLength());
  }

  /** As {@link #truncatedTo(ChronoUnit)}, into {@code result}. */
  public InstantVector truncatedTo(ChronoUnit unit, InstantVector result) {
    Rows.requireLength("result", result.length(), length());
    if (TruncatedTo.rows(unit, length(), valid)) {
      TruncatedTo.words(unit, second, nano, result.second, result.nano);
    }
    result.setValid(valid);
    return result;
  }

  // ---------------------------------------------------------------------------------------------
  // In a zone

  /** {@code Instant.atZone(zone)} of each row. */
  public ZonedDateTimeVector atZone(ZoneId zone) {
    return atZone(zone, new ZonedDateTimeVector(length()));
  }

  /** As {@link #atZone(ZoneId)}, into {@code result}, which takes the zone too. */
  public ZonedDateTimeVector atZone(ZoneId zone, ZonedDateTimeVector result) {
    return result.set(this, zone, zone.getRules());
  }

  // ---------------------------------------------------------------------------------------------
  // The loops

  /** The loops over whole vectors, up to the row end. Each reads its rows before it writes them. */
  @SuppressWarnings("serial")
  private static final class Loops extends NotInlined {

    static void add(long[] second, long[] nano, long deltaSecond, long deltaNano,
        long[] toSecond, long[] toNano, int end) {
      LongVector d = LongVector.broadcast(Rows.SPECIES, deltaSecond);
      LongVector dn = LongVector.broadcast(Rows.SPECIES, deltaNano);
      for (int i = 0; i < end; i += Rows.LANES) {
        LongVector n = LongVector.fromArray(Rows.SPECIES, nano, i);
        LongVector sum = VChrono.plusNanos(LongVector.fromArray(Rows.SPECIES, second, i), n, d, dn);
        LongVector sumNano = VChrono.plusNanosNano(n, dn);
        sum.intoArray(toSecond, i);
        sumNano.intoArray(toNano, i);
      }
    }

    static void addSeconds(long[] second, long[] nano, long[] delta,
        long[] toSecond, long[] toNano, int end) {
      LongVector zero = LongVector.zero(Rows.SPECIES);
      for (int i = 0; i < end; i += Rows.LANES) {
        LongVector n = LongVector.fromArray(Rows.SPECIES, nano, i);
        LongVector sum = VChrono.plusNanos(LongVector.fromArray(Rows.SPECIES, second, i), n,
            LongVector.fromArray(Rows.SPECIES, delta, i), zero);
        sum.intoArray(toSecond, i);
        n.intoArray(toNano, i);
      }
    }

    static void addNanos(long[] second, long[] nano, long[] delta,
        long[] toSecond, long[] toNano, int end) {
      // Not by VChrono.plusNanos and plusNanosNano, which each work out the carry. With both of
      // them and the split, C2 reaches its limit on the size of a graph and puts vectors on the
      // heap.
      for (int i = 0; i < end; i += Rows.LANES) {
        LongVector nanos = LongVector.fromArray(Rows.SPECIES, delta, i);
        LongVector d = VChrono.splitNanos(nanos);
        LongVector over = PlusNanos.overUnit(LongVector.fromArray(Rows.SPECIES, nano, i),
            VChrono.splitNanosNano(nanos, d), NANOS_PER_SECOND);
        LongVector borrow = PlusNanos.borrow(over);
        LongVector sum =
            PlusNanos.first(LongVector.fromArray(Rows.SPECIES, second, i), d, borrow);
        LongVector sumNano = over.add(borrow.and(NANOS_PER_SECOND));
        sum.intoArray(toSecond, i);
        sumNano.intoArray(toNano, i);
      }
    }

    static void split(
        long[] second, long[] adjustment, long[] toSecond, long[] toNano, int end) {
      for (int i = 0; i < end; i += Rows.LANES) {
        LongVector nanos = LongVector.fromArray(Rows.SPECIES, adjustment, i);
        LongVector d = VChrono.splitNanos(nanos);
        LongVector sum = LongVector.fromArray(Rows.SPECIES, second, i).add(d);
        LongVector nano = VChrono.splitNanosNano(nanos, d);
        sum.intoArray(toSecond, i);
        nano.intoArray(toNano, i);
      }
    }
  }

  // ---------------------------------------------------------------------------------------------
  // The checks

  /** Whether a long of nanoseconds could take a second of a valid row past an end. */
  private static boolean nearAnEnd(long[] second, long[] a, long[] b, Rows.Workspace w) {
    Rows.range(second, a, b, w);
    return w.least < MIN_SECOND + MOST_SECONDS_OF_NANOS
        || w.greatest > MAX_SECOND - MOST_SECONDS_OF_NANOS;
  }

  private void check(long[] deltaValid, IntFunction<String> delta, IntConsumer scalar) {
    Rows.check(length(), valid, deltaValid,
        i -> second[i] + " s and " + nano[i] + " ns, plus " + delta.apply(i), scalar);
  }

  private void require(long[] delta, long[] deltaValid, InstantVector result) {
    Rows.requireLength("the delta", delta.length, length());
    Rows.requireValid(deltaValid, length());
    Rows.requireLength("result", result.length(), length());
  }

  private Instant instant(int row) {
    return Instant.ofEpochSecond(second[row], nano[row]);
  }

  private InstantVector sameLength() {
    return new InstantVector(length());
  }
}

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
import java.time.temporal.ChronoField;
import jdk.incubator.vector.LongVector;

/**
 * An array of {@code Instant}s: the seconds since the epoch and the nanosecond of the second of
 * each row, and a bitmap of the rows that are valid. A method does to each valid row what the
 * {@code Instant} method of its name does.
 *
 * <p>Each method has a form that makes its result and one that writes it into its last argument,
 * which must have as many rows and may be the receiver. After warm-up the second allocates nothing,
 * but for the bitmap that a result without one needs once.
 *
 * <p>A bitmap has a bit a row, the lowest bit of the first {@code long} first; null means that
 * every row is valid. A row of a result is valid where it is in each input. The words of a row that
 * is not valid are unspecified, and such a row never makes a call throw.
 *
 * <p>A call throws what the {@code Instant} method throws for the first valid row it throws for:
 * {@code DateTimeException} past {@code Instant.MIN} or {@code Instant.MAX}, and {@code
 * ArithmeticException} where a long overflows. The arrays of the result are then as they were.
 *
 * <p>An object is as safe to share between threads as its arrays are.
 */
public final class InstantVector {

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

  private InstantVector(int length) {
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
      split(w.words[0], w.words[1], w.words[3], w.words[4], w.end);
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
    return copy(second, result);
  }

  /** {@code Instant.getNano()} of each row, in a new array. */
  public long[] getNano() {
    return nano.clone();
  }

  /** As {@link #getNano()}, into {@code result}. */
  public long[] getNano(long[] result) {
    return copy(nano, result);
  }

  private static long[] copy(long[] word, long[] result) {
    Rows.requireLength("result", result.length, word.length);
    System.arraycopy(word, 0, result, 0, word.length);
    return result;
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
  // The loop over whole vectors, up to the row end. It reads its rows before it writes them.

  private static void split(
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

  // ---------------------------------------------------------------------------------------------
  // The checks

  /** Whether a long of nanoseconds could take a second of a valid row past an end. */
  private static boolean nearAnEnd(long[] second, long[] a, long[] b, Rows.Workspace w) {
    Rows.range(second, a, b, w);
    return w.least < MIN_SECOND + MOST_SECONDS_OF_NANOS
        || w.greatest > MAX_SECOND - MOST_SECONDS_OF_NANOS;
  }
}

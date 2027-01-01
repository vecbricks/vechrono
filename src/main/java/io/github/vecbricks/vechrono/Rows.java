/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.DateTimeException;
import java.util.Arrays;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

/**
 * What the types over arrays share: the bitmap of the valid rows, the range of a word over them,
 * the exception of a row, and the rows after the last whole vector.
 *
 * <p>Nothing here makes a mask, since on x86 C2 puts a mask of two lanes on the heap. A bit of the
 * bitmap goes to the sign of its lane instead.
 */
final class Rows {

  private static final boolean INVALID_IN_RANGE = Faults.is("rows.invalidInRange");
  private static final boolean TAIL_BITS_KEPT = Faults.is("rows.tailBitsKept");
  private static final boolean UNCHECKED = Faults.is("rows.unchecked");

  static final VectorSpecies<Long> SPECIES = LongVector.SPECIES_PREFERRED;
  static final int LANES = SPECIES.length();

  /** Shifts the bit of each lane, the lowest for the first, to the sign. */
  private static final long[] TO_SIGN = new long[LANES];

  static {
    Arrays.setAll(TO_SIGN, lane -> 63 - lane);
  }

  private static final ThreadLocal<Workspace> WORKSPACES = ThreadLocal.withInitial(Workspace::new);

  private Rows() {}

  /** What a call would allocate otherwise, one for each thread. */
  static final class Workspace {

    /** The least and the greatest value that {@link #range} found; crossed if no row is valid. */
    long least;
    long greatest;

    /** Buffers of one vector: three words in and two out, or four in and one out. */
    private final long[][] buffers = new long[5][LANES];

    /** How the call finds the offsets of a zone, if it needs any. */
    final ZoneOffsets offsets = new ZoneOffsets();

    /** How it finds the instants of local times. */
    final ZoneInstants instants = new ZoneInstants();

    /** The arrays of a call, and what its loop is to run over: they, up to a row, or buffers. */
    final long[][] arrays = new long[5][];
    final long[][] words = new long[5][];
    int end;
    private int length;
    /** Whether the last array is a fourth word in, and not a second one out. */
    private boolean fourIn;

    /** A loop of whole vectors over one to three words in and one or two out, the rest null. */
    void start(long[] a, long[] b, long[] c, long[] first, long[] second) {
      start(a, b, c, first, second, a.length);
    }

    /** As the other, over the first {@code rows} rows of arrays that may be longer. */
    void start(long[] a, long[] b, long[] c, long[] first, long[] second, int rows) {
      length = rows;
      fourIn = false;
      arrays[0] = a;
      arrays[1] = b;
      arrays[2] = c;
      arrays[3] = first;
      arrays[4] = second;
      System.arraycopy(arrays, 0, words, 0, 5);
      end = SPECIES.loopBound(rows);
    }

    /** A loop over four words in, of which the last is in {@code words[4]}, and one out. */
    void startOfFour(long[] a, long[] b, long[] c, long[] d, long[] to) {
      start(a, b, c, to, d, a.length);
      fourIn = true;
    }

    /**
     * Whether the loop is to run once more, over the rows after the last whole vector, which are
     * then in the buffers. After that run it copies them to the result.
     *
     * <p>So a method has its loop in one place: C2 inlines two copies only in part, and the rest
     * puts vectors on the heap. It also makes two of the first block of a loop, which is the whole
     * body of a {@code do}, so the callers ask at the head of a {@code for}.
     */
    boolean again() {
      int from = SPECIES.loopBound(length);
      boolean first = words[0] != buffers[0];
      if (first && from < length) {
        for (int i = 0; i < 3; i++) {
          if (arrays[i] != null) {
            // The lanes past the last row keep what they hold.
            System.arraycopy(arrays[i], from, buffers[i], 0, length - from);
          }
        }
        if (fourIn) {
          System.arraycopy(arrays[4], from, buffers[4], 0, length - from);
        }
        System.arraycopy(buffers, 0, words, 0, 5);
        end = LANES;
        return true;
      }
      if (!first) {
        System.arraycopy(buffers[3], 0, arrays[3], from, length - from);
        if (arrays[4] != null && !fourIn) {
          System.arraycopy(buffers[4], 0, arrays[4], from, length - from);
        }
      }
      // The thread is not to keep the arrays of a caller alive.
      Arrays.fill(arrays, null);
      Arrays.fill(words, null);
      return false;
    }
  }

  static Workspace workspace() {
    return WORKSPACES.get();
  }

  // ---------------------------------------------------------------------------------------------
  // The bitmap

  static int words(int length) {
    return (length + 63) >>> 6;
  }

  static boolean isValid(long[] valid, int row) {
    return valid == null || (valid[row >>> 6] >>> row & 1) != 0;
  }

  static void requireValid(long[] valid, int length) {
    if (valid != null && valid.length < words(length)) {
      throw new IllegalArgumentException("a bitmap of " + valid.length + " longs for " + length
          + " rows, which need " + words(length));
    }
  }

  static void requireLength(String name, int got, int length) {
    if (got != length) {
      throw new IllegalArgumentException(name + " has " + got + " rows, not " + length);
    }
  }

  static long[] copy(long[] word, long[] result) {
    requireLength("result", result.length, word.length);
    System.arraycopy(word, 0, result, 0, word.length);
    return result;
  }

  /**
   * The bitmap of a result: its own array {@code to}, or a new one if it has none and needs one,
   * with the rows that both inputs have. A null input has every row.
   */
  static long[] and(long[] a, long[] b, long[] to, int length) {
    if (a == null && b == null && to == null) {
      return null;
    }
    int words = words(length);
    long[] result = to == null ? new long[words] : to;
    for (int i = 0; i < words; i++) {
      result[i] = (a == null ? -1 : a[i]) & (b == null ? -1 : b[i]);
    }
    if ((length & 63) != 0 && !TAIL_BITS_KEPT) {
      result[words - 1] &= (1L << length) - 1;
    }
    if (!TAIL_BITS_KEPT) {
      Arrays.fill(result, words, result.length, 0);
    }
    return result;
  }

  // ---------------------------------------------------------------------------------------------
  // The range

  /** Leaves the range of {@code word} over the rows that both bitmaps have in {@code to}. */
  static void range(long[] word, long[] a, long[] b, Workspace to) {
    range(word, a, b, word.length, to);
  }

  /** As the other, over the first {@code rows} rows of arrays that may be longer. */
  static void range(long[] word, long[] a, long[] b, int rows, Workspace to) {
    int whole = SPECIES.loopBound(rows);
    // Through arrays, since C2 puts both vectors on the heap for a reduction of longs on AVX2.
    long[] leasts = to.buffers[0];
    long[] greatests = to.buffers[1];
    if (a == null && b == null || INVALID_IN_RANGE) {
      Loops.rangeOfAll(word, whole, leasts, greatests);
    } else {
      Loops.rangeOfValid(word, a, b, whole, leasts, greatests);
    }
    long min = Long.MAX_VALUE;
    long max = Long.MIN_VALUE;
    for (int lane = 0; lane < LANES; lane++) {
      min = Math.min(min, leasts[lane]);
      max = Math.max(max, greatests[lane]);
    }
    for (int i = whole; i < rows; i++) {
      if (isValid(a, i) && isValid(b, i) || INVALID_IN_RANGE) {
        min = Math.min(min, word[i]);
        max = Math.max(max, word[i]);
      }
    }
    to.least = min;
    to.greatest = max;
  }

  /**
   * The loops, a method for each, which ends in arrays. Where one of the two has seldom run, C2
   * leaves calls in it, whose vectors are objects, and the vectors of both would be if they met
   * after it.
   *
   * <p>Each {@code min} and {@code max} is a method of the vector of the rows, and takes the one
   * that the loop carries as its argument. C2 knows the class of a loaded vector, but that of a
   * carried one only from the profile of the calls. It stops trusting the profile once the past
   * traps of all that it has inlined add up to a limit. In some JVM starts {@code rangeOfValid}
   * passed that limit at its last call, then {@code greatest.max}, and left {@code greatest} an
   * object.
   */
  @SuppressWarnings("serial")
  private static final class Loops extends NotInlined {

    static void rangeOfAll(long[] word, int whole, long[] leasts, long[] greatests) {
      LongVector least = LongVector.broadcast(SPECIES, Long.MAX_VALUE);
      LongVector greatest = LongVector.broadcast(SPECIES, Long.MIN_VALUE);
      for (int i = 0; i < whole; i += LANES) {
        LongVector x = LongVector.fromArray(SPECIES, word, i);
        least = x.min(least);
        greatest = x.max(greatest);
      }
      least.intoArray(leasts, 0);
      greatest.intoArray(greatests, 0);
    }

    static void rangeOfValid(
        long[] word, long[] a, long[] b, int whole, long[] leasts, long[] greatests) {
      LongVector least = LongVector.broadcast(SPECIES, Long.MAX_VALUE);
      LongVector greatest = LongVector.broadcast(SPECIES, Long.MIN_VALUE);
      LongVector toSign = LongVector.fromArray(SPECIES, TO_SIGN, 0);
      for (int i = 0; i < whole; i += LANES) {
        LongVector x = LongVector.fromArray(SPECIES, word, i);
        // All ones where the row is valid, else 0. A row that is not becomes the start value.
        LongVector on = LongVector.broadcast(SPECIES, bits(a, b, i))
            .lanewise(VectorOperators.LSHL, toSign).lanewise(VectorOperators.ASHR, 63);
        least = x.and(on).or(on.not().and(Long.MAX_VALUE)).min(least);
        greatest = x.and(on).or(on.not().and(Long.MIN_VALUE)).max(greatest);
      }
      least.intoArray(leasts, 0);
      greatest.intoArray(greatests, 0);
    }

    /** The bits of the rows from {@code row}, the first of a vector, in the lowest places. */
    private static long bits(long[] a, long[] b, int row) {
      return ((a == null ? -1 : a[row >>> 6]) & (b == null ? -1 : b[row >>> 6])) >>> row;
    }
  }

  // ---------------------------------------------------------------------------------------------
  // The exception

  /**
   * Runs the scalar method on each row that both bitmaps have, from the first, and throws what it
   * throws, with the row's number and its {@code values} in front.
   */
  static void check(
      int length, long[] a, long[] b, IntFunction<String> values, IntConsumer scalar) {
    for (int i = 0; i < length && !UNCHECKED; i++) {
      if (isValid(a, i) && isValid(b, i)) {
        try {
          scalar.accept(i);
        } catch (DateTimeException e) {
          throw new DateTimeException(
              "row " + i + ", " + values.apply(i) + ": " + e.getMessage(), e);
        } catch (ArithmeticException e) {
          // Its own message is null once the JVM throws it often enough.
          var named = new ArithmeticException(
              "row " + i + ", " + values.apply(i) + ": long overflow");
          named.initCause(e);
          throw named;
        }
      }
    }
  }
}

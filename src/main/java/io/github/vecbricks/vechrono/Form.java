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

/**
 * The ways to run a loop whose fastest way depends on the CPU. All that a method has give the same
 * rows, so which one it takes is a matter of speed alone.
 *
 * <p>What the methods take, by the number of lanes of a vector of longs, from {@code
 * bench/results/loop-forms-*-2026-12-30.txt}:
 *
 * <table>
 *   <caption>The choice</caption>
 *   <tr><th></th><th>x86, 2</th><th>x86, 4</th><th>x86, 8</th><th>others, 2</th>
 *       <th>others, more</th></tr>
 *   <tr><td>{@code plusNanos}, a delta for each row</td><td>NARROW</td><td>NARROW</td>
 *       <td>NARROW</td><td>PLAIN</td><td>WIDE</td></tr>
 *   <tr><td>{@code truncatedTo} hours, half days, days</td><td>NARROW</td><td>NARROW</td>
 *       <td>WIDE</td><td>WIDE</td><td>WIDE</td></tr>
 *   <tr><td>minutes</td><td>PLAIN</td><td>WIDE</td><td>WIDE</td><td>PLAIN</td><td>WIDE</td></tr>
 *   <tr><td>milliseconds</td><td>WIDE</td><td>WIDE</td><td>WIDE</td><td>PLAIN</td>
 *       <td>WIDE</td></tr>
 *   <tr><td>other units</td><td>WIDE</td><td>WIDE</td><td>WIDE</td><td>WIDE</td>
 *       <td>WIDE</td></tr>
 * </table>
 *
 * <p>The measured CPUs are an EPYC 7763 (AVX2), an EPYC 9V74 (AVX-512) and a Neoverse N2 (Arm, two
 * lanes). No Arm CPU with more lanes was, so those keep the loops of every width. The 9V74 with its
 * vectors held to two lanes truncates to a day faster by {@code WIDE}; a program cannot ask Java
 * for AVX-512, and vectors are that short there only by a JVM option.
 */
enum Form {
  /**
   * Vectors, in few steps, some of which only AVX-512 has as one instruction on x86. Without it C2
   * makes a product of long lanes of seven instructions, and a shift of them that keeps the sign of
   * five or six.
   */
  WIDE,

  /** Vectors, in more steps, each of which is one instruction with AVX2 too. */
  NARROW,

  /**
   * No vectors. C2 divides a long by a constant that it sees in the loop by one multiplication,
   * whose upper half it keeps. No vector instruction gives that half.
   */
  PLAIN;

  /** What {@code plusNanos} with a delta for each row takes on this CPU. */
  static final Form PLUS_NANOS = plusNanos(Rows.LANES, ToLocal.X86);

  /** What {@code plusNanos} with a delta for each row takes at a number of lanes. */
  static Form plusNanos(int lanes, boolean x86) {
    if (x86) {
      return NARROW;
    }
    return lanes == 2 ? PLAIN : WIDE;
  }

  /** What {@code truncatedTo} takes on this CPU, for a unit up to {@code DAYS}. */
  static Form truncatedTo(ChronoUnit unit) {
    return truncatedTo(unit, Rows.LANES, ToLocal.X86);
  }

  /** What {@code truncatedTo} takes at a number of lanes. */
  static Form truncatedTo(ChronoUnit unit, int lanes, boolean x86) {
    return switch (unit) {
      case HOURS, HALF_DAYS, DAYS -> x86 && lanes < 8 ? NARROW : WIDE;
      case MINUTES -> lanes == 2 ? PLAIN : WIDE;
      case MILLIS -> lanes == 2 && !x86 ? PLAIN : WIDE;
      default -> WIDE;
    };
  }

  /** Whether {@code truncatedTo} the unit has this form. It has no loop that no CPU takes. */
  boolean truncatesTo(ChronoUnit unit) {
    return switch (this) {
      case WIDE -> true;
      case NARROW -> unit.compareTo(ChronoUnit.MINUTES) > 0;
      case PLAIN -> unit == ChronoUnit.MINUTES || unit == ChronoUnit.MILLIS;
    };
  }
}

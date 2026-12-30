/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

/**
 * The ways to run a loop whose fastest way depends on the CPU. All of them give the same rows, so
 * which one a method takes is a matter of speed alone.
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

  /**
   * What {@code plusNanos} with a delta for each row and {@code truncatedTo} of the seconds take
   * here. At two lanes on an x86 CPU without AVX-512 a plain loop is faster than {@link #WIDE}
   * ({@code bench/results/README.md}). An x86 CPU with AVX-512 has two lanes only where a JVM
   * option asks for them. It takes the plain loop too, though {@link #WIDE} may be the faster one
   * there: Java has no way to ask for AVX-512.
   */
  static final Form CHOSEN = Rows.LANES == 2 && ToLocal.X86 ? PLAIN : WIDE;
}

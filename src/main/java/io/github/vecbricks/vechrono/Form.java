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
   * What the methods of the array types take on this CPU. The plain loop is the faster one at two
   * lanes on an x86 CPU without AVX-512 ({@code bench/results/README.md}).
   */
  static final Form CHOSEN = Rows.LANES == 2 && ToLocal.X86 ? PLAIN : WIDE;
}

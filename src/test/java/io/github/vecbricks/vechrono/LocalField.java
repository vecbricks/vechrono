/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;

/** A field of a local time, which a form reads from the first word alone. */
interface LocalField {

  /** {@code java.time}'s answer for a first word of {@code shape}. */
  long of(Shape shape, long first);

  /** The form of {@code shape} for every lane, or for the lanes set in {@code live}. */
  LongVector run(Shape shape, LongVector x, VectorMask<Long> live);
}

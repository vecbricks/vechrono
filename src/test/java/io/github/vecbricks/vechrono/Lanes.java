/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.util.Arrays;
import java.util.Collection;

/** Values of one shape in arrays, a first and a second word a lane, as a form reads them. */
record Lanes(Shape shape, long[] first, long[] second) {

  Lanes {
    if (first.length != second.length) {
      throw new IllegalArgumentException(first.length + " and " + second.length + " words");
    }
  }

  /** Room for {@code length} lanes of results. */
  static Lanes empty(Shape shape, int length) {
    return new Lanes(shape, new long[length], new long[length]);
  }

  /** Every first word with every second word. */
  static Lanes cross(Shape shape, long[] firsts, long[] seconds) {
    Lanes lanes = empty(shape, firsts.length * seconds.length);
    for (int i = 0; i < lanes.length(); i++) {
      lanes.first[i] = firsts[i / seconds.length];
      lanes.second[i] = seconds[i % seconds.length];
    }
    return lanes;
  }

  static Lanes of(Shape shape, Collection<Pair> values) {
    return new Lanes(shape, values.stream().mapToLong(shape::first).toArray(),
        values.stream().mapToLong(shape::second).toArray());
  }

  int length() {
    return first.length;
  }

  Pair pair(int lane) {
    return shape.pair(first[lane], second[lane]);
  }

  Lanes copy() {
    return new Lanes(shape, first.clone(), second.clone());
  }

  /** These lanes, repeated from the first one until the length is a multiple of {@code n}. */
  Lanes padTo(int n) {
    int length = Math.ceilDiv(length(), n) * n;
    Lanes padded = new Lanes(shape, Arrays.copyOf(first, length), Arrays.copyOf(second, length));
    for (int i = length(); i < length; i++) {
      padded.first[i] = first[i % length()];
      padded.second[i] = second[i % length()];
    }
    return padded;
  }
}

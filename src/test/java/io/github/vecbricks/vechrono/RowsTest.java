/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.SplittableRandom;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What the results of the array types do not show: a range that is too wide only sends the call to
 * its rows one at a time, and an array that the workspace keeps only costs memory.
 */
@DisplayName("RowsTest: what the calls over arrays share")
class RowsTest {

  private static final long SEED = 20_261_226;

  /** The range over the rows that both bitmaps have, for words of one sign and of both. */
  @Test
  @DisplayName("the range is the least and the greatest of the rows that both bitmaps have")
  void rangeOfTheValidRows() {
    var random = new SplittableRandom(SEED);
    for (int length : new int[] {0, 1, 7, 8, 9, 64, 67, 130}) {
      for (long[] bounds : new long[][] {{-1000, -1}, {1, 1000}, {-1000, 1000},
          {Long.MIN_VALUE, Long.MAX_VALUE}}) {
        long[] word = random.longs(length, bounds[0], bounds[1]).toArray();
        long[] some = random.longs(Rows.words(length)).toArray();
        long[] other = random.longs(Rows.words(length)).toArray();
        long[] none = new long[Rows.words(length)];
        for (long[] a : new long[][] {null, some, none}) {
          for (long[] b : new long[][] {null, other, none}) {
            var workspace = new Rows.Workspace();
            Rows.range(word, a, b, workspace);
            long[] valid = IntStream.range(0, length)
                .filter(i -> Rows.isValid(a, i) && Rows.isValid(b, i))
                .mapToLong(i -> word[i]).sorted().toArray();
            assertEquals(valid.length == 0 ? Long.MAX_VALUE : valid[0], workspace.least);
            assertEquals(valid.length == 0 ? Long.MIN_VALUE : valid[valid.length - 1],
                workspace.greatest);
          }
        }
      }
    }
  }

  /** A thread must not keep the arrays of its last call alive. */
  @Test
  @DisplayName("a call leaves no array in the workspace")
  void aCallLeavesNoArrayInTheWorkspace() {
    var workspace = new Rows.Workspace();
    for (int length : new int[] {0, 1, 8, 9, 67}) {
      long[] in = new long[length];
      workspace.start(in, in, null, new long[length], null);
      for (boolean more = true; more; more = workspace.again()) {
        assertEquals(0, workspace.end % Rows.LANES);
      }
      assertArrayEquals(new long[5][], workspace.arrays);
      assertArrayEquals(new long[5][], workspace.words);
    }
  }
}

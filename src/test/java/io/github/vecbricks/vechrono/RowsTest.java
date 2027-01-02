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

import java.util.Arrays;
import java.util.SplittableRandom;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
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

  /** The rows after the last whole vector come from four words, and none of them is written. */
  @Test
  @DisplayName("a loop over four words reads each row of each and writes the result alone")
  void fourWordsIn() {
    var workspace = new Rows.Workspace();
    for (int length : new int[] {0, 1, 8, 9, 67}) {
      long[][] in = new long[4][];
      Arrays.setAll(in, k -> LongStream.range(0, length).map(i -> i << 8 * k).toArray());
      long[] to = new long[length];
      workspace.startOfFour(in[0], in[1], in[2], in[3], to);
      for (boolean more = true; more; more = workspace.again()) {
        long[][] words = workspace.words;
        for (int i = 0; i < workspace.end; i++) {
          words[3][i] = words[0][i] + words[1][i] + words[2][i] + words[4][i];
        }
        if (words[4] != in[3]) {
          words[4][0] = -1; // the buffer, which is not to reach the fourth word
        }
      }
      assertArrayEquals(LongStream.range(0, length).map(i -> i * 0x1010101).toArray(), to);
      assertArrayEquals(LongStream.range(0, length).map(i -> i << 24).toArray(), in[3]);
      // The next loop of two words out writes the second again.
      long[] second = new long[length];
      workspace.start(in[0], null, null, to, second);
      for (boolean more = true; more; more = workspace.again()) {
        Arrays.fill(workspace.words[4], 0, workspace.end, 7);
      }
      assertArrayEquals(LongStream.generate(() -> 7).limit(length).toArray(), second);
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

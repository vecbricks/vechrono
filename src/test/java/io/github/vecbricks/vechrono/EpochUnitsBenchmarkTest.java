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

import java.util.Arrays;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The rows of {@link EpochUnitsBenchmark}, each against the loop it is measured against. */
@DisplayName("EpochUnitsBenchmarkTest: the benchmark's rows give the same words")
class EpochUnitsBenchmarkTest {

  @Test
  @DisplayName("each method of the benchmark gives what its hand-written row gives")
  void theRowsAgree() {
    var b = new EpochUnitsBenchmark();
    b.setUp();
    same(b.ofEpochMilliByHand(), b, false);
    same(b.ofEpochMicrosByHand(), b, true);
    kernels(b.ofEpochMilliByHand(), b::ofEpochMilliOldKernel, b::ofEpochMilliNewKernel);
    kernels(b.ofEpochMicrosByHand(), b::ofEpochMicrosOldKernel, b::ofEpochMicrosNewKernel);
    long[] byHand = b.toEpochMilliByHand().clone();
    assertArrayEquals(byHand, b.toEpochMilliPreferred());
    byHand = b.toEpochMicrosByHand().clone();
    assertArrayEquals(byHand, b.toEpochMicrosPreferred());
    byHand[EpochUnitsBenchmark.SIZE / 2] = Long.MAX_VALUE;
    assertArrayEquals(byHand, b.toEpochMicrosOneLastPreferred());
    byHand = b.toEpochMilliByHand().clone();
    byHand[EpochUnitsBenchmark.SIZE / 2] = Long.MAX_VALUE;
    assertArrayEquals(byHand, b.toEpochMilliOneLastPreferred());
  }

  /** The rows share the result they write into, so the words of one are copied out first. */
  @SafeVarargs
  private static void kernels(InstantVector byHand, Supplier<InstantVector>... rows) {
    long[] second = byHand.getEpochSecond();
    long[] nano = byHand.getNano();
    for (Supplier<InstantVector> row : rows) {
      Arrays.fill(byHand.secondArray(), 0);
      Arrays.fill(byHand.nanoArray(), 0);
      InstantVector got = row.get();
      assertArrayEquals(second, got.getEpochSecond());
      assertArrayEquals(nano, got.getNano());
    }
  }

  private static void same(InstantVector byHand, EpochUnitsBenchmark b, boolean micros) {
    long[] second = byHand.getEpochSecond();
    long[] nano = byHand.getNano();
    InstantVector got = micros ? b.ofEpochMicrosPreferred() : b.ofEpochMilliPreferred();
    assertArrayEquals(second, got.getEpochSecond());
    assertArrayEquals(nano, got.getNano());
  }
}

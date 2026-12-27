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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The rows of {@link EpochFormsBenchmark}, which split a count and join it again. */
@DisplayName("EpochFormsBenchmarkTest: the benchmark's rows give the count back")
class EpochFormsBenchmarkTest {

  @Test
  @DisplayName("each row of the benchmark gives back the counts that it split")
  void theRowsGiveTheCountsBack() {
    var b = new EpochFormsBenchmark();
    b.setUp();
    assertArrayEquals(b.in, b.microsPreferred().clone());
    assertArrayEquals(b.in, b.millisPreferred().clone());
  }
}

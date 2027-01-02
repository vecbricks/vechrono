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
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** {@code pom.xml} runs this in a JVM of its own, as it does {@link CalendarSumsCallerTest}. */
@DisplayName("LocalDateTimeVectorUntilCallerTest: one method that calls until over arrays")
class LocalDateTimeVectorUntilCallerTest {

  /** So that some rows are after the last whole vector. */
  private static final int ROWS = 67;

  private static final long[] SECOND = new long[ROWS];
  private static final LocalDateTimeVector IN =
      LocalDateTimeVector.wrap(SECOND, new long[ROWS], new long[] {-1L, 5L});
  private static final LocalDateTimeVector END = new LocalDateTimeVector(ROWS);
  private static final long[] TO = new long[ROWS];

  @Test
  @Tag("alone")
  @DisplayName("a method that calls each loop of until over arrays allocates nothing once warm")
  void noCallAllocates() {
    Arrays.setAll(SECOND, i -> (i - 40) * 10_000_019L);
    CalendarSumsCallerTest.allocatesNothing(() -> {
      // Each loop, and the two that make a quotient of what another has left.
      IN.until(END, ChronoUnit.MICROS, TO);
      IN.until(END, ChronoUnit.HOURS, TO);
      IN.until(END, ChronoUnit.WEEKS, TO);
      IN.until(END, ChronoUnit.YEARS, TO);
      IN.until(END, ChronoUnit.ERAS, TO);
    });
  }
}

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
@DisplayName("LocalDateVectorUntilCallerTest: one method that calls until of dates")
class LocalDateVectorUntilCallerTest {

  /** So that some rows are after the last whole vector. */
  private static final int ROWS = 67;

  private static final long[] DAY = new long[ROWS];
  private static final LocalDateVector IN =
      LocalDateVector.wrap(DAY, new long[] {-1L, 5L});
  private static final LocalDateVector END = new LocalDateVector(ROWS);
  private static final long[] TO = new long[ROWS];

  @Test
  @Tag("alone")
  @DisplayName("a method that calls each loop of until of dates allocates nothing once warm")
  void noCallAllocates() {
    Arrays.setAll(DAY, i -> (i - 40) * 10_019L);
    CalendarSumsCallerTest.allocatesNothing(() -> {
      // Each loop, and the one that makes a quotient of what another has left.
      IN.until(END, ChronoUnit.DAYS, TO);
      IN.until(END, ChronoUnit.WEEKS, TO);
      IN.until(END, ChronoUnit.MONTHS, TO);
      IN.until(END, ChronoUnit.YEARS, TO);
      IN.until(END, ChronoUnit.ERAS, TO);
    });
  }
}

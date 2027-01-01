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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** {@code pom.xml} runs this in a JVM of its own, as it does {@link CalendarSumsCallerTest}. */
@DisplayName("LocalDateTimeVectorCallerTest: one method that calls the calendar sums over arrays")
class LocalDateTimeVectorCallerTest {

  /** So that some rows are after the last whole vector. */
  private static final int ROWS = 67;

  private static final long[] BY = new long[ROWS];
  private static final long[] VALID = {-1L, 5L};
  private static final LocalDateTimeVector IN =
      LocalDateTimeVector.wrap(new long[ROWS], new long[ROWS]);
  private static final LocalDateTimeVector TO = new LocalDateTimeVector(ROWS);

  @Test
  @Tag("alone")
  @DisplayName("a method that calls each loop of the sums over arrays allocates nothing once warm")
  void noCallAllocates() {
    Arrays.setAll(BY, i -> i - 40);
    CalendarSumsCallerTest.allocatesNothing(() -> {
      days();
      months();
    });
  }

  private static void days() {
    IN.plusDays(7, TO);
    IN.plusDays(BY, TO);
    IN.minusDays(BY, TO);
    IN.plusWeeks(BY, TO);
    IN.minusWeeks(BY, TO);
  }

  private static void months() {
    IN.plusMonths(7, TO);
    IN.plusMonths(BY, VALID, TO);
    IN.minusMonths(BY, TO);
    IN.plusYears(7, TO);
    IN.plusYears(BY, TO);
    IN.minusYears(BY, VALID, TO);
  }
}

/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.management.ManagementFactory;
import java.time.temporal.ChronoField;
import java.time.temporal.IsoFields;
import java.util.SplittableRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * One method that calls each method of {@link LocalDateVector} that takes its result, and the way
 * from local times, over rows with a bitmap. What C2 inlines depends on what has run before, so
 * {@code pom.xml} runs this in a JVM of its own.
 */
@DisplayName("LocalDateCallerTest: one method that calls every method of dates with a result")
class LocalDateCallerTest {

  private static final int ROWS = 67;

  private static final long[] DAYS = new long[ROWS];
  private static final long[] VALID = {0x5555_5555_5555_5555L, 5};
  private static final long[] YEARS = new long[ROWS];
  private static final long[] MONTHS = new long[ROWS];
  private static final long[] DAYS_OF_MONTH = new long[ROWS];
  private static final int[] INTS = new int[ROWS];
  private static final long[] HOURS = new long[ROWS];
  private static final long[] MINUTES = new long[ROWS];
  private static final long[] SECONDS = new long[ROWS];
  private static final long[] NANOS = new long[ROWS];
  private static final long[] TO = new long[ROWS];
  private static final LocalDateVector DATES = new LocalDateVector(ROWS);
  private static final LocalDateVector BACK = new LocalDateVector(ROWS);
  private static final LocalDateTimeVector TIMES = new LocalDateTimeVector(ROWS);

  @Test
  @Tag("alone")
  @DisplayName("a method that calls every method of dates allocates nothing once warm")
  void noCallAllocates() {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    assumeTrue(bean.isThreadAllocatedMemorySupported());
    long id = Thread.currentThread().threadId();
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int i = 0; i < ROWS; i++) {
      DAYS[i] = random.nextLong(-100_000, 100_000);
      // A row that is not valid is no date, and must not lead to the check that makes objects.
      YEARS[i] = random.nextInt(1900, 2100);
      MONTHS[i] = i % 2 == 0 ? random.nextInt(1, 13) : 0;
      DAYS_OF_MONTH[i] = random.nextInt(1, 29);
      HOURS[i] = i % 2 == 0 ? random.nextInt(24) : 24;
      MINUTES[i] = random.nextInt(60);
      SECONDS[i] = random.nextInt(60);
      NANOS[i] = random.nextInt(1_000_000_000);
    }
    calls();
    // As in CalendarCallerTest: until 300 rounds in a row allocate nothing, since the JIT may
    // replace code that allocates nothing with code that does.
    long until = System.nanoTime() + 20_000_000_000L;
    long allocated = 0;
    int calm = 0;
    while (calm < 300 && System.nanoTime() < until) {
      long before = bean.getThreadAllocatedBytes(id);
      for (int i = 0; i < 1000; i++) {
        calls();
      }
      allocated = bean.getThreadAllocatedBytes(id) - before;
      calm = allocated > 8192 ? 0 : calm + 1;
    }
    assertTrue(calm == 300,
        allocated + " bytes in 1000 calls, " + calm + " rounds of 300 with none");
  }

  private static void calls() {
    LocalDateVector.ofEpochDay(DAYS, VALID, DATES);
    LocalDateVector.of(YEARS, MONTHS, DAYS_OF_MONTH, VALID, BACK);
    DATES.toEpochDay(TO);
    DATES.toEpochDayInt(INTS);
    LocalDateVector.ofEpochDay(INTS, VALID, BACK);
    DATES.getYear(TO);
    DATES.getMonthValue(TO);
    DATES.getDayOfMonth(TO);
    DATES.getDayOfYear(TO);
    DATES.lengthOfMonth(TO);
    DATES.get(ChronoField.DAY_OF_WEEK, TO);
    DATES.get(IsoFields.QUARTER_OF_YEAR, TO);
    DATES.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR, TO);
    DATES.get(IsoFields.WEEK_BASED_YEAR, TO);
    DATES.atStartOfDay(TIMES);
    TIMES.toLocalDate(BACK);
    LocalDateTimeVector.of(YEARS, MONTHS, DAYS_OF_MONTH, HOURS, MINUTES, SECONDS, NANOS, VALID,
        TIMES);
  }
}

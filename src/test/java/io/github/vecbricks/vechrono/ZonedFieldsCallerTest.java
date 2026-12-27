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
import java.time.ZoneId;
import java.time.temporal.ChronoField;
import java.time.temporal.IsoFields;
import java.util.SplittableRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * One method that runs the whole chain: {@code atZone} into a result that is there, and then every
 * field of it, by the getters and by {@code get}. What C2 inlines depends on what has run before,
 * so {@code pom.xml} runs this in a JVM of its own.
 */
@DisplayName("ZonedFieldsCallerTest: one method that calls atZone and every zoned field")
class ZonedFieldsCallerTest {

  private static final int ROWS = 299;
  private static final long[] TO = new long[ROWS];
  private static final ZoneId ZONE = ZoneId.of("America/New_York");

  private static InstantVector in;
  private static ZonedDateTimeVector zoned;

  @Test
  @Tag("alone")
  @DisplayName("atZone and every zoned field allocate nothing after warm-up")
  void noCallAllocates() {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    assumeTrue(bean.isThreadAllocatedMemorySupported());
    long id = Thread.currentThread().threadId();
    var random = new SplittableRandom(ZoneFixtures.SEED);
    long[] seconds = random.longs(ROWS, 0, 1_900_000_000).toArray();
    in = InstantVector.wrap(seconds, new long[ROWS]);
    zoned = new ZonedDateTimeVector(ROWS);
    calls();
    // The JIT compiles beside this thread, and may replace code that allocates nothing with code
    // that does. So the calls run until 300 rounds in a row allocate nothing or time is up.
    long until = System.nanoTime() + 5_000_000_000L;
    long allocated = 0;
    for (int calm = 0; calm < 300 && System.nanoTime() < until;) {
      long before = bean.getThreadAllocatedBytes(id);
      for (int i = 0; i < 1000; i++) {
        calls();
      }
      allocated = bean.getThreadAllocatedBytes(id) - before;
      calm = allocated > 8192 ? 0 : calm + 1;
    }
    assertTrue(allocated <= 8192, allocated + " bytes in 1000 calls");
  }

  private static void calls() {
    in.atZone(ZONE, zoned);
    zoned.getYear(TO);
    zoned.getMonthValue(TO);
    zoned.getDayOfMonth(TO);
    zoned.getDayOfYear(TO);
    zoned.getHour(TO);
    zoned.getMinute(TO);
    zoned.getSecond(TO);
    zoned.get(ChronoField.DAY_OF_WEEK, TO);
    zoned.get(IsoFields.QUARTER_OF_YEAR, TO);
    zoned.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR, TO);
    zoned.get(IsoFields.WEEK_BASED_YEAR, TO);
    zoned.get(ChronoField.OFFSET_SECONDS, TO);
  }
}

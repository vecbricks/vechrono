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
import java.util.SplittableRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * One method that splits and joins epoch counts. What C2 inlines depends on what has run before,
 * so {@code pom.xml} runs this in a JVM of its own.
 */
@DisplayName("EpochCallerTest: one method that calls every method of the epoch counts")
class EpochCallerTest {

  private static final int ROWS = 299;

  private static final long[] COUNTS =
      new SplittableRandom(ZoneFixtures.SEED).longs(ROWS, -(1L << 50), 1L << 50).toArray();
  private static final long[] TO = new long[ROWS];

  static {
    // Rows at the ends of a long, which are checked one at a time.
    COUNTS[7] = Long.MAX_VALUE;
    COUNTS[ROWS - 2] = Long.MIN_VALUE;
  }
  private static InstantVector instants;

  @Test
  @Tag("alone")
  @DisplayName("a method that splits and joins epoch counts allocates nothing after warm-up")
  void noCallAllocates() {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    assumeTrue(bean.isThreadAllocatedMemorySupported());
    long id = Thread.currentThread().threadId();
    instants = new InstantVector(ROWS);
    calls();
    // As in SumsCallerTest: until 300 rounds in a row allocate nothing or time is up.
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
    InstantVector.ofEpochMilli(COUNTS, instants);
    instants.toEpochMilli(TO);
    InstantVector.ofEpochMicros(COUNTS, instants);
    instants.toEpochMicros(TO);
  }
}

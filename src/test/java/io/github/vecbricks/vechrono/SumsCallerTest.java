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
 * One method that adds to the rows six times. C2 compiles it with all that it inlines, up to a
 * limit that must not fall inside a loop ({@link NotInlined}). What C2 inlines depends on what has
 * run before, so {@code pom.xml} runs this in a JVM of its own.
 */
@DisplayName("SumsCallerTest: one method that calls plusSeconds six times")
class SumsCallerTest {

  private static final int ROWS = 299;

  private static final InstantVector[] TO = new InstantVector[6];
  private static InstantVector in;

  /** With the loops of {@link InstantVector} in a class that C2 may inline, this fails. */
  @Test
  @Tag("alone")
  @DisplayName("a method that calls plusSeconds six times allocates nothing after warm-up")
  void noCallAllocates() {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    assumeTrue(bean.isThreadAllocatedMemorySupported());
    long id = Thread.currentThread().threadId();
    long[] seconds =
        new SplittableRandom(ZoneFixtures.SEED).longs(ROWS, 0, 100_000_000).toArray();
    in = InstantVector.wrap(seconds, new long[ROWS]);
    for (int i = 0; i < TO.length; i++) {
      TO[i] = new InstantVector(ROWS);
    }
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
    in.plusSeconds(5, TO[0]);
    in.plusSeconds(6, TO[1]);
    in.plusSeconds(7, TO[2]);
    in.plusSeconds(8, TO[3]);
    in.plusSeconds(9, TO[4]);
    in.plusSeconds(10, TO[5]);
  }
}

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
import java.util.SplittableRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * One method that calls {@code ofInstant} three times. C2 compiles it with all that it inlines, up
 * to a limit that must not fall inside a loop ({@link NotInlined}). Whether it could depends on
 * what C2 compiles first, so {@code pom.xml} runs this in a JVM of its own.
 */
@DisplayName("OfInstantCallerTest: one method that calls ofInstant three times")
class OfInstantCallerTest {

  private static final int ROWS = 299;
  private static final ZoneId LOS_ANGELES = ZoneId.of("America/Los_Angeles");

  // Static, as the method: both are part of how often the test fails without NotInlined.
  private static InstantVector in;
  private static LocalDateTimeVector first;
  private static LocalDateTimeVector second;
  private static LocalDateTimeVector third;

  /**
   * With the loops of {@link ZoneOffsets} in a class that C2 may inline, this fails in a few JVM
   * starts of a hundred, so {@code dev/alloc-starts.sh} is what catches it. The calls are written
   * out, since one method that makes each of them was not seen to fail.
   */
  @Test
  @Tag("alone")
  @DisplayName("a method that calls ofInstant three times allocates nothing after warm-up")
  void noCallAllocates() {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    assumeTrue(bean.isThreadAllocatedMemorySupported());
    long id = Thread.currentThread().threadId();
    // Six changes of the offset, which take 8 steps.
    long[] seconds =
        new SplittableRandom(ZoneFixtures.SEED).longs(ROWS, 0, 100_000_000).toArray();
    in = InstantVector.wrap(seconds, new long[ROWS]);
    first = new LocalDateTimeVector(ROWS);
    second = new LocalDateTimeVector(ROWS);
    third = new LocalDateTimeVector(ROWS);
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
    LocalDateTimeVector.ofInstant(in, LOS_ANGELES, first);
    LocalDateTimeVector.ofInstant(in, LOS_ANGELES, second);
    LocalDateTimeVector.ofInstant(in, LOS_ANGELES, third);
  }
}

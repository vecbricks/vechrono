/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.management.ManagementFactory;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Arrays with a bitmap among arrays with none. {@link Rows#range} has a loop for each, and C2
 * compiles it by what has come so far, so {@code pom.xml} runs this in a JVM of its own.
 */
@DisplayName("MixedBitmapsTest: arrays with and without a bitmap in turn")
class MixedBitmapsTest {

  private static final ZoneOffset OFFSET = ZoneOffset.ofHours(-7);

  /**
   * C2 compiles the range within its first calls. If the vectors of its two loops met, that could
   * put them on the heap for as long as the JVM runs. Whether it does depends on how many calls and
   * steps of each loop came first, so the constructors of {@link Calls}, with their few calls for
   * each, and the two lengths are part of the test. They were chosen by trial: whoever changes them
   * is to see that it still fails, in some starts, with both loops in one method.
   */
  @Test
  @Tag("alone")
  @DisplayName("calls allocate nothing after warm-up when a few arrays come with a bitmap")
  void noCallAllocates() {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    assumeTrue(bean.isThreadAllocatedMemorySupported());
    var random = new SplittableRandom(ZoneFixtures.SEED);
    var all = new Calls(bean, random, 8192 * Rows.LANES, null);
    var some = new Calls(bean, random, 33 * Rows.LANES + 1, random.longs(5).toArray());
    var allocating = new ArrayList<String>();
    for (Calls calls : List.of(all, some)) {
      // The JIT compiles beside this thread, so the calls run until it is done or time is up.
      long until = System.nanoTime() + 5_000_000_000L;
      long allocated;
      do {
        allocated = calls.allocated(1000);
      } while (allocated > 8192 && System.nanoTime() < until);
      if (allocated > 8192) {
        allocating.add((calls == all ? "no bitmap: " : "a bitmap: ") + allocated);
      }
    }
    assertEquals(List.of(), allocating, "bytes in 1000 calls");
  }

  /** Calls over arrays of one length, into results that are there. */
  private static final class Calls {

    private final com.sun.management.ThreadMXBean bean;
    private final InstantVector in;
    private final InstantVector to;
    private final LocalDateTimeVector local;

    Calls(com.sun.management.ThreadMXBean bean, SplittableRandom random, int length, long[] valid) {
      this.bean = bean;
      in = InstantVector.wrap(random.longs(length, 0, 1L << 31).toArray(), new long[length], valid);
      long[] bitmap = valid == null ? null : valid.clone();
      to = InstantVector.wrap(new long[length], new long[length], bitmap);
      local = LocalDateTimeVector.ofInstant(in, OFFSET);
    }

    /** The bytes that so many calls of each method allocate. */
    long allocated(int calls) {
      long id = Thread.currentThread().threadId();
      long before = bean.getThreadAllocatedBytes(id);
      for (int i = 0; i < calls; i++) {
        in.plusSeconds(7, to);
        LocalDateTimeVector.ofInstant(in, OFFSET, local);
      }
      return bean.getThreadAllocatedBytes(id) - before;
    }
  }
}

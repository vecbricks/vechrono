/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static io.github.vecbricks.vechrono.LocalAtZoneTest.over;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.management.ManagementFactory;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The methods that share the loops of {@link ZoneInstants}, called one after another by the same
 * thread. What C2 makes of a loop depends on the calls before it, so {@code pom.xml} runs this in a
 * JVM for each of a few orders, which it names by {@code -Dvechrono.test.order}.
 */
@DisplayName("ZonedCallsTest: the methods that share the loops of ZoneInstants")
class ZonedCallsTest {

  private static final ZoneId LOS_ANGELES = ZoneId.of("America/Los_Angeles");
  private static final String ORDER =
      System.getProperty("vechrono.test.order", "atZone,earlier,later,ofLocal");

  /** The arrays of one length. */
  private static final class Case {

    final LocalDateTimeVector local;
    final ZonedDateTimeVector zoned;
    final ZonedDateTimeVector to;
    final long[] preferred;

    Case(SplittableRandom random, int length, long greatest, ZoneId zone) {
      local = over(random.longs(length, 0, greatest).toArray(), null);
      // From instants, so that no loop of ZoneInstants runs before its turn.
      zoned = InstantVector.wrap(local.secondArray(), new long[length]).atZone(zone);
      to = new ZonedDateTimeVector(length);
      preferred = random.longs(length, 7, 9).map(hours -> -hours * 3600).toArray();
    }

    void call(String method, ZoneId zone) {
      switch (method) {
        case "atZone" -> local.atZone(zone, to);
        case "earlier" -> zoned.withEarlierOffsetAtOverlap(to);
        case "later" -> zoned.withLaterOffsetAtOverlap(to);
        case "ofLocal" -> ZonedDateTimeVector.ofLocal(local, zone, preferred, to);
        default -> throw new IllegalArgumentException(method);
      }
    }
  }

  /** Twice through the order, so that each method is also counted after all of the others. */
  @Test
  @DisplayName("methods that share loops allocate nothing after warm-up when called in turn")
  @Tag("alone")
  void noCallAllocates() {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    assumeTrue(bean.isThreadAllocatedMemorySupported());
    long id = Thread.currentThread().threadId();
    var random = new SplittableRandom(ZoneFixtures.SEED);
    var allocating = new ArrayList<String>();
    for (int turn = 1; turn <= 2; turn++) {
      for (String method : ORDER.split(",")) {
        for (ZoneId zone : List.of(LOS_ANGELES, ZoneOffset.ofHours(-7), LOS_ANGELES)) {
          for (long greatest : new long[] {1000, 40_000_000, 100_000_000, 1L << 31}) {
            // Less than a block of ofLocal, and more.
            var cases = List.of(new Case(random, 67, greatest, zone),
                new Case(random, 299, greatest, zone));
            // The JIT compiles beside this thread, so the calls run until it is done.
            long until = System.nanoTime() + 5_000_000_000L;
            long allocated;
            do {
              long before = bean.getThreadAllocatedBytes(id);
              for (int i = 0; i < 1000; i++) {
                cases.get(i & 1).call(method, zone);
              }
              allocated = bean.getThreadAllocatedBytes(id) - before;
            } while (allocated > 8192 && System.nanoTime() < until);
            if (allocated > 8192) {
              allocating.add("turn " + turn + ", " + method + ", " + zone + " to " + greatest
                  + ": " + allocated);
            }
          }
        }
      }
    }
    assertEquals(List.of(), allocating, "bytes in 1000 calls, in the order " + ORDER);
  }
}

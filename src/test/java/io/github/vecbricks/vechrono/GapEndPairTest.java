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
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.management.ManagementFactory;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Both words of a local time under {@code GAP_END} in one loop, as the Javadoc of {@link
 * VChrono#toInstantGapEnd} tells a caller to make them. It has a JVM of its own in {@code pom.xml}:
 * C2 has a limit on what it compiles at once, which this loop comes near.
 */
class GapEndPairTest {

  private static final long YEAR_2025 = 1_735_689_600L;
  private static final long YEAR = 365 * 86_400L;

  private static void bothWords(LocalSteps steps, long[] second, long[] nano, long[] toSecond,
      long[] toNano) {
    VectorSpecies<Long> species = LongVector.SPECIES_PREFERRED;
    for (int i = 0; i < second.length; i += species.length()) {
      var x = LongVector.fromArray(species, second, i);
      VChrono.toInstantGapEnd(x, steps).intoArray(toSecond, i);
      LongVector.fromArray(species, nano, i).blend(0, VChrono.insideGap(x, steps))
          .intoArray(toNano, i);
    }
  }

  @Test
  @Tag("alone")
  @DisplayName("A loop that calls toInstantGapEnd and insideGap allocates nothing")
  void aCallAllocatesNothing() {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    assumeTrue(bean.isThreadAllocatedMemorySupported());
    assumeFalse(ToLocal.X86 && LongVector.SPECIES_PREFERRED.length() == 2,
        "C2 has no mask of two lanes on x86, and insideGap returns one");
    long id = Thread.currentThread().threadId();
    var random = new SplittableRandom(ZoneFixtures.SEED);
    ZoneData zone = Zones.of(ZoneId.of("America/Los_Angeles").getRules());
    long[] nano = random.longs(64, 0, 1_000_000_000).toArray();
    long[] toSecond = new long[64];
    long[] toNano = new long[64];
    var allocating = new ArrayList<String>();
    for (long length : new long[] {1000, YEAR, 4 * YEAR, 1000}) {
      long[] second = random.longs(64, YEAR_2025, YEAR_2025 + length).toArray();
      var steps = LocalSteps.of(zone, Resolve.GAP_END, YEAR_2025, YEAR_2025 + length);
      // The JIT compiles beside this thread, so the calls run until it is done or time is up.
      long until = System.nanoTime() + 5_000_000_000L;
      long allocated;
      do {
        long before = bean.getThreadAllocatedBytes(id);
        for (int i = 0; i < 1000; i++) {
          bothWords(steps, second, nano, toSecond, toNano);
        }
        allocated = bean.getThreadAllocatedBytes(id) - before;
      } while (allocated > 8192 && System.nanoTime() < until);
      if (allocated > 8192) {
        allocating.add(steps.count() + " steps: " + allocated);
      }
    }
    assertEquals(List.of(), allocating, "bytes in 1000 calls");
  }
}

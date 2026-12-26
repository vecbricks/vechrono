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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.vecbricks.vechrono.Inputs.RuleSet;
import java.lang.management.ManagementFactory;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** {@link Zones}, the one entry of a set of rules, and what a batch pays once it has the entry. */
class ZonesTest {

  private static final int THREADS = 16;

  static Map<String, Executable> faultCatchers() {
    var bodies = new LinkedHashMap<String, Executable>();
    bodies.put("zones.noMap", ZonesTest::keepsARefusedEntryBody);
    bodies.put("zones.keepsFixed", ZonesTest::keepsNoFixedOffsetBody);
    bodies.put("zone.fillAllocates", ZonesTest::fillsAllocateNothingBody);
    var catchers = new LinkedHashMap<String, Executable>();
    bodies.forEach((name, body) ->
        catchers.put(name, () -> PlantedFaultTest.assertCaught(name, body)));
    return catchers;
  }

  @BeforeEach
  void clear() {
    Zones.clearForTesting();
  }

  private static List<RuleSet> changing() {
    return Inputs.sets().stream().filter(set -> !set.rules().isFixedOffset()).toList();
  }

  @Test
  @DisplayName("zone ids with equal rules share one entry, and different rules never do")
  void idsWithEqualRulesShareAnEntry() {
    Set<ZoneData> entries = Collections.newSetFromMap(new IdentityHashMap<>());
    for (RuleSet set : changing()) {
      ZoneData entry = Zones.of(set.rules());
      assertTrue(entries.add(entry), set.id());
      for (String id : set.ids()) {
        assertSame(entry, Zones.of(ZoneId.of(id).getRules()), id);
      }
    }
    assertEquals(changing().size(), Zones.cached());
  }

  private static void keepsNoFixedOffsetBody() {
    for (int seconds = 0; seconds < 1000; seconds++) {
      ZoneData data = Zones.of(ZoneOffset.ofTotalSeconds(seconds).getRules());
      assertTrue(data.fixed());
      assertEquals(seconds, data.offsetSecondsAt(0));
    }
    assertEquals(0, Zones.cached());
  }

  @Test
  @DisplayName("a fixed offset is answered, and no entry is kept for it")
  void keepsNoFixedOffset() {
    keepsNoFixedOffsetBody();
  }

  /** Threads that ask for every zone at once, each in an order of its own. */
  @Test
  @DisplayName("threads that ask for every zone at once get the same entries")
  void threadsShareTheEntries() throws Exception {
    var start = new CountDownLatch(1);
    var results = new ArrayList<Future<Map<String, ZoneData>>>();
    try (var pool = Executors.newFixedThreadPool(THREADS)) {
      for (int thread = 0; thread < THREADS; thread++) {
        var ids = new ArrayList<>(ZoneId.getAvailableZoneIds());
        Collections.shuffle(ids, new Random(ZoneFixtures.SEED + thread));
        Callable<Map<String, ZoneData>> ask = () -> {
          start.await();
          var entries = new HashMap<String, ZoneData>();
          ids.forEach(id -> entries.put(id, Zones.of(ZoneId.of(id).getRules())));
          return entries;
        };
        results.add(pool.submit(ask));
      }
      start.countDown();
    }
    Map<String, ZoneData> first = results.getFirst().get();
    for (var result : results) {
      result.get().forEach((id, entry) -> {
        if (!entry.fixed()) {
          assertSame(first.get(id), entry, id);
        }
      });
    }
    assertEquals(changing().size(), Zones.cached());
  }

  private static void keepsARefusedEntryBody() {
    ZoneRules rules = ZoneFixtures.outOfYear();
    ZoneData entry = Zones.of(rules);
    assertFalse(entry.served());
    assertSame(entry, Zones.of(rules));
    assertEquals(1, Zones.cached());
  }

  @Test
  @DisplayName("the entry of rules that are not served is kept too, and null rules are refused")
  void keepsARefusedEntry() {
    keepsARefusedEntryBody();
    assertEquals("rules",
        assertThrows(NullPointerException.class, () -> Zones.of(null)).getMessage());
  }

  /** A refused entry has no offsets to answer from, so no form for one value may read it. */
  @Test
  @DisplayName("the scalar forms refuse the entry of a zone that is not served")
  void noFormForOneValueTakesARefusedEntry() {
    ZoneData entry = Zones.of(ZoneFixtures.outOfYear());
    var forms = List.<Executable>of(
        () -> VChrono.toLocal(0, entry),
        () -> VChrono.toLocalMicros(0, entry),
        () -> VChrono.toLocalNanos(0, entry),
        () -> VChrono.toInstant(0, entry, Resolve.EARLIER),
        () -> VChrono.toInstantMicros(0, entry, Resolve.GAP_END),
        () -> VChrono.toInstantNanos(0, entry, Resolve.GAP_END),
        () -> VChrono.toInstantKept(0, 0, entry),
        () -> VChrono.toInstantKeptMicros(0, 0, entry),
        () -> VChrono.toInstantKeptNanos(0, 0, entry));
    for (int i = 0; i < forms.size(); i++) {
      String message =
          assertThrows(IllegalArgumentException.class, forms.get(i), "form " + i).getMessage();
      assertTrue(message.startsWith("the zone is not served: "), message);
    }
  }

  @Test
  @DisplayName("an entry takes 12 bytes a change and 4 more")
  void sizes() {
    var entries = new HashSet<>(changing().stream().map(set -> Zones.of(set.rules())).toList());
    long bytes = 0;
    long largest = 0;
    for (ZoneData entry : entries) {
      assertEquals(12L * entry.size() + 4, entry.bytes());
      bytes += entry.bytes();
      largest = Math.max(largest, entry.bytes());
    }
    System.out.println("sizes: " + entries.size() + " entries, " + bytes
        + " bytes, the largest " + largest);
  }

  /** What a batch asks of its entry, for a year whose changes are held and one 800 years on. */
  private static long oneBatch(ZoneData data, long[] args) {
    long sum = 0;
    for (long cycles = 0; cycles <= 2; cycles += 2) {
      long least = 1_735_689_600L + cycles * ZoneData.CYCLE_SECONDS;
      long greatest = least + 31_449_600L;
      sum += data.changes(least, greatest);
      data.toLocalArgs(least, greatest, 8, args, 0);
      sum += args[2] + data.localChanges(least, greatest);
      data.toInstantArgs(Resolve.KEPT, least, greatest, 8, args, 0);
      sum += args[4];
    }
    return sum;
  }

  private static void fillsAllocateNothingBody() {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    boolean supported = bean.isThreadAllocatedMemorySupported();
    if (Faults.planted() == null) {
      assumeTrue(supported);
    } else if (!supported) {
      throw new IllegalStateException("this JVM does not count a thread's allocation");
    }
    ZoneData data = Zones.of(ZoneId.of("America/Los_Angeles").getRules());
    long[] args = new long[33];
    long expected = oneBatch(data, args);
    for (int i = 0; i < 20_000; i++) {
      assertTrue(oneBatch(data, args) == expected);
    }
    long id = Thread.currentThread().threadId();
    long wrong = 0;
    long before = bean.getThreadAllocatedBytes(id);
    for (int i = 0; i < 1000; i++) {
      wrong += oneBatch(data, args) == expected ? 0 : 1;
    }
    long allocated = bean.getThreadAllocatedBytes(id) - before;
    assertEquals(0, wrong);
    // The reading itself may allocate a little; a batch that allocates adds 24 bytes or more.
    assertTrue(allocated <= 4096, "1000 batches allocated " + allocated + " bytes");
  }

  @Test
  @DisplayName("filling the arguments of a batch allocates nothing after warm-up")
  void fillsAllocateNothing() {
    fillsAllocateNothingBody();
  }
}

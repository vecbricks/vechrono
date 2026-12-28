/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.zone.ZoneRules;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The {@link ZoneData} entries of this JVM, one for each distinct set of rules that a caller asked
 * for. Zones with equal rules, such as {@code Asia/Kolkata} and {@code Asia/Calcutta}, share an
 * entry.
 *
 * <p><b>Use it</b> to get the entry that {@link VChrono}, {@link ZoneSteps}, {@link LocalSteps} and
 * {@link ZoneTable} take. <b>Do not use it</b> with the array types, which take a {@code ZoneId},
 * or for rules that the caller makes: each distinct set would stay. Those go to
 * {@link ZoneData#build}.
 *
 * <p>Entries are kept until the JVM ends. For the rules of the JVM's own zones their number is
 * bounded by its zone data, since a fixed offset, of which there are many, is built at each call
 * and not kept. An entry that is not {@link ZoneData#served()} is kept too, so its rules are
 * compared with {@code java.time} once. Any number of threads may call.
 *
 * {@snippet :
 * ZoneData zone = Zones.of(ZoneId.of("Asia/Kolkata").getRules());
 * int offsetSeconds = zone.offsetSecondsAt(1_700_000_000L);
 * }
 */
public final class Zones {

  private static final boolean NO_MAP = Faults.is("zones.noMap");
  private static final boolean KEEPS_FIXED = Faults.is("zones.keepsFixed");

  private static final ConcurrentHashMap<ZoneRules, ZoneData> ENTRIES = new ConcurrentHashMap<>();

  private Zones() {}

  /**
   * The entry of {@code rules}, built and checked at the first call for them. A later call hashes
   * the rules, so a caller asks once for a batch and not once for a value.
   */
  public static ZoneData of(ZoneRules rules) {
    Objects.requireNonNull(rules, "rules");
    if (NO_MAP || (rules.isFixedOffset() && !KEEPS_FIXED)) {
      return ZoneData.build(rules);
    }
    return ENTRIES.computeIfAbsent(rules, ZoneData::build);
  }

  /** The number of entries kept. */
  public static int cached() {
    return ENTRIES.size();
  }

  static void clearForTesting() {
    ENTRIES.clear();
  }
}

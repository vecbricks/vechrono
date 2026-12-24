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

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneRules;
import java.time.zone.ZoneRulesProvider;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;

/**
 * The tests' inputs: the zones of the running JVM, the zones known to be hard, and the values at
 * the ends of each shape. No expected result is here, and no count of the JDK's data.
 */
final class Inputs {

  /** 18 hours, the largest offset of a zone, in seconds. */
  static final long MAX_OFFSET = 64_800;

  private Inputs() {}

  /** The version of the time-zone data the running JVM answers from. */
  static String tzdb() {
    return ZoneRulesProvider.getVersions("UTC").lastKey();
  }

  /** The zone ids that share one set of rules; {@code id} is the first of them. */
  record RuleSet(int index, String id, ZoneRules rules, List<String> ids) {}

  private static final List<RuleSet> SETS = readSets();

  /** Every distinct set of rules of the running JVM, in the order of its first id. */
  static List<RuleSet> sets() {
    return SETS;
  }

  private static List<RuleSet> readSets() {
    var byRules = new LinkedHashMap<ZoneRules, List<String>>();
    ZoneId.getAvailableZoneIds().stream().sorted().forEach(id ->
        byRules.computeIfAbsent(ZoneId.of(id).getRules(), rules -> new ArrayList<>()).add(id));
    var sets = new ArrayList<RuleSet>();
    byRules.forEach((rules, ids) ->
        sets.add(new RuleSet(sets.size(), ids.getFirst(), rules, List.copyOf(ids))));
    return List.copyOf(sets);
  }

  /** The zones of {@code hard-cases/zones.txt} that the running JVM has. */
  static List<ZoneId> hardZones() {
    try (InputStream in = Inputs.class.getResourceAsStream("hard-cases/zones.txt")) {
      return hardZones(new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * The zones of a hard-case file's lines, each an id and, after a {@code #}, why it is hard. An
   * id the running JVM does not have is skipped; more than a quarter skipped is a failure, since
   * the file then tests little.
   */
  static List<ZoneId> hardZones(List<String> lines) {
    var zones = new ArrayList<ZoneId>();
    var skipped = new ArrayList<String>();
    for (String line : lines) {
      String id = line.replaceFirst("#.*", "").strip();
      if (id.isEmpty()) {
        continue;
      }
      try {
        zones.add(ZoneId.of(id));
      } catch (DateTimeException e) {
        skipped.add(id);
      }
    }
    int ids = zones.size() + skipped.size();
    assertTrue(ids > 0, "a hard-case file with no zone");
    assertTrue(skipped.size() * 4 <= ids, () -> "more than a quarter skipped: tzdb " + tzdb()
        + " has none of " + skipped + ", of " + ids + " ids");
    return List.copyOf(zones);
  }

  /** First words at the ends of a shape's range and at the calendar's turning points. */
  static long[] ends(Shape shape) {
    LongStream ends = switch (shape) {
      case SECONDS -> LongStream.of(
          Instant.MIN.getEpochSecond(), Instant.MAX.getEpochSecond(),
          LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC),
          LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC) + MAX_OFFSET,
          LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC) - MAX_OFFSET,
          LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC));
      case MICROS, NANOS -> {
        // An arm refuses a range that comes within 36 hours of an end of a long.
        long margin = 2 * MAX_OFFSET * shape.perSecond;
        yield LongStream.concat(
            LongStream.of(Long.MIN_VALUE, Long.MIN_VALUE + 1, Long.MAX_VALUE - 1, Long.MAX_VALUE),
            LongStream.of(Long.MIN_VALUE + margin, Long.MAX_VALUE - margin)
                .flatMap(end -> LongStream.rangeClosed(end - 1, end + 1)));
      }
    };
    // 0001-01-01, 1582-10-15, 1970-01-01, and the first second past the year 9999.
    LongStream turns = LongStream.of(-62_135_596_800L, -12_219_292_800L, 0L, 253_402_300_800L)
        .filter(second -> Math.abs(second) <= Long.MAX_VALUE / shape.perSecond)
        .map(second -> second * shape.perSecond)
        .flatMap(turn -> LongStream.rangeClosed(turn - 1, turn + 1));
    return LongStream.concat(ends, turns).toArray();
  }

  /** Second words at the ends of a shape's range, and at the ends of a microsecond. */
  static long[] secondWords(Shape shape) {
    return LongStream.of(0, 1, 500, 999, 1000, 999_999_999)
        .filter(word -> word < shape.nanosPerUnit)
        .toArray();
  }

  /** From {@code center - halfWidth} to {@code center + halfWidth}, by {@code step}. */
  static long[] around(long center, long halfWidth, long step) {
    return LongStream.iterate(-halfWidth, d -> d <= halfWidth, d -> d + step)
        .map(d -> center + d)
        .toArray();
  }

  /** {@code n} values uniform in {@code [from, until)}. */
  static long[] random(SplittableRandom random, long from, long until, int n) {
    return random.longs(n, from, until).toArray();
  }

  /** All lanes, no lane, and 14 random masks. */
  static List<VectorMask<Long>> masks(VectorSpecies<Long> species, long seed) {
    var random = new SplittableRandom(seed);
    return IntStream.range(0, 16)
        .mapToObj(i -> switch (i) {
          case 0 -> species.maskAll(true);
          case 1 -> species.maskAll(false);
          default -> VectorMask.fromLong(
              species, random.nextLong() >>> (Long.SIZE - species.length()));
        })
        .toList();
  }
}

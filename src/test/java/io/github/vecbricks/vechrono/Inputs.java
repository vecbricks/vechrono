/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.zone.ZoneRulesProvider;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;

/**
 * The tests' inputs: values at the ends of each shape, random ones, and masks. No expected result
 * is here.
 */
final class Inputs {

  /** 18 hours, the largest offset of a zone, in seconds. */
  static final long MAX_OFFSET = 64_800;

  private Inputs() {}

  /** The version of the time-zone data the running JVM answers from. */
  static String tzdb() {
    return ZoneRulesProvider.getVersions("UTC").lastKey();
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

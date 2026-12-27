/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The example of {@code docs/USING.md}, as it is printed there. */
class UsingGuideTest {

  private static final Path GUIDE = Path.of("docs/USING.md");
  private static final Path THIS =
      Path.of("src/test/java/io/github/vecbricks/vechrono/UsingGuideTest.java");
  private static final String FENCE = "```";

  static void hourAndDayStart(
      long[] micros, boolean[] isNull, ZoneId zone, int[] hour, long[] dayStartMicros) {
    int n = micros.length;
    long[] second = new long[n];
    long[] nano = new long[n];
    long[] valid = new long[(n + 63) / 64];             // one bit a row, the lowest bit first
    for (int i = 0; i < n; i++) {
      second[i] = Math.floorDiv(micros[i], 1_000_000L);  // floorDiv, not /: times before 1970
      nano[i] = Math.floorMod(micros[i], 1_000_000L) * 1_000L;
      if (!isNull[i]) {
        valid[i >>> 6] |= 1L << i;
      }
    }
    InstantVector instants = InstantVector.ofEpochSecond(second, nano, valid);
    long[] local = LocalDateTimeVector.ofInstant(instants, zone).secondArray();
    long[] midnight = new long[n];
    for (int i = 0; i < n; i++) {
      long secondOfDay = Math.floorMod(local[i], 86_400L);
      hour[i] = (int) (secondOfDay / 3_600);
      midnight[i] = local[i] - secondOfDay;
    }
    long[] start = LocalDateTimeVector.wrap(midnight, new long[n], valid)
        .atZone(zone)                                   // gaps and overlaps as LocalDateTime
        .toEpochSecond();
    for (int i = 0; i < n; i++) {
      dayStartMicros[i] = start[i] * 1_000_000L;         // means nothing where isNull[i]
    }
  }

  @Test
  @DisplayName("the guide's example is the method this test runs, line for line")
  void sameText() throws IOException {
    String guide = Files.readString(GUIDE);
    String open = FENCE + "java\n";
    int from = guide.indexOf(open) + open.length();
    assertTrue(from >= open.length() && guide.indexOf(open, from) < 0, "one Java block");
    String example = guide.substring(from, guide.indexOf(FENCE, from)).lines()
        .map(line -> line.isEmpty() ? line : "  " + line).collect(Collectors.joining("\n"));
    assertTrue(Files.readString(THIS).contains("\n\n" + example + "\n\n"),
        "the method in this file is not the example of " + GUIDE);
  }

  @Test
  @DisplayName("the guide's example gives getHour and atStartOfDay().atZone(zone), with null rows")
  void sameAsJavaTime() {
    long from = LocalDate.of(1900, 1, 1).toEpochDay() * 86_400_000_000L;
    long to = LocalDate.of(2101, 1, 1).toEpochDay() * 86_400_000_000L;
    SplittableRandom random = new SplittableRandom(89);
    // Midnight is in a gap in Sao Paulo and Beirut, and Apia left out a whole day.
    assertAll(Stream.of("America/New_York", "Asia/Kathmandu", "America/Sao_Paulo",
        "Asia/Beirut", "America/Toronto", "Pacific/Apia", "+05:30").map(ZoneId::of)
        .map(zone -> () -> {
          int n = 20_000;
          long[] micros = random.longs(n, from, to).toArray();
          boolean[] isNull = new boolean[n];
          for (int i = 0; i < n; i += 7) {
            isNull[i] = true;
            micros[i] = i % 2 == 0 ? Long.MIN_VALUE : Long.MAX_VALUE;
          }
          int[] hour = new int[n];
          long[] dayStart = new long[n];
          hourAndDayStart(micros, isNull, zone, hour, dayStart);
          for (int i = 0; i < n; i++) {
            if (isNull[i]) {
              continue;
            }
            LocalDateTime local = LocalDateTime.ofInstant(
                Instant.EPOCH.plus(micros[i], ChronoUnit.MICROS), zone);
            long start = local.toLocalDate().atStartOfDay().atZone(zone).toEpochSecond();
            String row = zone + ", " + micros[i];
            assertEquals(local.getHour(), hour[i], row);
            assertEquals(start * 1_000_000L, dayStart[i], row);
          }
        }));
  }

  @Test
  @DisplayName("the guide and llms.txt name the version that the README's dependency has")
  void sameVersion() throws IOException {
    Matcher readme = Pattern.compile("<version>([^<]+)</version>")
        .matcher(Files.readString(Path.of("README.md")));
    assertTrue(readme.find(), "a version in the README");
    for (Path file : List.of(GUIDE, Path.of("llms.txt"))) {
      Set<String> versions = Pattern.compile("\\b0\\.\\d+\\.\\d+\\b")
          .matcher(Files.readString(file)).results().map(MatchResult::group)
          .collect(Collectors.toSet());
      assertEquals(Set.of(readme.group(1)), versions, file.toString());
    }
  }
}

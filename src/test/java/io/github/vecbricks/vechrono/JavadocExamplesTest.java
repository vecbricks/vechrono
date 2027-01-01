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
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The examples of the Javadoc, as they are printed there: a method for each page. */
class JavadocExamplesTest {

  private static final Path SOURCES = Path.of("src/main/java/io/github/vecbricks/vechrono");
  private static final Path THIS =
      Path.of("src/test/java/io/github/vecbricks/vechrono/JavadocExamplesTest.java");

  /** A public type, top-level or nested, which has a page of its own. */
  private static final Pattern PUBLIC =
      Pattern.compile("(?m)^( {2})?public (final class|enum|record) ");

  static List<String> packagePage() {
    var out = new ArrayList<String>();
    ZoneId zone = ZoneId.of("America/New_York");
    long[] epochMicro = {0L, 0L, 1_700_000_000_000_000L};  // the middle row is null
    long[] valid = {0b101L};                               // one bit a row, the first row lowest
    InstantVector instants = InstantVector.ofEpochMicros(epochMicro, valid);
    LocalDateTimeVector local = LocalDateTimeVector.ofInstant(instants, zone);
    long[] hour = local.getHour();
    long[] bits = local.validArray();                      // null: every row is valid
    for (int i = 0; i < local.length(); i++) {
      boolean isNull = bits != null && (bits[i >>> 6] >>> i & 1) == 0;
      out.add(String.valueOf(isNull ? "null" : hour[i]));  // printed by the page
    }
    return out;
  }

  static long[] instantVector() {
    long[] epochMilli = {0L, 1_700_000_000_123L};
    InstantVector instants = InstantVector.ofEpochMilli(epochMilli);
    InstantVector later = instants.plusSeconds(3_600);
    long[] laterMilli = later.toEpochMilli();
    return laterMilli;
  }

  static long[][] localDateVector() {
    long[] epochDay = {0L, 19_675L};  // 1970-01-01 and 2023-11-14
    LocalDateVector dates = LocalDateVector.ofEpochDay(epochDay);
    long[] midnight = dates.atStartOfDay().toEpochSecond(ZoneOffset.UTC);
    long[] back = dates.atStartOfDay().toLocalDate().toEpochDay();
    return new long[][] {midnight, back};
  }

  static long[][] localDateTimeVector() {
    ZoneId zone = ZoneId.of("Europe/Paris");
    long[] second = {0L, 1_700_000_000L};  // local times, as if at UTC
    long[] nano = {0L, 500L};
    LocalDateTimeVector local = LocalDateTimeVector.wrap(second, nano);
    long[] year = local.getYear();
    long[] epochSecond = local.atZone(zone).toEpochSecond();
    return new long[][] {year, epochSecond};
  }

  static long[] zonedDateTimeVector() {
    ZoneId zone = ZoneId.of("America/New_York");
    // 01:30 on 2023-11-05 comes twice here. The preferred offset 0 is neither, so the earlier.
    long[] local = {1_699_147_800L};
    LocalDateTimeVector times = LocalDateTimeVector.wrap(local, new long[1]);
    ZonedDateTimeVector zoned = ZonedDateTimeVector.ofLocal(times, zone, new long[] {0});
    ZonedDateTimeVector later = zoned.withLaterOffsetAtOverlap();
    long[] offsetSeconds = later.getOffset();
    return offsetSeconds;
  }

  static long[] vChrono() {
    VectorSpecies<Long> species = LongVector.SPECIES_PREFERRED;
    ZoneData zone = Zones.of(ZoneId.of("America/New_York").getRules());
    long[] epochSecond = {1_700_000_000L, 1_710_000_000L, 1_720_000_000L};
    long[] local = new long[epochSecond.length];
    // The least and the greatest value of the array: at most 8 offset changes lie between them.
    ZoneSteps steps = ZoneSteps.of(zone, 1_700_000_000L, 1_720_000_000L);
    int i = 0;
    for (; i < species.loopBound(local.length); i += species.length()) {
      LongVector second = LongVector.fromArray(species, epochSecond, i);
      VChrono.toLocal(second, steps).intoArray(local, i);
    }
    for (; i < local.length; i++) {
      local[i] = VChrono.toLocal(epochSecond[i], zone);
    }
    return local;
  }

  static int zones() {
    ZoneData zone = Zones.of(ZoneId.of("Asia/Kolkata").getRules());
    int offsetSeconds = zone.offsetSecondsAt(1_700_000_000L);
    return offsetSeconds;
  }

  static int zoneData() {
    ZoneRules rules = ZoneRules.of(ZoneOffset.ofHours(2));  // or rules that you made
    ZoneData data = ZoneData.build(rules);
    if (!data.served()) {
      throw new IllegalStateException(data.check().failure());
    }
    int offsetSeconds = data.offsetSecondsAt(1_700_000_000L);
    return offsetSeconds;
  }

  static long zoneSteps() {
    ZoneData zone = Zones.of(ZoneId.of("Europe/Paris").getRules());
    ZoneSteps steps = ZoneSteps.of(zone, 1_700_000_000L, 1_720_000_000L);
    VectorSpecies<Long> species = LongVector.SPECIES_PREFERRED;
    LongVector local = VChrono.toLocal(LongVector.broadcast(species, 1_710_000_000L), steps);
    return local.lane(0);
  }

  static long zoneTable() {
    ZoneData zone = Zones.of(ZoneId.of("Europe/Paris").getRules());
    VectorSpecies<Long> species = LongVector.SPECIES_PREFERRED;
    long second = 946_684_800L;  // 2000-01-01T00:00:00Z
    if (ZoneTable.has(zone)) {
      ZoneTable table = ZoneTable.of(zone);
      if (table.covers(second, second)) {
        int[] scratch = new int[2 * species.length()];
        LongVector instant = LongVector.broadcast(species, second);
        LongVector local = VChrono.toLocal(instant, table, scratch);
        return local.lane(0);
      }
    }
    return 0;
  }

  static long localSteps() {
    ZoneData zone = Zones.of(ZoneId.of("Europe/Paris").getRules());
    LocalSteps steps = LocalSteps.of(zone, Resolve.EARLIER, 1_700_000_000L, 1_720_000_000L);
    VectorSpecies<Long> species = LongVector.SPECIES_PREFERRED;
    LongVector instant = VChrono.toInstant(LongVector.broadcast(species, 1_710_000_000L), steps);
    return instant.lane(0);
  }

  static String check() {
    ZoneData.Check check = Zones.of(ZoneId.of("Europe/Paris").getRules()).check();
    String reason = check.failure();  // null: the entry is served
    return reason;
  }

  static boolean unit() {
    ZoneData zone = Zones.of(ZoneId.of("Europe/Paris").getRules());
    ZoneSteps steps = ZoneSteps.ofMicros(zone, 0L, 1_000_000L);
    boolean micros = steps.unit() == ZoneSteps.Unit.MICROS;
    return micros;
  }

  static long[] resolve() {
    ZoneData zone = Zones.of(ZoneId.of("America/New_York").getRules());
    long local = 1_699_147_800L;  // 01:30 on 2023-11-05, which the zone has twice
    long earlier = VChrono.toInstant(local, zone, Resolve.EARLIER);
    long later = VChrono.toInstant(local, zone, Resolve.LATER);
    return new long[] {earlier, later};
  }

  /** The code of each {@code {@snippet :}} of a source file, without the comment's margin. */
  private static List<String> snippets(Path file) throws IOException {
    var out = new ArrayList<String>();
    StringBuilder code = null;
    int braces = 0;
    for (String line : Files.readAllLines(file)) {
      String text = line.replaceFirst("^\\s*\\*( |$)", "");
      if (code == null) {
        if (text.equals("{@snippet :")) {
          code = new StringBuilder();
          braces = 0;
        }
        continue;
      }
      braces += (int) (text.chars().filter(c -> c == '{').count()
          - text.chars().filter(c -> c == '}').count());
      if (braces < 0) {
        out.add(code.toString());
        code = null;
      } else {
        code.append(text).append('\n');
      }
    }
    return out;
  }

  @Test
  @DisplayName("every public page has an example, and this file holds each one line for line")
  void sameText() throws IOException {
    // In two places a page prints or drops a value that this file has to keep, to check it. Those
    // lines are changed back to the page's text before the comparison.
    String test = Files.readString(THIS)
        .replace("out.add(String.valueOf(isNull ? \"null\" : hour[i]));  // printed by the page",
            "System.out.println(isNull ? \"null\" : hour[i]);")
        .replace("\n        return local.lane(0);", "");
    List<Path> files;
    try (Stream<Path> all = Files.list(SOURCES)) {
      files = all.sorted().toList();
    }
    int pages = 0;
    for (Path file : files) {
      List<String> found = snippets(file);
      long types = file.endsWith("package-info.java")
          ? 1 : PUBLIC.matcher(Files.readString(file)).results().count();
      assertEquals(types, found.size(), "examples in " + file);
      for (String example : found) {
        String indented = example.lines()
            .map(line -> line.isEmpty() ? line : "    " + line)
            .reduce("", (a, b) -> a + "\n" + b);
        assertTrue(test.contains(indented + "\n"), "not in this file: the example of " + file);
        pages++;
      }
    }
    assertEquals(14, pages);
  }

  @Test
  @DisplayName("the examples of the types over arrays give java.time's answers")
  void arraysAsJavaTime() {
    ZoneId newYork = ZoneId.of("America/New_York");
    ZoneId paris = ZoneId.of("Europe/Paris");
    var first = Instant.EPOCH.atZone(newYork);
    var third = Instant.ofEpochSecond(1_700_000_000L).atZone(newYork);
    assertEquals(List.of("" + first.getHour(), "null", "" + third.getHour()), packagePage());
    assertArrayEquals(
        new long[] {3_600_000L, 1_700_003_600_123L}, instantVector());
    LocalDateTime local = LocalDateTime.ofEpochSecond(1_700_000_000L, 500, ZoneOffset.UTC);
    long[][] dates = localDateTimeVector();
    assertArrayEquals(new long[] {1970, local.getYear()}, dates[0]);
    assertEquals(local.atZone(paris).toEpochSecond(), dates[1][1]);
    LocalDate date = LocalDate.of(2023, 11, 14);
    assertArrayEquals(new long[][] {{0, date.atStartOfDay().toEpochSecond(ZoneOffset.UTC)},
        {0, date.toEpochDay()}}, localDateVector());
    LocalDateTime twice = LocalDateTime.ofEpochSecond(1_699_147_800L, 0, ZoneOffset.UTC);
    ZonedDateTime later = twice.atZone(newYork).withLaterOffsetAtOverlap();
    assertArrayEquals(
        new long[] {later.getOffset().getTotalSeconds()}, zonedDateTimeVector());
  }

  @Test
  @DisplayName("the examples of the base level give java.time's answers")
  void baseAsJavaTime() {
    ZoneRules newYork = ZoneId.of("America/New_York").getRules();
    ZoneRules paris = ZoneId.of("Europe/Paris").getRules();
    long[] seconds = {1_700_000_000L, 1_710_000_000L, 1_720_000_000L};
    long[] local = vChrono();
    for (int i = 0; i < seconds.length; i++) {
      assertEquals(seconds[i] + offset(newYork, seconds[i]), local[i]);
    }
    LocalDateTime twice = LocalDateTime.ofEpochSecond(1_699_147_800L, 0, ZoneOffset.UTC);
    var earlier = twice.atZone(ZoneId.of("America/New_York"));
    LocalDateTime inParis =
        LocalDateTime.ofEpochSecond(1_710_000_000L, 0, ZoneOffset.UTC);
    assertAll(
        () -> assertNull(check()),
        () -> assertTrue(unit()),
        () -> assertEquals(19_800, zones()),
        () -> assertEquals(7_200, zoneData()),
        () -> assertEquals(1_710_000_000L + offset(paris, 1_710_000_000L), zoneSteps()),
        () -> assertEquals(946_684_800L + offset(paris, 946_684_800L), zoneTable()),
        () -> assertEquals(
            inParis.atZone(ZoneId.of("Europe/Paris")).toEpochSecond(), localSteps()),
        () -> assertArrayEquals(new long[] {earlier.toEpochSecond(),
            earlier.withLaterOffsetAtOverlap().toEpochSecond()}, resolve()));
  }

  @Test
  @DisplayName("the calls that the pages of the base level name give the same answers")
  void standsFor() {
    ZoneId zone = ZoneId.of("America/Sao_Paulo");
    ZoneRules rules = zone.getRules();
    ZoneData data = Zones.of(rules);
    // Midnight of 2018-11-04 is in a gap there.
    LocalDateTime midnight = LocalDateTime.of(2018, 11, 4, 0, 0);
    long local = midnight.toEpochSecond(ZoneOffset.UTC);
    long end = rules.getTransition(midnight).getInstant().getEpochSecond();
    assertEquals(midnight.toLocalDate().atStartOfDay(zone).toEpochSecond(), end);
    assertEquals(end, VChrono.toInstant(local, data, Resolve.GAP_END));
    LocalSteps steps = LocalSteps.of(data, Resolve.GAP_END, local, local);
    LongVector lanes = LongVector.broadcast(LongVector.SPECIES_PREFERRED, local);
    assertEquals(rules.getTransition(midnight).isGap(), VChrono.insideGap(lanes, steps).allTrue());
    assertEquals(end, VChrono.toInstantGapEnd(lanes, steps).lane(0));

    long from = 1_400_000_000L;
    long until = 1_500_000_000L;  // the zone has changes up to 2019
    var changes = new ArrayList<Long>();
    var offsets = new ArrayList<Integer>();
    offsets.add(offset(rules, from));
    for (var next = rules.nextTransition(Instant.ofEpochSecond(from));
        next.getInstant().getEpochSecond() < until;
        next = rules.nextTransition(next.getInstant())) {
      changes.add(next.getInstant().getEpochSecond());
      offsets.add(offset(rules, next.getInstant().getEpochSecond()));
    }
    assertEquals(changes, Arrays.stream(data.changesAt(from, until)).boxed().toList());
    assertEquals(offsets, Arrays.stream(data.changeOffsets(from, until)).boxed().toList());
    assertEquals(changes.size(), data.changes(from, until - 1));
  }

  private static int offset(ZoneRules rules, long second) {
    return rules.getOffset(Instant.ofEpochSecond(second)).getTotalSeconds();
  }
}

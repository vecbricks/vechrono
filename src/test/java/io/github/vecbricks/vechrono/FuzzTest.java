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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A few cases of the fuzz, so that a night does not start with a program that is broken. */
class FuzzTest {

  private static List<String> run(int status, Consumer<long[]> tamper, String... args)
      throws IOException {
    var bytes = new ByteArrayOutputStream();
    int got = Fuzz.run(new PrintStream(bytes, true, StandardCharsets.UTF_8), tamper, args);
    List<String> lines = bytes.toString(StandardCharsets.UTF_8).lines().toList();
    assertEquals(status, got, () -> String.join("\n", lines));
    return lines;
  }

  @Test
  @DisplayName(
      "500 cases find no mismatch and reach every form, made-up zones and calls that throw")
  void everyForm() throws IOException {
    List<String> lines = run(0, results -> {}, "--seed", "1", "--cases", "500");
    assertEquals("0 mismatches", lines.getLast());
    // Both kinds of zone were checked: some of those made up are served.
    var counts = lines.get(1).split("\\D+");
    assertEquals("500", counts[0]);
    int madeUp = Integer.parseInt(counts[1]);
    assertTrue(madeUp > 100 && madeUp < 400, lines.get(1));
    assertTrue(Integer.parseInt(counts[2]) < madeUp / 2, lines.get(1));
    // The arrays had rows, calls that throw, and each form that finds an offset.
    for (String count : List.of("ROWS", "STEPS", "TABLE", "BLOCKS", "ofLocal ROWS", "ofLocal STEPS",
        "ofLocal TABLE", "ofLocal BLOCKS", "atOverlap ROWS", "atOverlap STEPS", "atOverlap TABLE",
        "atOverlap BLOCKS", "calls that threw", "rows of arrays")) {
      assertTrue(lines.get(1).matches(".*(\\{|, )" + count + "=.*"), lines.get(1));
    }
  }

  @Test
  @DisplayName("one wrong lane is one mismatch, on the console and in the file")
  void aWrongLaneIsFound(@TempDir Path dir) throws IOException {
    var spoiled = new AtomicBoolean();
    Path out = dir.resolve("mismatches/fuzz.txt");
    List<String> lines = run(1, results -> {
      if (!spoiled.getAndSet(true)) {
        results[0]++;
      }
    }, "--seed", "1", "--cases", "50", "--out", out.toString());
    assertEquals("1 mismatches", lines.getLast());
    List<String> written = Files.readAllLines(out);
    assertEquals(3, written.size());
    assertTrue(written.getFirst().contains(", tzdb "), written.getFirst());
    assertTrue(written.get(1).startsWith("--seed 1 --species "), written.get(1));
    assertEquals("1 mismatches", written.getLast());
  }

  /** The options that a mismatch's line starts with are enough to see it again. */
  @Test
  @DisplayName("the options that start a mismatch's line show it again")
  void aCaseIsReplayed() throws IOException {
    Consumer<long[]> wrong = results -> results[results.length - 1]++;
    List<String> lines = run(1, wrong, "--seed", "-5", "--cases", "20", "--species", "128");
    var found = lines.stream().filter(line -> line.startsWith("--seed")).toList();
    // Each part of each case is wrong, and hides no other: 4 of the forms at the least, 9 methods.
    assertTrue(found.size() >= 20 * 11, () -> found.size() + " lines");
    boolean rules = false;
    for (String line : found) {
      rules |= replayed(wrong, line).contains(", then [");
    }
    assertTrue(rules, "no rules of a zone made up");
  }

  /** The line that the options at the start of {@code line} give again, with what it has more. */
  private static String replayed(Consumer<long[]> tamper, String line) throws IOException {
    List<String> again = run(1, tamper, line.substring(0, line.indexOf(':')).split(" "));
    return again.stream().filter(l -> l.startsWith(line)).findFirst()
        .orElseGet(() -> fail(line + "\nis not in\n" + String.join("\n", again)));
  }

  /** The arrays have lengths of their own; all the rest is 64 lanes. */
  @Test
  @DisplayName("the options that start the line of a wrong row of an array show it again")
  void aWrongRowOfAnArrayIsReplayed() throws IOException {
    Consumer<long[]> wrong = results -> results[0] += results.length == 64 ? 0 : 1;
    holdsAndReplays(wrong, "Vector.", false, true);
  }

  /**
   * On a zone of the JDK, or on none: rules made up at random may show more than was planted. With
   * {@code madeUp} it is on such rules, for a fault that no zone of the JDK shows. Few of them do,
   * so there are more cases.
   */
  private static void holdsAndReplays(Consumer<long[]> tamper, String part, boolean madeUp,
      boolean replays) throws IOException {
    List<String> lines = run(1, tamper, "--seed", "1", "--cases", madeUp ? "3000" : "300");
    String line = lines.stream()
        .filter(l -> l.startsWith("--seed") && l.contains(part)
            && l.contains(Fuzz.MADE_UP) == madeUp)
        .findFirst().orElseGet(() -> fail("no mismatch of " + part + " in " + lines));
    if (replays) {
      replayed(tamper, line);
    }
  }

  /** The types over arrays have one width in a JVM, so a case of theirs at another is refused. */
  @Test
  @DisplayName("a case over arrays is refused at another width, and its other forms are not")
  void anArrayIsNotReplayedAtAnotherWidth() throws IOException {
    assumeTrue(Rows.LANES > 2, "a JVM of 128 bits");
    String[] other = {"--seed", "1", "--case", "3", "--species", "128"};
    String message = assertThrows(IllegalArgumentException.class,
        () -> Fuzz.run(System.out, results -> {}, other)).getMessage();
    assertTrue(message.contains("start it with -XX:MaxVectorSize=16"), message);
    var forms = Stream.concat(Stream.of(other), Stream.of("--part", "forms"));
    List<String> lines = run(0, results -> {}, forms.toArray(String[]::new));
    assertTrue(lines.getFirst().contains(" -XX:MaxVectorSize="), lines.getFirst());
  }

  /** Faults that no other part of a case meets first, and what a mismatch of each names. */
  private static final Map<String, String> FAULTS = Map.ofEntries(
      Map.entry("splitNanos.rounded", "splitNanos"),
      Map.entry("splitNanos.lowBitsLost", "splitNanos"),
      Map.entry("rows.unchecked", "InstantVector.ofEpochSecond"),
      Map.entry("rows.tailBitsKept", "the bitmap is"),
      Map.entry("local.offsetAdded", "LocalDateTimeVector.toEpochSecond"),
      Map.entry("local.weekShort", "Weeks"),
      Map.entry("date.weekShort", "LocalDateVector."),
      Map.entry("date.unitUnchecked", "LocalDateVector.until, "),
      Map.entry("local.countUnchecked", "LocalDateTimeVector.until, "),
      Map.entry("calendarUntil.quotientFloored", "LocalDateTimeVector.until, "),
      Map.entry("calendarUntil.aheadLost", "Days until, "),
      Map.entry("calendarUntil.monthsFloored", "Months until, "),
      Map.entry("calendarUntil.eraShort", "Months until, "),
      Map.entry("local.endsUnchecked", "LocalDateTimeVector.ofEpochSecond"),
      Map.entry("offsets.nineChanges", "LocalDateTimeVector.ofInstant"),
      Map.entry("offsets.tableUncovered", "LocalDateTimeVector.ofInstant"),
      Map.entry("offsets.zoneKept", "LocalDateTimeVector.ofInstant"),
      Map.entry("offsets.farUnsearched", "LocalDateTimeVector.ofInstant"),
      Map.entry("offsets.firstBitmap", "LocalDateTimeVector.ofInstant"),
      Map.entry("offsets.wholeBlockUnwritten", "LocalDateTimeVector.ofInstant"),
      Map.entry("instants.nineChanges", "LocalDateTimeVector.atZone"),
      // atZone, ofLocal and the overlap methods all read the table.
      Map.entry("instants.tableUncovered", "DateTimeVector."),
      Map.entry("instants.farUnsearched", "DateTimeVector."),
      Map.entry("instants.preferredInGap", "ZonedDateTimeVector.ofLocal"),
      Map.entry("instants.closeBySteps", "OffsetAtOverlap, "),
      Map.entry("toInstant.gapOffsetBefore", "LocalDateTimeVector.atZone"),
      Map.entry("zoned.offsetLost", "ZonedDateTimeVector.toLocalDateTime"),
      Map.entry("zoned.zoneKept", "ZonedDateTimeVector.getZone"),
      Map.entry("zoned.fieldsAtUtc", "ZonedDateTimeVector.get"));

  /** Runs beside {@link PlantedFaultTest}, in the JVM of each fault. */
  @Test
  @DisplayName("the fuzz finds the planted fault, if it is one of those listed here")
  @Tag("fault")
  void aPlantedFaultIsFound() throws IOException {
    String part = FAULTS.get(Faults.planted());
    assumeTrue(part != null, "a fault of another part");
    // The first zone that a thread asked for stays under this fault, so the case alone differs.
    boolean replays = !Faults.planted().equals("offsets.zoneKept");
    // It needs changes closer than a gap may be long. No zone of the JDK is known to have them.
    boolean madeUp = Faults.planted().equals("instants.closeBySteps");
    holdsAndReplays(results -> {}, part, madeUp, replays);
  }

  /** A case that throws is a mismatch, and the others are still checked. */
  @Test
  @DisplayName("a case that throws is one mismatch, which names the exception")
  void aFailureIsAMismatch() throws IOException {
    var thrown = new AtomicBoolean();
    List<String> lines = run(1, results -> {
      if (!thrown.getAndSet(true)) {
        throw new ArithmeticException("planted");
      }
    }, "--seed", "1", "--cases", "50");
    assertEquals("1 mismatches", lines.getLast());
    assertTrue(lines.stream().anyMatch(line ->
        line.contains("a failure: ") && line.contains("ArithmeticException: planted")),
        lines::toString);
  }

  @Test
  @DisplayName("wrong options are refused")
  void refusals() {
    for (String[] args : new String[][] {{}, {"--seed", "1"}, {"--cases", "1"}, {"--seed"},
        {"--seed", "1", "--form", "table"}, {"--seed", "x", "--cases", "1"},
        {"--seed", "1", "--cases", "1", "--species", "64"},
        {"--seed", "1", "--cases", "1", "--part", "all"}}) {
      assertThrows(IllegalArgumentException.class,
          () -> Fuzz.run(System.out, results -> {}, args));
    }
  }
}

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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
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
  void everyForm() throws IOException {
    List<String> lines = run(0, results -> {}, "--seed", "1", "--cases", "500");
    assertEquals("0 mismatches", lines.getLast());
    // Both kinds of zone were checked: some of those made up are served.
    var counts = lines.get(1).split("\\D+");
    assertEquals("500", counts[0]);
    int madeUp = Integer.parseInt(counts[1]);
    assertTrue(madeUp > 100 && madeUp < 400, lines.get(1));
    assertTrue(Integer.parseInt(counts[2]) < madeUp / 2, lines.get(1));
  }

  @Test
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
    assertEquals(2, written.size());
    assertTrue(written.getFirst().startsWith("--seed 1 --case "), written.getFirst());
    assertEquals("1 mismatches", written.getLast());
  }

  /** The seed and the case in a mismatch's line are enough to see it again. */
  @Test
  void aCaseIsReplayed() throws IOException {
    Consumer<long[]> wrong = results -> results[7]++;
    List<String> lines = run(1, wrong, "--seed", "-5", "--cases", "20");
    String line = lines.stream().filter(l -> l.startsWith("--seed -5 --case 13: "))
        .findFirst().orElseThrow();
    assertTrue(run(1, wrong, "--seed", "-5", "--case", "13").contains(line));
  }

  /** A case that throws is a mismatch, and the others are still checked. */
  @Test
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
  void refusals() {
    for (String[] args : new String[][] {{}, {"--seed", "1"}, {"--cases", "1"}, {"--seed"},
        {"--seed", "1", "--form", "table"}, {"--seed", "x", "--cases", "1"},
        {"--seed", "1", "--cases", "1", "--species", "64"}}) {
      assertThrows(IllegalArgumentException.class,
          () -> Fuzz.run(System.out, results -> {}, args));
    }
  }
}

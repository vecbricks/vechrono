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
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A thin slice of each sweep, so that a night does not start with a program that is broken. */
class SweepTest {

  private static List<String> run(int status, Consumer<long[]> tamper, String... args)
      throws IOException {
    var bytes = new ByteArrayOutputStream();
    int got = Sweep.run(new PrintStream(bytes, true, StandardCharsets.UTF_8), tamper, args);
    List<String> lines = bytes.toString(StandardCharsets.UTF_8).lines().toList();
    assertEquals(status, got, () -> String.join("\n", lines));
    return lines;
  }

  @ParameterizedTest
  @DisplayName("a slice of the sweep finds no mismatch")
  @ValueSource(strings = {"toLocal", "table", "earlier", "later", "gapEnd", "kept", "clock",
      "calendar", "truncated", "zoned", "ofInstant", "atZone"})
  void everyForm(String form) throws IOException {
    List<String> lines =
        run(0, results -> {}, "--form", form, "--shard", "0/64", "--step", "900");
    assertEquals("0 mismatches", lines.getLast());
  }

  @Test
  @DisplayName("the sweep of the arrays answers arrays a block at a time")
  void theArraysTakeBlocks() throws IOException {
    for (String form : List.of("ofInstant", "atZone")) {
      List<String> lines =
          run(0, results -> {}, "--form", form, "--shard", "0/64", "--step", "900");
      assertTrue(lines.stream().anyMatch(line -> line.matches(".*, [1-9]\\d* arrays by blocks")),
          lines::toString);
    }
  }

  @Test
  @DisplayName("one wrong lane is one mismatch, on the console and in the file")
  void aWrongLaneIsFound(@TempDir Path dir) throws IOException {
    var spoiled = new AtomicBoolean();
    Path out = dir.resolve("mismatches/toLocal.txt");
    List<String> lines = run(1, results -> {
      if (!spoiled.getAndSet(true)) {
        results[0]++;
      }
    }, "--form", "toLocal", "--shard", "0/64", "--step", "900", "--out", out.toString());
    assertEquals("1 mismatches", lines.getLast());
    List<String> written = Files.readAllLines(out);
    assertEquals(2, written.size());
    assertTrue(written.getFirst().startsWith("toLocal (2 steps"), written.getFirst());
    assertEquals("1 mismatches", written.getLast());
  }

  /** Compiled code throws an exception with no trace once it has thrown it often. */
  @Test
  @DisplayName("an exception with no stack trace is one mismatch, which says so")
  void aFailureWithNoTraceIsAMismatch() throws IOException {
    var thrown = new AtomicBoolean();
    List<String> lines = run(1, results -> {
      if (!thrown.getAndSet(true)) {
        var failure = new ArrayIndexOutOfBoundsException("planted");
        failure.setStackTrace(new StackTraceElement[0]);
        throw failure;
      }
    }, "--form", "toLocal", "--shard", "0/64", "--step", "900");
    assertEquals("1 mismatches", lines.getLast());
    assertTrue(lines.stream().anyMatch(line -> line.endsWith("planted, with no trace")),
        lines::toString);
  }

  @Test
  @DisplayName("an arm of a form reports at most three mismatches of a zone")
  void oneZoneDoesNotFillTheFile() throws IOException {
    List<String> lines = run(1, results -> results[0]++,
        "--form", "toLocal", "--shard", "0/64", "--step", "900");
    Map<String, Long> ofOne = lines.stream().filter(line -> line.startsWith("toLocal ("))
        .collect(Collectors.groupingBy(line -> line.split(": ")[0], Collectors.counting()));
    assertTrue(ofOne.size() > 20, ofOne::toString);
    ofOne.forEach((armAndZone, n) -> assertTrue(n <= 3, armAndZone));
  }

  /** The zones that do not throw are still swept. */
  @Test
  @DisplayName("an exception is one mismatch, which names it")
  void aFailureIsAMismatch() throws IOException {
    var thrown = new AtomicBoolean();
    List<String> lines = run(1, results -> {
      if (!thrown.getAndSet(true)) {
        throw new ArithmeticException("planted");
      }
    }, "--form", "table", "--shard", "0/64", "--step", "900");
    assertEquals("1 mismatches", lines.getLast());
    assertTrue(lines.stream().anyMatch(line -> line.startsWith("table (a failure) ")
        && line.contains("ArithmeticException: planted")), lines::toString);
  }

  @Test
  @DisplayName("wrong options are refused, and a shard with nothing to check is no success")
  void refusals() throws IOException {
    for (String[] args : new String[][] {{}, {"--form", "both"}, {"--from", "kept"}, {"--form"},
        {"--form", "kept", "--shard", "1/1"}, {"--form", "kept", "--step", "0"},
        {"--form", "kept", "--shard", "3"}, {"--form", "kept", "--species", "64"}}) {
      assertThrows(IllegalArgumentException.class,
          () -> Sweep.run(System.out, results -> {}, args));
    }
    // A shard past the last set checks nothing, which is no success.
    assertTrue(run(1, results -> {}, "--form", "kept", "--shard", "9998/9999")
        .contains("nothing was checked"));
  }
}

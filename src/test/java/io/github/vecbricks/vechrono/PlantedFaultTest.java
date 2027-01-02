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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.opentest4j.AssertionFailedError;

/**
 * The fault runs: for the fault planted in this JVM ({@link Faults}), the checks that must catch
 * it, and the test that requires them to fail.
 *
 * <p>Each test class that owns a fault lists it in {@link #CATCHERS} with the check that must
 * catch it. {@code pom.xml} runs one forked surefire execution per fault with {@code
 * -Dvechrono.fault=<name>} and only the tests tagged {@code fault}, which here is {@link
 * #plantedFaultIsCaught}: it fails unless the check fails. In the normal run, which excludes the
 * tag, {@link #noFaultInTheNormalRun} proves no fault is planted, so the same checks passing there
 * shows that a fault run's failure comes from the fault, and {@link #everyFaultHasAnExecution}
 * proves each listed fault has its execution.
 */
@DisplayName("PlantedFaultTest: the planted faults")
class PlantedFaultTest {

  /** Every fault, with the check that must fail while it is planted. */
  static final Map<String, Executable> CATCHERS = new LinkedHashMap<>();

  static {
    CATCHERS.putAll(HarnessSelfTest.faultCatchers());
    CATCHERS.putAll(ZoneDataTest.faultCatchers());
    CATCHERS.putAll(ZoneDataLocalTest.faultCatchers());
    CATCHERS.putAll(ZonesTest.faultCatchers());
    CATCHERS.putAll(ToLocalTest.faultCatchers());
    CATCHERS.putAll(ToInstantTest.faultCatchers());
    CATCHERS.putAll(ToInstantKeptTest.faultCatchers());
    CATCHERS.putAll(TableTest.faultCatchers());
    CATCHERS.putAll(LocalTableTest.faultCatchers());
    CATCHERS.putAll(PlusNanosTest.faultCatchers());
    CATCHERS.putAll(SplitNanosTest.faultCatchers());
    CATCHERS.putAll(ClockFieldsTest.faultCatchers());
    CATCHERS.putAll(CalendarFieldsTest.faultCatchers());
    CATCHERS.putAll(CalendarSumsTest.faultCatchers());
    CATCHERS.putAll(CalendarUntilTest.faultCatchers());
    CATCHERS.putAll(TruncatedToTest.faultCatchers());
    CATCHERS.putAll(TruncatedToVectorTest.faultCatchers());
    CATCHERS.putAll(TruncatedToZonedTest.faultCatchers());
    CATCHERS.putAll(FormTest.faultCatchers());
    CATCHERS.putAll(EpochUnitsTest.faultCatchers());
    CATCHERS.putAll(InstantVectorTest.faultCatchers());
    CATCHERS.putAll(InstantVectorEpochTest.faultCatchers());
    CATCHERS.putAll(LocalDateTimeVectorSumsTest.faultCatchers());
    CATCHERS.putAll(LocalDateTimeVectorTest.faultCatchers());
    CATCHERS.putAll(LocalDateTimeVectorUntilTest.faultCatchers());
    CATCHERS.putAll(LocalDateVectorSumsTest.faultCatchers());
    CATCHERS.putAll(LocalDateVectorTest.faultCatchers());
    CATCHERS.putAll(LocalDateVectorUntilTest.faultCatchers());
    CATCHERS.putAll(OfInstantTest.faultCatchers());
    CATCHERS.putAll(ZonedDateTimeVectorTest.faultCatchers());
    CATCHERS.putAll(LocalAtZoneTest.faultCatchers());
    CATCHERS.putAll(OfLocalTest.faultCatchers());
    CATCHERS.putAll(OffsetAtOverlapTest.faultCatchers());
    CATCHERS.putAll(ZonedFieldsTest.faultCatchers());
  }

  /**
   * Runs {@code check}, which must fail with an assertion error because a fault is planted, and
   * returns that error so a test can check what it reported.
   */
  static AssertionFailedError assertCaught(String name, Executable check) {
    return assertThrows(
        AssertionFailedError.class, check, "the check did not catch planted fault " + name);
  }

  @Test
  @DisplayName("the check of the planted fault fails while the fault is planted")
  @Tag("fault")
  void plantedFaultIsCaught() throws Throwable {
    String name = Faults.planted();
    if (name == null) {
      fail("a fault run with no fault planted: set -Dvechrono.fault");
    }
    Executable catcher = CATCHERS.get(name);
    if (catcher == null) {
      fail("no check catches planted fault " + name + "; known faults: " + CATCHERS.keySet());
    }
    catcher.execute();
  }

  @Test
  @DisplayName("no fault is planted in the normal run")
  void noFaultInTheNormalRun() {
    assertNull(Faults.planted(), "the normal run plants no fault");
  }

  @Test
  @DisplayName("every fault named in src/main or src/test has a catcher, and no other name has")
  void everyFaultHasACatcher() throws Exception {
    var named = new TreeSet<String>();
    Pattern read = Pattern.compile("Faults\\.is\\(\\s*\"([^\"]*)\"");
    for (String dir : List.of("src/main/java", "src/test/java")) {
      try (var files = Files.walk(Path.of(dir))) {
        for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
          read.matcher(Files.readString(file)).results().forEach(at -> named.add(at.group(1)));
        }
      }
    }
    assertEquals(named, new TreeSet<>(CATCHERS.keySet()));
  }

  @Test
  @DisplayName("every fault has an execution in pom.xml, which fails if it runs no test")
  void everyFaultHasAnExecution() throws Exception {
    String pom = Files.readString(Path.of("pom.xml"));
    for (String name : CATCHERS.keySet()) {
      int at = pom.indexOf("-Dvechrono.fault=" + name + "</argLine>");
      if (at < 0) {
        fail("pom.xml has no surefire execution planting " + name);
      }
      // The execution must also fail when it runs no test, or a mistyped tag makes it pass
      // vacuously, and must take its phase from the property the one-test profile switches off.
      String execution = pom.substring(
          pom.lastIndexOf("<execution>", at), pom.indexOf("</execution>", at));
      if (!execution.contains("<failIfNoTests>true</failIfNoTests>")
          || !execution.contains("<phase>${vechrono.fault.phase}</phase>")) {
        fail("pom.xml's execution planting " + name
            + " lacks <failIfNoTests>true</failIfNoTests> or the vechrono.fault.phase phase");
      }
    }
  }

  @Test
  @DisplayName("assertCaught fails when the check passes")
  void assertCaughtFailsWhenTheCheckPasses() {
    AssertionFailedError e = assertThrows(
        AssertionFailedError.class, () -> assertCaught("selftest.notRead", () -> {}));
    if (!e.getMessage().startsWith("the check did not catch planted fault selftest.notRead")) {
      fail(e.getMessage());
    }
  }
}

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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.function.ObjLongConsumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openjdk.jmh.annotations.Benchmark;

/** Each row of {@link NanosWiderFormsBenchmark} computes what its name says, or declines. */
class NanosWiderFormsBenchmarkTest {

  private static final int SIZE = NanosFormsState.SIZE;

  /** The row of the data that takes the values at the ends of a range. */
  private static final int AT = 5;

  @Test
  @DisplayName("each benchmark row matches java.time")
  void everyRowAnswersAsJavaTime() throws Exception {
    List<Method> rows = rows();
    assertEquals(38, rows.size());
    for (Method row : rows) {
      check(data(), row);
    }
  }

  @Test
  @DisplayName("each benchmark row matches java.time at the edges, sums that end a day included")
  void everyRowAnswersAtTheEdges() throws Exception {
    // The last two and 1:00:01.5 are a day and a nanosecond less than one.
    long[] micros = {0, 0, -1, -1, 1, -86_400_000_000L, -3_600_000_001L, 4_102_444_800_000_000L,
        82_798_500_000L, 82_798_499_999L};
    short[] nanos = {0, 999, 999, 0, 0, 0, 999, 999, 0, 999};
    long[] deltas = {0, 1, -1, 86_400_000_000L, 3_601_500_000L};
    for (Method row : rows()) {
      // The steps of the zone are for the year of the data.
      if (NanosFormsBenchmarkTest.operation(row.getName()).equals("zone")) {
        continue;
      }
      var b = data();
      for (int i = 0; i < 100; i++) {
        b.m[i] = micros[i / 10];
        b.n[i] = nanos[i / 10];
        b.m2[i] = micros[i % 10];
        b.n2[i] = nanos[i % 10];
        b.q[i] = deltas[i % 5];
      }
      b.fillForms();
      check(b, row);
    }
  }

  @Test
  @DisplayName("the local time changes its offset at the nanosecond of each change")
  void theZoneChangesAtItsNanosecond() throws Exception {
    for (Method row : rows()) {
      if (NanosFormsBenchmarkTest.operation(row.getName()).equals("zone")) {
        var b = data();
        long[] changes = {b.microSteps.at0, b.microSteps.at1};
        for (int i = 0; i < 4; i++) {
          b.m[i] = changes[i / 2] - i % 2;
          b.n[i] = (short) (i % 2 * 999);
        }
        check(b, row);
      }
    }
  }

  // The ends are written out: read from the constants, they would move with a wrong one.
  @Test
  @DisplayName("a row outside the range is declined, and the last one inside is not")
  void everyRangeEndsWhereItShould() throws Exception {
    ObjLongConsumer<NanosWiderFormsBenchmark> both = (b, v) -> {
      b.m[AT] = v;
      b.m2[AT] = v;
      b.q[AT] = 0;
    };
    String stored = "chooseSeconds addSeconds microsSeconds";
    ends(stored, -9_223_372_036_854_000_000L, -9_223_372_036_854_000_001L, both);
    ends(stored, 9_223_372_036_853_999_999L, 9_223_372_036_854_000_000L, both);
    ends("truncateSeconds", -9_223_372_036_800_000_000L, -9_223_372_036_800_000_001L, both);
    ends("chainSeconds", 9_223_372_036_798_499_999L, 9_223_372_036_798_500_000L, both);

    String fromTwo = "lessPartsFromSeconds chainPartsFromSeconds";
    String first = "convertSecondsToParts " + fromTwo;
    ends(first, -9_223_372_036_854L, -9_223_372_036_855L, (b, v) -> b.s[AT] = v);
    ends(first, 9_223_372_036_853L, 9_223_372_036_854L, (b, v) -> b.s[AT] = v);
    ends(fromTwo, -9_223_372_036_854L, -9_223_372_036_855L, (b, v) -> b.s2[AT] = v);
    ends(fromTwo, 9_223_372_036_853L, 9_223_372_036_854L, (b, v) -> b.s2[AT] = v);
    ends("chainPartsFromSeconds", 275_807_999, 275_808_000, (b, v) -> {
      b.s[AT] = 9_223_372_033_253L;
      b.s2[AT] = 9_223_372_033_253L;
      b.f[AT] = v;
      b.f2[AT] = v;
    });
    ends("convertSecondsToOneLong", -9_223_372_036L, -9_223_372_037L, (b, v) -> b.s[AT] = v);
    ends("convertSecondsToOneLong", 9_223_372_035L, 9_223_372_036L, (b, v) -> b.s[AT] = v);
  }

  @Test
  @DisplayName("a row of days outside the range is declined, and the last one inside is not")
  void everyRangeOfDaysEndsWhereItShould() throws Exception {
    ObjLongConsumer<NanosWiderFormsBenchmark> both = (b, v) -> {
      b.m[AT] = v;
      b.m2[AT] = v;
      b.q[AT] = 0;
    };
    String stored = "chooseDays addDays microsDays truncateDays";
    ends(stored, -9_223_372_022_400_000_000L, -9_223_372_022_400_000_001L, both);
    ends(stored, 9_223_372_022_399_999_999L, 9_223_372_022_400_000_000L, both);
    ends("chainDays", -9_223_372_026_001_500_000L, -9_223_372_026_001_500_001L, both);
    ends("chainDays", 9_223_372_018_798_499_999L, 9_223_372_018_798_500_000L, both);

    String fromTwo = "lessPartsFromDays chainPartsFromDays";
    String first = "convertDaysToParts " + fromTwo;
    ends(first, -106_751_991, -106_751_992, (b, v) -> b.d[AT] = v);
    ends(first, 106_751_990, 106_751_991, (b, v) -> b.d[AT] = v);
    ends(fromTwo, -106_751_991, -106_751_992, (b, v) -> b.d2[AT] = v);
    ends(fromTwo, 106_751_990, 106_751_991, (b, v) -> b.d2[AT] = v);
    ends("convertDaysToOneLong", -106_751, -106_752, (b, v) -> b.d[AT] = v);
    ends("convertDaysToOneLong", 106_750, 106_751, (b, v) -> b.d[AT] = v);
  }

  // The steps are for 2025, so java.time has other local times there. The offset is -5 hours.
  @Test
  @DisplayName("a local time under the range is declined, and the first one inside is not")
  void theZoneDeclinesUnderTheRange() throws Exception {
    zoneEnds("zoneSeconds", -9_223_372_018_854_000_000L);
    zoneEnds("zoneDays", -9_223_372_004_400_000_000L);
  }

  private static void zoneEnds(String name, long accepted) throws Exception {
    Method row = NanosWiderFormsBenchmark.class.getDeclaredMethod(name);
    var b = data();
    b.m[AT] = accepted;
    assertTrue((long) row.invoke(b) >= 0, name + " declines " + accepted);
    b.m[AT] = accepted - 1;
    assertTrue((long) row.invoke(b) < 0, name + " takes " + (accepted - 1));
  }

  /** Each row named answers for the data with {@code accepted} put in, and not {@code declined}. */
  private static void ends(String names, long accepted, long declined,
      ObjLongConsumer<NanosWiderFormsBenchmark> put) throws Exception {
    for (String name : names.split(" ")) {
      Method row = NanosWiderFormsBenchmark.class.getDeclaredMethod(name);
      var b = data();
      put.accept(b, accepted);
      check(b, row);
      b = data();
      put.accept(b, declined);
      assertTrue((long) row.invoke(b) < 0, name + " takes " + declined);
    }
  }

  private static NanosWiderFormsBenchmark data() {
    var b = new NanosWiderFormsBenchmark();
    b.setUp();
    return b;
  }

  private static List<Method> rows() {
    return Arrays.stream(NanosWiderFormsBenchmark.class.getDeclaredMethods())
        .filter(method -> method.isAnnotationPresent(Benchmark.class)).toList();
  }

  /** Runs a row, which must not decline, and holds each value it stores to {@code java.time}. */
  private static void check(NanosWiderFormsBenchmark b, Method row) throws Exception {
    String name = row.getName();
    String operation = NanosFormsBenchmarkTest.operation(name);
    // The forms that the values arrive in and that a timestamp is stored in.
    String from = name.contains("From") ? name.split("From")[1] : "Parts";
    String to = from;
    if (operation.equals("convert")) {
      String[] forms = name.substring("convert".length()).split("To");
      from = forms[0];
      to = forms[1];
    }
    Arrays.fill(b.out, -1);
    Arrays.fill(b.outNano, (short) -1);
    Arrays.fill(b.outSecond, -1);
    Arrays.fill(b.bits, -1);
    assertTrue((long) row.invoke(b) >= 0, name + " declined its rows");
    for (int i = 0; i < SIZE; i++) {
      Pair value = value(b, from, i);
      Pair other = other(b, from, i);
      String at = name + " row " + i + ": " + value + ", " + other + ", " + b.q[i];
      Object want = NanosFormsBenchmarkTest.expected(operation, value, other, b.q[i]);
      if (want instanceof Pair p) {
        assertEquals(first(to, p), b.out[i], at);
        if (!to.equals("OneLong")) {
          assertEquals(second(to, p), to.equals("Parts") ? b.outNano[i] : b.outSecond[i], at);
        }
      } else if (want instanceof Boolean) {
        assertEquals(want, (b.bits[i >>> 6] >>> i & 1) == 1, at);
      } else {
        assertEquals(want, b.out[i], at);
      }
    }
  }

  private static Pair value(NanosWiderFormsBenchmark b, String form, int i) {
    return switch (form) {
      case "Parts" -> Shape.MICROS.pair(b.m[i], b.n[i]);
      case "OneLong" -> Shape.NANOS.pair(b.x[i], 0);
      case "Seconds" -> new Pair(b.s[i], b.f[i]);
      case "Days" -> ofDay(b.d[i], b.t[i]);
      default -> throw new IllegalArgumentException("no such form: " + form);
    };
  }

  private static Pair other(NanosWiderFormsBenchmark b, String form, int i) {
    return switch (form) {
      case "Parts" -> Shape.MICROS.pair(b.m2[i], b.n2[i]);
      case "OneLong" -> Shape.NANOS.pair(b.x2[i], 0);
      case "Seconds" -> new Pair(b.s2[i], b.f2[i]);
      case "Days" -> ofDay(b.d2[i], b.t2[i]);
      default -> throw new IllegalArgumentException("no such form: " + form);
    };
  }

  private static Pair ofDay(long day, long nano) {
    return new Pair(day * 86_400 + nano / 1_000_000_000, nano % 1_000_000_000);
  }

  private static long first(String form, Pair p) {
    return switch (form) {
      case "Parts" -> Shape.MICROS.first(p);
      case "OneLong" -> Shape.NANOS.first(p);
      case "Seconds" -> p.seconds();
      case "Days" -> Math.floorDiv(p.seconds(), 86_400L);
      default -> throw new IllegalArgumentException("no such form: " + form);
    };
  }

  private static long second(String form, Pair p) {
    return switch (form) {
      case "Parts" -> Shape.MICROS.second(p);
      case "Seconds" -> p.nanos();
      case "Days" -> Math.floorMod(p.seconds(), 86_400L) * 1_000_000_000 + p.nanos();
      default -> throw new IllegalArgumentException("no such form: " + form);
    };
  }
}

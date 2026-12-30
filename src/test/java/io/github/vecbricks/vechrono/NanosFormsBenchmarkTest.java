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
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.ObjLongConsumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openjdk.jmh.annotations.Benchmark;

/** Each row of {@link NanosFormsBenchmark} computes what its name says, or declines. */
class NanosFormsBenchmarkTest {

  private static final int SIZE = NanosFormsState.SIZE;

  /** The row of the data that takes the values at the ends of a range. */
  private static final int AT = 5;

  @Test
  @DisplayName("each benchmark row matches java.time")
  void everyRowAnswersAsJavaTime() throws Exception {
    List<Method> rows = rows();
    assertEquals(36, rows.size());
    for (Method row : rows) {
      check(data(), row);
    }
  }

  @Test
  @DisplayName("the data has ties, borrows, sums past an hour and both offsets of the zone")
  void theDataReachesEachCase() {
    var b = data();
    assertEquals(2, b.microSteps.count());
    Set<String> seen = new TreeSet<>();
    Set<Long> offsets = new TreeSet<>();
    for (int i = 0; i < SIZE; i++) {
      Pair value = Shape.MICROS.pair(b.m[i], b.n[i]);
      Pair other = Shape.MICROS.pair(b.m2[i], b.n2[i]);
      if (b.m[i] == b.m2[i]) {
        seen.add(b.n[i] == b.n2[i] ? "equal" : "equal in the first word alone");
      }
      if (b.m2[i] == b.m[i] + 1 && b.n[i] > b.n2[i]) {
        seen.add("a borrow");
      }
      seen.add("less: " + expected("less", value, other, 0));
      if (!expected("truncate", value, other, 0).equals(
          expected("truncate", (Pair) expected("add", value, other, b.q[i]), other, 0))) {
        seen.add("another hour");
      }
      offsets.add(Oracle.toLocal(ToLocalBenchmark.ZONE, value).seconds() - value.seconds());
    }
    assertEquals(Set.of("equal", "equal in the first word alone", "a borrow", "less: true",
        "less: false", "another hour"), seen);
    assertEquals(2, offsets.size());
  }

  @Test
  @DisplayName("each benchmark row matches java.time at the edges")
  void everyRowAnswersAtTheEdges() throws Exception {
    long[] micros = {0, 0, -1, -1, 1, -86_400_000_000L, -3_600_000_001L, 4_102_444_800_000_000L};
    short[] nanos = {0, 999, 999, 0, 0, 0, 999, 999};
    long[] deltas = {0, 1, -1, 86_400_000_000L};
    for (Method row : rows()) {
      // The steps of the zone are for the year of the data.
      if (operation(row.getName()).equals("zone")) {
        continue;
      }
      var b = data();
      for (int i = 0; i < 64; i++) {
        b.m[i] = micros[i / 8];
        b.n[i] = nanos[i / 8];
        b.m2[i] = micros[i % 8];
        b.n2[i] = nanos[i % 8];
        b.x[i] = b.m[i] * 1000 + b.n[i];
        b.x2[i] = b.m2[i] * 1000 + b.n2[i];
        b.q[i] = deltas[i % 4];
      }
      check(b, row);
    }
  }

  // The ends are written out: read from the constants, they would move with a wrong one.
  @Test
  @DisplayName("a row outside the range is declined, and the last one inside is not")
  void everyRangeEndsWhereItShould() throws Exception {
    ends("addParts addPartsScalar", Long.MAX_VALUE - 1, Long.MAX_VALUE, (b, v) -> {
      b.m[AT] = v;
      b.q[AT] = 1;
    });
    ends("truncateParts truncatePartsScalar", -9_223_372_036_800_000_000L,
        -9_223_372_036_800_000_001L, (b, v) -> b.m[AT] = v);
    ends("chainParts chainPartsScalar", 9_223_372_033_253_275_807L, 9_223_372_033_253_275_808L,
        (b, v) -> {
          b.m[AT] = v;
          b.m2[AT] = v;
        });

    String fromTwo = "lessOneLong chooseOneLong chainOneLong"
        + " lessOneLongScalar chooseOneLongScalar chainOneLongScalar";
    window("convertPartsToOneLong " + fromTwo, (b, v) -> b.m[AT] = v);
    window(fromTwo, (b, v) -> b.m2[AT] = v);
    String add = "addOneLong addOneLongScalar";
    window(add, (b, v) -> {
      b.m[AT] = v;
      b.q[AT] = 0;
    });
    window(add, (b, v) -> {
      b.m[AT] = 0;
      b.n[AT] = 0;
      b.q[AT] = v;
    });
    ends(add, 0, 1, (b, v) -> {
      b.m[AT] = 9_223_372_036_854_774L;
      b.n[AT] = 999;
      b.q[AT] = v;
    });

    ends("chainOneLong chainOneLongScalar", 807, 808, (b, v) -> {
      b.m[AT] = 9_223_368_435_354_775L;
      b.m2[AT] = 9_223_368_435_354_775L;
      b.n[AT] = (short) v;
      b.n2[AT] = (short) v;
    });
    ObjLongConsumer<NanosFormsBenchmark> both = (b, v) -> {
      b.x[AT] = v;
      b.x2[AT] = v;
    };
    ends("chainOneLongFromOneLong", 9_223_368_435_354_775_807L, 9_223_368_435_354_775_808L, both);
    ends("chainPartsFromOneLong", 9_223_369_198_499_999_999L, 9_223_369_198_500_000_000L, both);
  }

  /** Both ends of the microseconds whose nanoseconds are a long. */
  private static void window(String names, ObjLongConsumer<NanosFormsBenchmark> put)
      throws Exception {
    ends(names, -9_223_372_036_854_775L, -9_223_372_036_854_776L, put);
    ends(names, 9_223_372_036_854_774L, 9_223_372_036_854_775L, put);
  }

  /** Each row named answers for the data with {@code accepted} put in, and not {@code declined}. */
  private static void ends(String names, long accepted, long declined,
      ObjLongConsumer<NanosFormsBenchmark> put) throws Exception {
    for (String name : names.split(" ")) {
      Method row = NanosFormsBenchmark.class.getDeclaredMethod(name);
      var b = data();
      put.accept(b, accepted);
      check(b, row);
      b = data();
      put.accept(b, declined);
      assertTrue((long) row.invoke(b) < 0, name + " takes " + declined);
    }
  }

  private static NanosFormsBenchmark data() {
    var b = new NanosFormsBenchmark();
    b.setUp();
    return b;
  }

  private static List<Method> rows() {
    return Arrays.stream(NanosFormsBenchmark.class.getDeclaredMethods())
        .filter(method -> method.isAnnotationPresent(Benchmark.class)).toList();
  }

  /** The lower-case word that a row's name starts with. */
  private static String operation(String name) {
    return name.split("(?=[A-Z])")[0];
  }

  /** Runs a row, which must not decline, and holds each value it stores to {@code java.time}. */
  private static void check(NanosFormsBenchmark b, Method row) throws Exception {
    String name = row.getName();
    boolean arrivesAsOneLong = name.endsWith("FromOneLong") || name.equals("convertOneLongToParts");
    boolean storesOneLong = name.endsWith("FromOneLong") || name.endsWith("ToOneLong");
    Shape stored = storesOneLong ? Shape.NANOS : Shape.MICROS;
    Arrays.fill(b.out, -1);
    Arrays.fill(b.outNano, (short) -1);
    Arrays.fill(b.bits, -1);
    assertTrue((long) row.invoke(b) >= 0, name + " declined its rows");
    for (int i = 0; i < SIZE; i++) {
      Pair value = arrivesAsOneLong ? Shape.NANOS.pair(b.x[i], 0)
          : Shape.MICROS.pair(b.m[i], b.n[i]);
      Pair other = arrivesAsOneLong ? Shape.NANOS.pair(b.x2[i], 0)
          : Shape.MICROS.pair(b.m2[i], b.n2[i]);
      String at = name + " row " + i + ": " + value + ", " + other + ", " + b.q[i];
      Object want = expected(operation(name), value, other, b.q[i]);
      if (want instanceof Pair p) {
        assertEquals(stored.first(p), b.out[i], at);
        if (stored.hasSecondWord()) {
          assertEquals(stored.second(p), b.outNano[i], at);
        }
      } else if (want instanceof Boolean) {
        assertEquals(want, (b.bits[i >>> 6] >>> i & 1) == 1, at);
      } else {
        assertEquals(want, b.out[i], at);
      }
    }
  }

  /** A {@code Pair} for a timestamp, a {@code Long} for a number, a {@code Boolean} for a test. */
  private static Object expected(String operation, Pair a, Pair b, long q) {
    boolean less = a.instant().isBefore(b.instant());
    Pair chosen = less ? a : b;
    return switch (operation) {
      case "copy", "convert" -> a;
      case "less" -> less;
      case "choose" -> chosen;
      case "add" -> Pair.of(a.instant().plus(q, ChronoUnit.MICROS));
      case "hour" -> (long) a.local().getHour();
      case "second" -> a.local().getSecond() * 1_000_000_000L + a.local().getNano();
      case "year" -> (long) a.local().getYear();
      case "truncate" -> Pair.of(a.instant().truncatedTo(ChronoUnit.HOURS));
      case "zone" -> Oracle.toLocal(ToLocalBenchmark.ZONE, a);
      case "micros" -> Shape.MICROS.first(a);
      case "chain" -> Pair.of(chosen.instant().plusNanos(3_601_500_000_000L)
          .truncatedTo(ChronoUnit.HOURS));
      default -> throw new IllegalArgumentException("no such operation: " + operation);
    };
  }
}

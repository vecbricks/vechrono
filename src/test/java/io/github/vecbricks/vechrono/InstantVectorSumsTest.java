/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static io.github.vecbricks.vechrono.InstantVectorTest.LENGTHS;
import static io.github.vecbricks.vechrono.InstantVectorTest.MAX;
import static io.github.vecbricks.vechrono.InstantVectorTest.MIN;
import static io.github.vecbricks.vechrono.InstantVectorTest.SECOND;
import static io.github.vecbricks.vechrono.InstantVectorTest.bitmaps;
import static io.github.vecbricks.vechrono.InstantVectorTest.check;
import static io.github.vecbricks.vechrono.InstantVectorTest.on;
import static io.github.vecbricks.vechrono.InstantVectorTest.over;
import static io.github.vecbricks.vechrono.InstantVectorTest.refused;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.vecbricks.vechrono.InstantVectorTest.Method;
import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.SplittableRandom;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.openjdk.jmh.annotations.Benchmark;

/** The sums of {@link InstantVector} against {@code Instant}, row by row. */
@DisplayName("InstantVectorSumsTest: the sums of InstantVector")
class InstantVectorSumsTest {

  /** Every method that adds to {@code in}, whose second bitmap is {@code valid}. */
  private static List<Method> sums(
      InstantVector in, long delta, long[] deltas, long[] valid) {
    long[] s = in.getEpochSecond();
    long[] n = in.getNano();
    IntFunction<String> start = i -> s[i] + " s and " + n[i] + " ns, plus ";
    IntFunction<Instant> row = i -> Instant.ofEpochSecond(s[i], n[i]);
    return List.of(
        new Method("plusSeconds(long)",
            to -> to == null ? in.plusSeconds(delta) : in.plusSeconds(delta, to),
            i -> start.apply(i) + delta + " s", i -> row.apply(i).plusSeconds(delta)),
        new Method("plusNanos(long)",
            to -> to == null ? in.plusNanos(delta) : in.plusNanos(delta, to),
            i -> start.apply(i) + delta + " ns", i -> row.apply(i).plusNanos(delta)),
        new Method("plusSeconds(long[])",
            to -> valid == null
                ? to == null ? in.plusSeconds(deltas) : in.plusSeconds(deltas, to)
                : to == null ? in.plusSeconds(deltas, valid) : in.plusSeconds(deltas, valid, to),
            i -> start.apply(i) + deltas[i] + " s", i -> row.apply(i).plusSeconds(deltas[i])),
        new Method("plusNanos(long[])",
            to -> valid == null
                ? to == null ? in.plusNanos(deltas) : in.plusNanos(deltas, to)
                : to == null ? in.plusNanos(deltas, valid) : in.plusNanos(deltas, valid, to),
            i -> start.apply(i) + deltas[i] + " ns", i -> row.apply(i).plusNanos(deltas[i])));
  }

  @Test
  @DisplayName("the sums match Instant across lengths and bitmaps, into the receiver too")
  void sumsAtEveryLength() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int length : LENGTHS) {
      for (long[] a : bitmaps(random, length)) {
        for (long[] b : bitmaps(random, length)) {
          for (long most : new long[] {1L << 33, Long.MAX_VALUE}) {
            long[] s = random.longs(length, -(1L << 40), 1L << 40).toArray();
            long[] n = random.longs(length, 0, SECOND).toArray();
            var in = over(s, n, a);
            long[] deltas = random.longs(length, -most, most).toArray();
            for (int m = 0; m < 4; m++) {
              var results = new ArrayList<InstantVector>();
              results.add(null);
              results.add(InstantVector.wrap(new long[length], new long[length]));
              results.add(over(new long[length], new long[length], new long[(length + 63) / 64]));
              for (InstantVector to : results) {
                check(sums(in, deltas.length == 0 ? 5 : deltas[0], deltas, b).get(m), length, a,
                    m < 2 ? null : b, to);
              }
              // Into itself, over copies, since it changes them.
              var self = InstantVector.wrap(s.clone(), n.clone(), a == null ? null : a.clone());
              check(sums(self, deltas.length == 0 ? 5 : deltas[0], deltas, b).get(m), length,
                  a == null ? null : a.clone(), m < 2 ? null : b, self);
            }
          }
        }
      }
    }
  }

  /** Values on and beside both ends, with deltas that stay, leave by one, and overflow a long. */
  @Test
  @DisplayName("the first row whose sum Instant refuses throws, and its exception names the row")
  void firstRowThatThrows() {
    long[] deltas = {0, 1, -1, 2, -2, SECOND - 1, SECOND, SECOND + 1, -SECOND, 1 - SECOND,
        MAX - MIN, MIN - MAX, MAX - MIN + 1, MIN - MAX - 1, Long.MAX_VALUE, Long.MIN_VALUE};
    int length = 21;
    for (int at : new int[] {0, 5, 17, 20}) {
      for (long s : new long[] {MIN, MIN + 1, MIN + 9_223_372_037L, 0, MAX - 9_223_372_037L,
          MAX - 1, MAX}) {
        for (long n : new long[] {0, 1, SECOND - 1}) {
          for (long delta : deltas) {
            long[] seconds = new long[length];
            long[] nanos = new long[length];
            long[] each = new long[length];
            // A second row that throws, after the first.
            for (int i : new int[] {at, length - 1}) {
              seconds[i] = s;
              nanos[i] = n;
              each[i] = delta;
            }
            var in = InstantVector.wrap(seconds, nanos);
            for (Method method : sums(in, delta, each, null)) {
              check(method, length, null, null, null);
              check(method, length, null, null,
                  InstantVector.wrap(new long[length], new long[length]));
            }
          }
        }
      }
    }
  }

  /** A sum has a bitmap of its own; one into the receiver clears what is past the rows. */
  @Test
  @DisplayName("a sum has a bitmap of its own, and one into the receiver clears bits past the rows")
  void bitmapsAreNotShared() {
    long[] valid = {5, 7};
    var in = InstantVector.wrap(new long[3], new long[3], valid);
    var sum = in.plusSeconds(1);
    sum.validArray()[0] = 0;
    assertArrayEquals(new long[] {5, 7}, valid);
    in.plusSeconds(1, in);
    assertArrayEquals(new long[] {5, 0}, valid);
    var none = InstantVector.wrap(new long[3], new long[3]);
    assertNull(none.plusNanos(1).validArray());
    // A result that has a bitmap gets every row when the inputs have.
    none.plusNanos(1, sum);
    assertArrayEquals(new long[] {7}, sum.validArray());
  }

  @Test
  @DisplayName("the benchmark's rows add as Instant does")
  void theBenchmarksRowsAdd() throws ReflectiveOperationException {
    var methods = Arrays.stream(InstantVectorBenchmark.class.getDeclaredMethods())
        .filter(method -> method.isAnnotationPresent(Benchmark.class)).toList();
    assertEquals(6, methods.size());
    for (String rows : List.of("all", "most")) {
      var benchmark = new InstantVectorBenchmark();
      benchmark.rows = rows;
      benchmark.setUp();
      long[] delta = benchmark.delta;
      for (var method : methods) {
        String name = method.getName();
        IntFunction<Instant> sum = i -> {
          Instant in = benchmark.instants[i];
          return in == null ? null : switch (name) {
            case "plusNanosOfInstants", "plusNanosNewResult", "plusNanosPreferred" ->
                in.plusNanos(delta[i]);
            case "plusSecondsPreferred" -> in.plusSeconds(delta[i]);
            case "plusOneDeltaPreferred" -> in.plusNanos(1_500_000_000);
            case "ofEpochSecondPreferred" -> Instant.ofEpochSecond(in.getEpochSecond(), delta[i]);
            default -> throw new AssertionError("no sum for " + name);
          };
        };
        Object got = method.invoke(benchmark);
        assertArrayEquals(
            IntStream.range(0, InstantVectorBenchmark.SIZE).mapToObj(sum).toArray(),
            got instanceof InstantVector vector ? instants(vector) : (Instant[]) got,
            name + " " + rows);
      }
    }
  }

  private static Instant[] instants(InstantVector in) {
    return IntStream.range(0, in.length()).mapToObj(i -> !on(in.validArray(), i) ? null
        : Instant.ofEpochSecond(in.secondArray()[i], in.nanoArray()[i])).toArray(Instant[]::new);
  }

  /**
   * A call into a result that is there makes no object. What C2 makes of the loops after long runs
   * is for {@code bench/alloc-check.py}.
   */
  @Test
  @DisplayName("the sums and ofEpochSecond into a given result allocate nothing after warm-up")
  @Tag("alone")
  void aCallAllocatesNothing() {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    assumeTrue(bean.isThreadAllocatedMemorySupported());
    long id = Thread.currentThread().threadId();
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int length : new int[] {4096, 67}) {
      long[] s = random.longs(length, -(1L << 33), 1L << 33).toArray();
      long[] n = random.longs(length, 0, SECOND).toArray();
      long[] deltas = random.longs(length, -(1L << 50), 1L << 50).toArray();
      var in = InstantVector.wrap(s, n);
      var to = InstantVector.wrap(new long[length], new long[length]);
      // The longest loop first: what has run before it changes what C2 inlines.
      var calls = new LinkedHashMap<String, Runnable>();
      calls.put("plusNanos(long[])", () -> in.plusNanos(deltas, to));
      calls.put("ofEpochSecond", () -> InstantVector.ofEpochSecond(s, deltas, to));
      calls.put("plusNanos(long)", () -> in.plusNanos(7, to));
      calls.put("plusSeconds(long[])", () -> in.plusSeconds(deltas, to));
      calls.put("plusSeconds(long)", () -> in.plusSeconds(7, to));
      calls.forEach((name, call) -> {
        // The JIT compiles beside this thread, so the calls run until it is done or time is up.
        long until = System.nanoTime() + 5_000_000_000L;
        long allocated;
        do {
          long before = bean.getThreadAllocatedBytes(id);
          for (int i = 0; i < 1000; i++) {
            call.run();
          }
          allocated = bean.getThreadAllocatedBytes(id) - before;
        } while (allocated > 8192 && System.nanoTime() < until);
        assertTrue(allocated <= 8192,
            name + " of " + length + " rows: 1000 calls allocated " + allocated);
      });
    }
  }

  @Test
  @DisplayName("results, deltas and bitmaps of another length are refused")
  void lengthsMustAgree() {
    var in = InstantVector.wrap(new long[65], new long[65]);
    var other = InstantVector.wrap(new long[64], new long[64]);
    Class<IllegalArgumentException> e = IllegalArgumentException.class;
    refused("result has 64 rows, not 65", e, () -> in.plusSeconds(1, other));
    refused("result has 64", e, () -> in.plusNanos(1, other));
    refused("result has 64", e, () -> in.plusSeconds(new long[65], other));
    refused("result has 64", e, () -> in.plusNanos(new long[65], other));
    refused("the delta has 64", e, () -> in.plusSeconds(new long[64]));
    refused("the delta has 66", e, () -> in.plusNanos(new long[66]));
    String bitmap = "a bitmap of 1 longs for 65 rows, which need 2";
    refused(bitmap, e, () -> in.plusSeconds(new long[65], new long[1]));
    refused(bitmap, e, () -> in.plusNanos(new long[65], new long[1]));
  }
}

/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.function.Supplier;
import java.util.stream.LongStream;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** {@link VChrono#splitNanos} and its other word, against {@code Instant.ofEpochSecond}. */
class SplitNanosTest {

  private static final long SECOND = 1_000_000_000;

  /** The seconds at the ends of a long of nanoseconds. */
  private static final long MOST = Long.MAX_VALUE / SECOND;

  static Map<String, Executable> faultCatchers() {
    var species = LongVector.SPECIES_PREFERRED;
    var catchers = new LinkedHashMap<String, Executable>();
    for (String fault : List.of("splitNanos.rounded", "splitNanos.lowBitsLost")) {
      catchers.put(fault, () -> PlantedFaultTest.assertCaught(fault, () -> edgesBody(species)));
    }
    return catchers;
  }

  /** Compares both words with {@code Instant}'s, which splits an adjustment of any size. */
  private static void check(VectorSpecies<Long> species, long[] nanos) {
    int n = Math.ceilDiv(nanos.length, species.length()) * species.length();
    long[] in = Arrays.copyOf(nanos, n);
    long[] second = new long[n];
    long[] nano = new long[n];
    for (int i = 0; i < n; i += species.length()) {
      var x = LongVector.fromArray(species, in, i);
      var seconds = VChrono.splitNanos(x);
      seconds.intoArray(second, i);
      VChrono.splitNanosNano(x, seconds).intoArray(nano, i);
    }
    Instant[] want = Arrays.stream(in).mapToObj(x -> Instant.ofEpochSecond(0, x))
        .toArray(Instant[]::new);
    assertArrayEquals(Arrays.stream(want).mapToLong(Instant::getEpochSecond).toArray(), second);
    assertArrayEquals(Arrays.stream(want).mapToLong(Instant::getNano).toArray(), nano);
  }

  /** Counts beside a whole second and beside a half, where the estimate may round either way. */
  private static void edgesBody(VectorSpecies<Long> species) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    long[] seconds = LongStream.concat(
        LongStream.of(-MOST, -MOST + 1, -2, -1, 0, 1, 2, MOST - 1),
        random.longs(2000, -MOST, MOST)).toArray();
    long[] beside = {-1025, -513, -512, -511, -2, -1, 0, 1, 2, 511, 512, 513, 1025};
    check(species, Arrays.stream(seconds).flatMap(s -> Arrays.stream(beside)
        .flatMap(b -> LongStream.of(s * SECOND + b, s * SECOND + SECOND / 2 + b))).toArray());
  }

  @ParameterizedTest
  @DisplayName("counts beside a whole and a half second split as Instant splits them")
  @EnumSource(VectorWidth.class)
  void edges(VectorWidth width) {
    edgesBody(width.species());
  }

  /** Beside the ends of a long and each power of two, where the double of a count is coarser. */
  @ParameterizedTest
  @DisplayName("counts beside powers of two and the ends of a long split as Instant splits them")
  @EnumSource(VectorWidth.class)
  void powersOfTwo(VectorWidth width) {
    check(width.species(), LongStream.range(0, 64).flatMap(bit -> LongStream.rangeClosed(-600, 600)
        .flatMap(b -> LongStream.of((1L << bit) + b, -(1L << bit) + b))).toArray());
  }

  @ParameterizedTest
  @DisplayName("random counts of every size split as Instant splits them")
  @EnumSource(VectorWidth.class)
  void randomCounts(VectorWidth width) {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    check(width.species(), random.longs(1 << 18).map(x -> x >> random.nextInt(64)).toArray());
  }

  @Test
  @DisplayName("the benchmark's vector rows split as its scalar row does")
  void theBenchmarksRowsSplitTheSame() {
    var benchmark = new SplitNanosBenchmark();
    benchmark.setUp();
    benchmark.floorDivAndMod();
    long[] seconds = benchmark.out.clone();
    long[] nanos = benchmark.outNano.clone();
    for (var row : List.<Supplier<long[]>>of(
        benchmark::splitNanos256, benchmark::splitNanosPreferred)) {
      Arrays.fill(benchmark.out, 7);
      Arrays.fill(benchmark.outNano, -1);
      row.get();
      assertArrayEquals(seconds, benchmark.out);
      assertArrayEquals(nanos, benchmark.outNano);
    }
  }

  @Test
  @DisplayName("each null argument is refused by its name")
  void refusals() {
    LongVector x = LongVector.zero(LongVector.SPECIES_PREFERRED);
    isNull("nanos", () -> VChrono.splitNanos(null));
    isNull("nanos", () -> VChrono.splitNanosNano(null, x));
    isNull("second", () -> VChrono.splitNanosNano(x, null));
  }

  private static void isNull(String name, Executable call) {
    assertEquals(name, assertThrows(NullPointerException.class, call).getMessage());
  }
}

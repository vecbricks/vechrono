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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.LongStream;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.openjdk.jmh.annotations.Benchmark;

/** Each form of {@link ClockForms}, and each row of its benchmark, against {@code java.time}. */
class ClockFormsBenchmarkTest {

  private static final Pattern NAME = Pattern.compile("(day|hour|minute|second)"
      + "(Micros|MicroOfDay|NanoOfDay)(Today|Halves|Doubles|HalfFirst|Scalar|JavaTime)");

  private static final long DAY = 86_400_000_000L;

  /** The field that a form or a row is named after, of one value. */
  private static long expected(Matcher name, long value) {
    if (name.group(2).equals("Micros")) {
      LocalDateTime local = Shape.MICROS.pair(value, 0).local();
      return switch (name.group(1)) {
        case "day" -> local.toLocalDate().toEpochDay();
        case "hour" -> local.getHour();
        case "minute" -> local.getMinute();
        default -> local.getSecond();
      };
    }
    LocalTime time = LocalTime.ofNanoOfDay(
        name.group(2).equals("NanoOfDay") ? value : Math.multiplyExact(value, 1000L));
    return switch (name.group(1)) {
      case "hour" -> time.getHour();
      case "minute" -> time.getMinute();
      default -> time.getSecond();
    };
  }

  private static Matcher named(Method method) {
    Matcher name = NAME.matcher(method.getName());
    assertTrue(name.matches(), method::getName);
    return name;
  }

  private static List<Method> forms(String values) {
    return Arrays.stream(ClockForms.class.getDeclaredMethods())
        .filter(method -> {
          Matcher name = NAME.matcher(method.getName());
          return name.matches() && name.group(2).equals(values);
        }).toList();
  }

  /** Each form of these values, padded to whole vectors with the first of them. */
  private static void check(VectorSpecies<Long> species, String values, long[] some)
      throws Exception {
    long[] in = Arrays.copyOf(
        some, Math.ceilDiv(some.length, species.length()) * species.length());
    Arrays.fill(in, some.length, in.length, some[0]);
    for (Method form : forms(values)) {
      Matcher name = named(form);
      long[] got = new long[in.length];
      for (int i = 0; i < in.length; i += species.length()) {
        ((LongVector) form.invoke(null, LongVector.fromArray(species, in, i))).intoArray(got, i);
      }
      assertArrayEquals(
          Arrays.stream(in).map(x -> expected(name, x)).toArray(), got, form::getName);
    }
  }

  /** The first and the last unit of every second of a day that starts at {@code start}. */
  private static LongStream seconds(long start, long perSecond) {
    return LongStream.range(0, 86_400).map(s -> start + s * perSecond)
        .flatMap(x -> LongStream.of(x, x + perSecond - 1));
  }

  @Test
  @DisplayName("there are 21 forms and 48 rows")
  void noneIsLeftOut() {
    assertEquals(12, forms("Micros").size());
    assertEquals(6, forms("MicroOfDay").size());
    // Of a nanosecond of the day the fraction of a turn is the library's (ClockFieldsTest).
    assertEquals(3, forms("NanoOfDay").size());
    assertEquals(48, rows().size());
  }

  @ParameterizedTest
  @DisplayName("each form has java.time's field for every second of four days")
  @EnumSource(VectorWidth.class)
  void everySecondOfADay(VectorWidth width) throws Exception {
    VectorSpecies<Long> species = width.species();
    for (long day : new long[] {0, -1, Long.MIN_VALUE / DAY, Long.MAX_VALUE / DAY - 1}) {
      check(species, "Micros", seconds(day * DAY, 1_000_000).toArray());
    }
    check(species, "MicroOfDay", seconds(0, 1_000_000).toArray());
    check(species, "NanoOfDay", seconds(0, 1_000_000_000).toArray());
  }

  @ParameterizedTest
  @DisplayName("each form has java.time's field at the ends of a long and beside random seconds")
  @EnumSource(VectorWidth.class)
  void endsAndRandomSeconds(VectorWidth width) throws Exception {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    long most = Long.MAX_VALUE / 1_000_000 - 1;
    check(width.species(), "Micros", LongStream.concat(
        LongStream.range(0, 1000).flatMap(i -> LongStream.of(
            Long.MIN_VALUE + i, Long.MAX_VALUE - i)),
        LongStream.concat(
            random.longs(1 << 16).map(x -> x >> random.nextInt(64)),
            random.longs(1 << 16, -most, most).map(s -> s * 1_000_000 - random.nextInt(2))))
        .toArray());
    // The days alone are nearest to the next at a midnight.
    long days = Long.MAX_VALUE / DAY;
    check(width.species(), "Micros", random.longs(1 << 16, -days, days)
        .map(d -> d * DAY - random.nextInt(2)).toArray());
  }

  @ParameterizedTest
  @DisplayName("each form has java.time's field at both ends of each upper half of a day's nanos")
  @EnumSource(VectorWidth.class)
  void everyUpperHalfOfADay(VectorWidth width) throws Exception {
    VectorSpecies<Long> species = width.species();
    var random = new SplittableRandom(ZoneFixtures.SEED);
    long last = 1000 * DAY - 1;
    check(species, "NanoOfDay", LongStream.concat(
        LongStream.rangeClosed(0, last >>> 32).flatMap(h -> LongStream.of(
            h << 32, Math.min(last, (h << 32) + 0xFFFF_FFFFL))),
        random.longs(1 << 16, 0, last + 1)).toArray());
    check(species, "MicroOfDay", random.longs(1 << 16, 0, DAY).toArray());
  }

  private static List<Method> rows() {
    return Arrays.stream(ClockFormsBenchmark.class.getDeclaredMethods())
        .filter(method -> method.isAnnotationPresent(Benchmark.class)).toList();
  }

  @Test
  @DisplayName("each benchmark row has java.time's field of each value")
  void everyRowAnswersAsJavaTime() throws Exception {
    var b = new ClockFormsBenchmark();
    b.setUp();
    b.micros[0] = Long.MIN_VALUE;
    b.micros[1] = Long.MAX_VALUE;
    b.micros[2] = -1;
    b.microOfDay[0] = DAY - 1;
    b.nanoOfDay[0] = 1000 * DAY - 1;
    for (Method row : rows()) {
      Matcher name = named(row);
      long[] in = switch (name.group(2)) {
        case "Micros" -> b.micros;
        case "MicroOfDay" -> b.microOfDay;
        default -> b.nanoOfDay;
      };
      Arrays.fill(b.out, -1);
      row.invoke(b);
      assertArrayEquals(
          Arrays.stream(in).map(x -> expected(name, x)).toArray(), b.out, row::getName);
    }
  }
}

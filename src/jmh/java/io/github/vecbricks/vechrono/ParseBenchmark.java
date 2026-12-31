/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.CompilerControl;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * The cost of parsing one date, {@code 2026-12-29}, or one date with a time, {@code
 * 2026-12-29T10:15:30}, in each of the {@link ParseForms}. {@code javaTime} is {@code parse} of
 * {@code LocalDate} or {@code LocalDateTime}, on a string made from the bytes; for an odd row its
 * cost is that of the exception. {@code loads} is the part of {@code lanes} that brings the bytes
 * of several texts into vectors, with no parsing.
 *
 * <p>The rows that end in {@code Preferred} must not allocate ({@code bench/alloc-check.py}).
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@OperationsPerInvocation(ParseBenchmark.SIZE)
@CompilerControl(CompilerControl.Mode.DONT_INLINE)
public class ParseBenchmark {

  /** So many that a CPU does not learn which rows are odd. */
  static final int SIZE = 16_384;

  /** The rows of a hundred that are of another layout, 2026-1-5, or of no day, 2026-02-30. */
  @Param({"0", "1", "10"})
  public int odd;

  ParseForms.Texts dates;
  ParseForms.Texts dateTimes;

  @Setup
  public void setUp() {
    dates = texts(false);
    dateTimes = texts(true);
  }

  private ParseForms.Texts texts(boolean time) {
    var random = new SplittableRandom(124);
    long least = LocalDate.of(1970, 1, 1).toEpochDay();
    long until = LocalDate.of(2040, 1, 1).toEpochDay();
    var text = new StringBuilder();
    int[] offsets = new int[SIZE + 1];
    for (int i = 0; i < SIZE; i++) {
      if (random.nextInt(100) < odd) {
        text.append(random.nextBoolean() ? "2026-1-5" : "2026-02-30");
      } else {
        text.append(LocalDate.ofEpochDay(random.nextLong(least, until)));
      }
      if (time) {
        text.append(String.format("T%02d:%02d:%02d",
            random.nextInt(24), random.nextInt(60), random.nextInt(60)));
      }
      offsets[i + 1] = text.length();
    }
    return new ParseForms.Texts(
        text.toString().getBytes(StandardCharsets.ISO_8859_1), offsets);
  }

  @Benchmark
  public int javaTimeDate() {
    return ParseForms.javaTime(dates, false);
  }

  @Benchmark
  public int javaTimeDateTime() {
    return ParseForms.javaTime(dateTimes, true);
  }

  @Benchmark
  public int plainDate() {
    return ParseForms.plain(dates, false);
  }

  @Benchmark
  public int plainDateTime() {
    return ParseForms.plain(dateTimes, true);
  }

  @Benchmark
  public int maskDate() {
    return ParseForms.mask(dates, false);
  }

  @Benchmark
  public int maskDateTime() {
    return ParseForms.mask(dateTimes, true);
  }

  @Benchmark
  public int wordsDate() {
    return ParseForms.words(dates, false);
  }

  @Benchmark
  public int wordsDateTime() {
    return ParseForms.words(dateTimes, true);
  }

  @Benchmark
  public int lanesDatePreferred() {
    return ParseForms.lanes(dates, false);
  }

  @Benchmark
  public int lanesDateTimePreferred() {
    return ParseForms.lanes(dateTimes, true);
  }

  @Benchmark
  public long loadsDatePreferred() {
    return ParseForms.loads(dates, false);
  }

  @Benchmark
  public long loadsDateTimePreferred() {
    return ParseForms.loads(dateTimes, true);
  }
}

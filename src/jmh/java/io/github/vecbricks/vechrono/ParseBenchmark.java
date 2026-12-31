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
import org.openjdk.jmh.annotations.Level;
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
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@OperationsPerInvocation(ParseBenchmark.SIZE)
@CompilerControl(CompilerControl.Mode.DONT_INLINE)
public class ParseBenchmark {

  static final int SIZE = 16_384;

  /**
   * How many times other rows are parsed before the first ones are again. A CPU remembers which of
   * a few thousand rows were odd, and then a branch on that costs nothing, as it would not on data
   * seen once.
   */
  private static final int SETS = 64;

  /** Texts of one layout, copied from the next set before each invocation. */
  @State(Scope.Thread)
  public abstract static class Column {

    /** The rows of a hundred that are of another layout, 2026-1-5, or of no day, 2026-02-30. */
    @Param({"0", "1", "10"})
    public int odd;

    private final boolean time;
    private final byte[][] bytes = new byte[SETS][];
    private final int[][] offsets = new int[SETS][SIZE + 1];
    private int set;
    ParseForms.Texts texts;

    Column(boolean time) {
      this.time = time;
    }

    @Setup
    public void setUp() {
      var random = new SplittableRandom(124);
      for (int s = 0; s < SETS; s++) {
        var text = new StringBuilder();
        for (int i = 0; i < SIZE; i++) {
          if (random.nextInt(100) < odd) {
            text.append(random.nextBoolean() ? "2026-1-5" : "2026-02-30");
          } else {
            // The years 1970 to 2039.
            text.append(LocalDate.ofEpochDay(random.nextInt(25_567)));
          }
          if (time) {
            text.append(String.format("T%02d:%02d:%02d",
                random.nextInt(24), random.nextInt(60), random.nextInt(60)));
          }
          offsets[s][i + 1] = text.length();
        }
        bytes[s] = text.toString().getBytes(StandardCharsets.ISO_8859_1);
      }
      texts = new ParseForms.Texts(new byte[SIZE * (time ? 19 : 10)], new int[SIZE + 1]);
      next();
    }

    @Setup(Level.Invocation)
    public void next() {
      set = (set + 1) % SETS;
      System.arraycopy(bytes[set], 0, texts.bytes, 0, bytes[set].length);
      System.arraycopy(offsets[set], 0, texts.offsets, 0, SIZE + 1);
    }
  }

  @State(Scope.Thread)
  public static class Dates extends Column {
    public Dates() {
      super(false);
    }
  }

  @State(Scope.Thread)
  public static class DateTimes extends Column {
    public DateTimes() {
      super(true);
    }
  }

  @Benchmark
  public int javaTimeDate(Dates in) {
    return ParseForms.javaTime(in.texts, false);
  }

  @Benchmark
  public int javaTimeDateTime(DateTimes in) {
    return ParseForms.javaTime(in.texts, true);
  }

  @Benchmark
  public int plainDate(Dates in) {
    return ParseForms.plain(in.texts, false);
  }

  @Benchmark
  public int plainDateTime(DateTimes in) {
    return ParseForms.plain(in.texts, true);
  }

  @Benchmark
  public int maskDate(Dates in) {
    return ParseForms.mask(in.texts, false);
  }

  @Benchmark
  public int maskDateTime(DateTimes in) {
    return ParseForms.mask(in.texts, true);
  }

  @Benchmark
  public int wordsDate(Dates in) {
    return ParseForms.words(in.texts, false);
  }

  @Benchmark
  public int wordsDateTime(DateTimes in) {
    return ParseForms.words(in.texts, true);
  }

  @Benchmark
  public int lanesDatePreferred(Dates in) {
    return ParseForms.lanes(in.texts, false);
  }

  @Benchmark
  public int lanesDateTimePreferred(DateTimes in) {
    return ParseForms.lanes(in.texts, true);
  }

  @Benchmark
  public long loadsDatePreferred(Dates in) {
    return ParseForms.loads(in.texts, false);
  }

  @Benchmark
  public long loadsDateTimePreferred(DateTimes in) {
    return ParseForms.loads(in.texts, true);
  }
}

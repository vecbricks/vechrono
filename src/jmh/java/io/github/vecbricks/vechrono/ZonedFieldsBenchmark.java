/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.zone.ZoneRules;
import java.util.Arrays;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import jdk.incubator.vector.LongVector;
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
 * The hour and the year of instants in a zone, a value: Spark's {@code hour(ts)} and {@code
 * year(ts)} in the session's time zone. The rows of a getter start from the same epoch seconds and
 * nanoseconds and write every value into the same {@code long[]}, one a call of {@code size}
 * values: {@code javaTime*OfSeconds}, the line a user writes, {@code Instant.ofEpochSecond(s,
 * n).atZone(zone).getHour()}; {@code scalarLongs*} and {@code scalarSearch*}, loops over the longs
 * with the offset of {@code ZoneRules} or of this library's search of the zone's changes, and the
 * year by the calendar by hand; and {@code vechrono*}, {@code wrap}, {@code atZone} into a result
 * that is there, and the getter.
 *
 * <p>The rows {@code *Ready*} start from date-times that are there: {@code javaTimeReady*} from
 * {@code ZonedDateTime} objects, whose making is not counted, {@code vechronoReady*} from a {@code
 * ZonedDateTimeVector}, and {@code sumInLoopReady*} from the same arrays by the other form of the
 * getter: the sum of second and offset inside the loop of the field, where the library adds them
 * into the result first.
 *
 * <p>No row allocates for a value but where {@code java.time} cannot do without: its objects, which
 * C2 may remove. {@code wrap} makes one object a call.
 *
 * <p>These rows are for a program's own loop, so run them with C2's own choice of what to inline
 * ({@code -f inline=false} of {@code benchmark.yml}).
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class ZonedFieldsBenchmark {

  static final int VALUES = 4096;

  /**
   * The years of the values, in no order, in {@code America/New_York}: 2 changes of the offset; the
   * table of {@code atZone}; and two centuries, past the table, so a value at a time.
   */
  @Param({"year", "decade", "twocenturies"})
  public String inputs;

  @Param({"64", "1024", "4096"})
  public int size;

  ZoneId zone;
  ZoneRules rules;
  ZoneData data;
  long[][] second;
  long[][] nano;
  long[][] out;
  ZonedDateTime[][] objects;
  ZonedDateTimeVector[] zoned;
  ZonedDateTimeVector[] ready;

  @Setup
  public void setUp() {
    zone = ZoneId.of("America/New_York");
    rules = zone.getRules();
    data = Zones.of(rules);
    var random = new SplittableRandom(679);
    long[] all = switch (inputs) {
      case "year" -> random.longs(VALUES, start(2025), start(2026)).toArray();
      case "decade" -> random.longs(VALUES, start(2016), start(2026)).toArray();
      case "twocenturies" -> random.longs(VALUES, start(1850), start(2051)).toArray();
      default -> throw new IllegalArgumentException("no such inputs: " + inputs);
    };
    long[] nanos = random.longs(VALUES, 0, 1_000_000_000).toArray();
    int calls = VALUES / size;
    second = new long[calls][];
    nano = new long[calls][];
    out = new long[calls][size];
    objects = new ZonedDateTime[calls][size];
    zoned = new ZonedDateTimeVector[calls];
    ready = new ZonedDateTimeVector[calls];
    for (int c = 0; c < calls; c++) {
      second[c] = Arrays.copyOfRange(all, c * size, (c + 1) * size);
      nano[c] = Arrays.copyOfRange(nanos, c * size, (c + 1) * size);
      for (int i = 0; i < size; i++) {
        objects[c][i] = Instant.ofEpochSecond(second[c][i], nano[c][i]).atZone(zone);
      }
      zoned[c] = new ZonedDateTimeVector(size);
      ready[c] = InstantVector.wrap(second[c], nano[c]).atZone(zone);
    }
  }

  private static long start(int year) {
    return LocalDateTime.of(year, 1, 1, 5, 0).toEpochSecond(ZoneOffset.UTC);
  }

  // The year by hand, as JavaTimeBenchmark computes it: the Julian map that the library's vector
  // forms use, with divisions by constants, which C2 makes multiplies.

  private static long year(long second) {
    long march = Math.floorDiv(second, 86_400L) + 719_468;
    int quad = 4 * (int) Math.floorMod(march, 146_097L) + 3;
    int julian = quad + 4 * (quad / 146_097);
    // January and February are from the 306th day of a year that begins with March.
    return Math.floorDiv(march, 146_097L) * 400 + julian / 1461
        + (julian % 1461 / 4 >= 306 ? 1 : 0);
  }

  // ---------------------------------------------------------------------------------------------
  // getHour

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] javaTimeGetHourOfSeconds() {
    ZoneId zone = this.zone;
    for (int c = 0; c < out.length; c++) {
      long[] seconds = second[c];
      long[] nanos = nano[c];
      long[] to = out[c];
      for (int i = 0; i < to.length; i++) {
        to[i] = Instant.ofEpochSecond(seconds[i], nanos[i]).atZone(zone).getHour();
      }
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] scalarLongsGetHour() {
    ZoneRules rules = this.rules;
    for (int c = 0; c < out.length; c++) {
      long[] seconds = second[c];
      long[] to = out[c];
      for (int i = 0; i < to.length; i++) {
        long at = seconds[i];
        long local = at + rules.getOffset(Instant.ofEpochSecond(at)).getTotalSeconds();
        to[i] = Math.floorMod(local, 86_400L) / 3600;
      }
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] scalarSearchGetHour() {
    ZoneData data = this.data;
    for (int c = 0; c < out.length; c++) {
      long[] seconds = second[c];
      long[] to = out[c];
      for (int i = 0; i < to.length; i++) {
        long at = seconds[i];
        to[i] = Math.floorMod(at + data.offsetSecondsAt(at), 86_400L) / 3600;
      }
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoGetHour() {
    for (int c = 0; c < out.length; c++) {
      InstantVector.wrap(second[c], nano[c]).atZone(zone, zoned[c]).getHour(out[c]);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] javaTimeReadyGetHour() {
    for (int c = 0; c < out.length; c++) {
      ZonedDateTime[] from = objects[c];
      long[] to = out[c];
      for (int i = 0; i < to.length; i++) {
        to[i] = from[i].getHour();
      }
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoReadyGetHour() {
    for (int c = 0; c < out.length; c++) {
      ready[c].getHour(out[c]);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] sumInLoopReadyGetHour() {
    for (int c = 0; c < out.length; c++) {
      Loops.hour(ready[c].secondArray(), ready[c].offsetArray(), out[c]);
    }
    return out;
  }

  // ---------------------------------------------------------------------------------------------
  // getYear

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] javaTimeGetYearOfSeconds() {
    ZoneId zone = this.zone;
    for (int c = 0; c < out.length; c++) {
      long[] seconds = second[c];
      long[] nanos = nano[c];
      long[] to = out[c];
      for (int i = 0; i < to.length; i++) {
        to[i] = Instant.ofEpochSecond(seconds[i], nanos[i]).atZone(zone).getYear();
      }
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] scalarLongsGetYear() {
    ZoneRules rules = this.rules;
    for (int c = 0; c < out.length; c++) {
      long[] seconds = second[c];
      long[] to = out[c];
      for (int i = 0; i < to.length; i++) {
        long at = seconds[i];
        long local = at + rules.getOffset(Instant.ofEpochSecond(at)).getTotalSeconds();
        to[i] = year(local);
      }
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] scalarSearchGetYear() {
    ZoneData data = this.data;
    for (int c = 0; c < out.length; c++) {
      long[] seconds = second[c];
      long[] to = out[c];
      for (int i = 0; i < to.length; i++) {
        long at = seconds[i];
        long local = at + data.offsetSecondsAt(at);
        to[i] = year(local);
      }
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoGetYear() {
    for (int c = 0; c < out.length; c++) {
      InstantVector.wrap(second[c], nano[c]).atZone(zone, zoned[c]).getYear(out[c]);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] javaTimeReadyGetYear() {
    for (int c = 0; c < out.length; c++) {
      ZonedDateTime[] from = objects[c];
      long[] to = out[c];
      for (int i = 0; i < to.length; i++) {
        to[i] = from[i].getYear();
      }
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] vechronoReadyGetYear() {
    for (int c = 0; c < out.length; c++) {
      ready[c].getYear(out[c]);
    }
    return out;
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  @OperationsPerInvocation(VALUES)
  public long[][] sumInLoopReadyGetYear() {
    for (int c = 0; c < out.length; c++) {
      Loops.year(ready[c].secondArray(), ready[c].offsetArray(), out[c]);
    }
    return out;
  }

  /** The other form of two getters. Each size is a whole number of vectors, so there is no rest. */
  @SuppressWarnings("serial")
  private static final class Loops extends NotInlined {

    static void hour(long[] second, long[] offset, long[] result) {
      for (int i = 0; i < result.length; i += Rows.LANES) {
        VChrono.getHour(LongVector.fromArray(Rows.SPECIES, second, i)
            .add(LongVector.fromArray(Rows.SPECIES, offset, i))).intoArray(result, i);
      }
    }

    static void year(long[] second, long[] offset, long[] result) {
      for (int i = 0; i < result.length; i += Rows.LANES) {
        VChrono.getYear(LongVector.fromArray(Rows.SPECIES, second, i)
            .add(LongVector.fromArray(Rows.SPECIES, offset, i))).intoArray(result, i);
      }
    }
  }
}

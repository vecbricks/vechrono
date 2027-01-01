/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorSpecies;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.CompilerControl;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * The hour, the minute, the second and the day by each form of {@link ClockForms}. A row is named
 * {@code <field><values><form>}. {@code Doubles} is the form of {@link ClockFields}, but for the
 * microsecond of the day, and {@code Today} the one it had when the results of 1 January 2027 were
 * made; the names are those of the results. {@code Scalar} is a plain loop, and {@code JavaTime}
 * makes a {@code LocalDateTime} or a {@code LocalTime} of each value and reads it. The values are
 * {@code Micros} since the epoch, a {@code MicroOfDay} or a {@code NanoOfDay}, and each field is
 * written as a long. The second of the last two has no rows: it takes the steps of the minute, with
 * other numbers.
 *
 * <p>CI runs the vector rows by {@code bench/alloc-check.py} with the library inlined: one that
 * allocates has a vector in the heap, and its time is not its form's.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@OperationsPerInvocation(ClockFormsBenchmark.SIZE)
public class ClockFormsBenchmark {

  /** So that the arrays of a row stay in the first cache. */
  static final int SIZE = 1024;

  private static final VectorSpecies<Long> SPECIES = LongVector.SPECIES_PREFERRED;
  private static final int LANES = SPECIES.length();

  private static final long MICROS_PER_SECOND = ClockForms.MICROS_PER_SECOND;
  private static final long MICROS_PER_MINUTE = ClockForms.MICROS_PER_MINUTE;
  private static final long MICROS_PER_HOUR = ClockForms.MICROS_PER_HOUR;
  private static final long MICROS_PER_DAY = ClockForms.MICROS_PER_DAY;
  private static final long NANOS_PER_SECOND = 1000 * MICROS_PER_SECOND;
  private static final long NANOS_PER_MINUTE = 1000 * MICROS_PER_MINUTE;
  private static final long NANOS_PER_HOUR = 1000 * MICROS_PER_HOUR;

  final long[] micros = new long[SIZE];
  final long[] microOfDay = new long[SIZE];
  final long[] nanoOfDay = new long[SIZE];
  final long[] out = new long[SIZE];

  /** Times from 1902 to 2038, on both sides of the epoch. */
  @Setup
  public void setUp() {
    var random = new SplittableRandom(679);
    for (int i = 0; i < SIZE; i++) {
      micros[i] = random.nextLong(-(1L << 31) * MICROS_PER_SECOND, (1L << 31) * MICROS_PER_SECOND);
      nanoOfDay[i] = random.nextLong(1000 * MICROS_PER_DAY);
      microOfDay[i] = nanoOfDay[i] / 1000;
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void dayMicrosToday() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.dayMicrosToday(load(micros, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void dayMicrosHalves() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.dayMicrosHalves(load(micros, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void dayMicrosDoubles() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockFields.dayMicros(load(micros, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void dayMicrosHalfFirst() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.dayMicrosHalfFirst(load(micros, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void dayMicrosScalar() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = Math.floorDiv(micros[i], MICROS_PER_DAY);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void dayMicrosJavaTime() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = ofMicros(micros[i]).toLocalDate().toEpochDay();
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void hourMicrosToday() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.hourMicrosToday(load(micros, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void hourMicrosHalves() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.hourMicrosHalves(load(micros, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void hourMicrosDoubles() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockFields.hourMicros(load(micros, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void hourMicrosHalfFirst() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.hourMicrosHalfFirst(load(micros, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void hourMicrosScalar() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = Math.floorMod(micros[i], MICROS_PER_DAY) / MICROS_PER_HOUR;
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void hourMicrosJavaTime() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = ofMicros(micros[i]).getHour();
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void hourMicroOfDayToday() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockFields.hour(ClockFields.quotient(load(microOfDay, i),
          499_999.5, 1.0 / MICROS_PER_SECOND)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void hourMicroOfDayHalves() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.hourMicroOfDayHalves(load(microOfDay, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void hourMicroOfDayDoubles() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.hourMicroOfDayDoubles(load(microOfDay, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void hourMicroOfDayHalfFirst() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.halfFirst(load(microOfDay, i), MICROS_PER_HOUR).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void hourMicroOfDayScalar() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = microOfDay[i] / MICROS_PER_HOUR;
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void hourMicroOfDayJavaTime() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = LocalTime.ofNanoOfDay(1000 * microOfDay[i]).getHour();
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void hourNanoOfDayToday() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockFields.hour(ClockFields.quotient(load(nanoOfDay, i),
          499_999_999.5, 1.0 / NANOS_PER_SECOND)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void hourNanoOfDayHalves() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.hourNanoOfDayHalves(load(nanoOfDay, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void hourNanoOfDayDoubles() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockFields.hourNanoOfDay(load(nanoOfDay, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void hourNanoOfDayHalfFirst() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.halfFirst(load(nanoOfDay, i), NANOS_PER_HOUR).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void hourNanoOfDayScalar() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = nanoOfDay[i] / NANOS_PER_HOUR;
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void hourNanoOfDayJavaTime() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = LocalTime.ofNanoOfDay(nanoOfDay[i]).getHour();
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void minuteMicrosToday() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.minuteMicrosToday(load(micros, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void minuteMicrosHalves() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.minuteMicrosHalves(load(micros, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void minuteMicrosDoubles() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockFields.minuteMicros(load(micros, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void minuteMicrosHalfFirst() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.minuteMicrosHalfFirst(load(micros, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void minuteMicrosScalar() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = Math.floorMod(micros[i], MICROS_PER_HOUR) / MICROS_PER_MINUTE;
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void minuteMicrosJavaTime() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = ofMicros(micros[i]).getMinute();
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void minuteMicroOfDayToday() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockFields.minute(ClockFields.quotient(load(microOfDay, i),
          499_999.5, 1.0 / MICROS_PER_SECOND)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void minuteMicroOfDayHalves() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.minuteMicroOfDayHalves(load(microOfDay, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void minuteMicroOfDayDoubles() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.minuteMicroOfDayDoubles(load(microOfDay, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void minuteMicroOfDayHalfFirst() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.restOf60(load(microOfDay, i), MICROS_PER_MINUTE).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void minuteMicroOfDayScalar() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = microOfDay[i] / MICROS_PER_MINUTE % 60;
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void minuteMicroOfDayJavaTime() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = LocalTime.ofNanoOfDay(1000 * microOfDay[i]).getMinute();
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void minuteNanoOfDayToday() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockFields.minute(ClockFields.quotient(load(nanoOfDay, i),
          499_999_999.5, 1.0 / NANOS_PER_SECOND)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void minuteNanoOfDayHalves() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.minuteNanoOfDayHalves(load(nanoOfDay, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void minuteNanoOfDayDoubles() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockFields.minuteNanoOfDay(load(nanoOfDay, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void minuteNanoOfDayHalfFirst() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.restOf60(load(nanoOfDay, i), NANOS_PER_MINUTE).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void minuteNanoOfDayScalar() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = nanoOfDay[i] / NANOS_PER_MINUTE % 60;
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void minuteNanoOfDayJavaTime() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = LocalTime.ofNanoOfDay(nanoOfDay[i]).getMinute();
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void secondMicrosToday() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.secondMicrosToday(load(micros, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void secondMicrosHalves() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.secondMicrosHalves(load(micros, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void secondMicrosDoubles() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockFields.secondMicros(load(micros, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void secondMicrosHalfFirst() {
    for (int i = 0; i < SIZE; i += LANES) {
      ClockForms.secondMicrosHalfFirst(load(micros, i)).intoArray(out, i);
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void secondMicrosScalar() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = Math.floorMod(micros[i], MICROS_PER_MINUTE) / MICROS_PER_SECOND;
    }
  }

  @Benchmark
  @CompilerControl(CompilerControl.Mode.DONT_INLINE)
  public void secondMicrosJavaTime() {
    for (int i = 0; i < SIZE; i++) {
      out[i] = ofMicros(micros[i]).getSecond();
    }
  }

  private static LongVector load(long[] values, int i) {
    return LongVector.fromArray(SPECIES, values, i);
  }

  private static LocalDateTime ofMicros(long micro) {
    return LocalDateTime.ofEpochSecond(Math.floorDiv(micro, MICROS_PER_SECOND),
        (int) Math.floorMod(micro, MICROS_PER_SECOND) * 1000, ZoneOffset.UTC);
  }
}

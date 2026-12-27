/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.management.ManagementFactory;
import java.util.SplittableRandom;
import jdk.incubator.vector.LongVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * One method that calls the three clock fields of the upper level, and each form of the micros and
 * the one-long arms in a loop of its own that C2 does not take into it ({@link NotInlined}). What
 * C2 inlines depends on what has run before, so {@code pom.xml} runs this in a JVM of its own.
 */
@DisplayName("ClockCallerTest: one method that calls every clock field")
class ClockCallerTest {

  private static final int ROWS = 299;
  private static final int LANES = Rows.LANES;

  private static final long[] MICROS = new long[ROWS];
  private static final long[] NANOS = new long[ROWS];
  private static final long[] TO = new long[ROWS];
  private static LocalDateTimeVector in;

  @Test
  @Tag("alone")
  @DisplayName("a method that calls every clock field allocates nothing after warm-up")
  void noCallAllocates() {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    assumeTrue(bean.isThreadAllocatedMemorySupported());
    long id = Thread.currentThread().threadId();
    var random = new SplittableRandom(ZoneFixtures.SEED);
    long[] seconds = random.longs(ROWS, -100_000_000, 100_000_000).toArray();
    for (int i = 0; i < ROWS; i++) {
      MICROS[i] = random.nextLong();
      NANOS[i] = random.nextLong();
    }
    in = LocalDateTimeVector.wrap(seconds, new long[ROWS]);
    calls();
    // The JIT compiles beside this thread, and may replace code that allocates nothing with code
    // that does. So the calls run until 300 rounds in a row allocate nothing or time is up.
    long until = System.nanoTime() + 5_000_000_000L;
    long allocated = 0;
    for (int calm = 0; calm < 300 && System.nanoTime() < until;) {
      long before = bean.getThreadAllocatedBytes(id);
      for (int i = 0; i < 1000; i++) {
        calls();
      }
      allocated = bean.getThreadAllocatedBytes(id) - before;
      calm = allocated > 8192 ? 0 : calm + 1;
    }
    assertTrue(allocated <= 8192, allocated + " bytes in 1000 calls");
  }

  private static void calls() {
    in.getHour(TO);
    in.getMinute(TO);
    in.getSecond(TO);
    hourMicros();
    minuteMicros();
    secondMicros();
    hourNanos();
    minuteNanos();
    secondNanos();
  }

  // A loop is reached through a method: C2 inlines a method of a Throwable that the compiled method
  // calls itself, and refuses one that an inlined method calls (NotInlined).

  private static void hourMicros() {
    Loops.hourMicros(MICROS, TO);
  }

  private static void minuteMicros() {
    Loops.minuteMicros(MICROS, TO);
  }

  private static void secondMicros() {
    Loops.secondMicros(MICROS, TO);
  }

  private static void hourNanos() {
    Loops.hourNanos(NANOS, TO);
  }

  private static void minuteNanos() {
    Loops.minuteNanos(NANOS, TO);
  }

  private static void secondNanos() {
    Loops.secondNanos(NANOS, TO);
  }

  @SuppressWarnings("serial")
  private static final class Loops extends NotInlined {

    static void hourMicros(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.getHourMicros(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void minuteMicros(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.getMinuteMicros(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void secondMicros(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.getSecondMicros(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void hourNanos(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.getHourNanos(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void minuteNanos(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.getMinuteNanos(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void secondNanos(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.getSecondNanos(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }
  }
}

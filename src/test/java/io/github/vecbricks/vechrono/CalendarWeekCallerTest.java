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
import java.time.temporal.ChronoField;
import java.time.temporal.IsoFields;
import java.util.SplittableRandom;
import jdk.incubator.vector.LongVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * One method that calls the week fields of the upper level, and each form of them in each shape, in
 * a loop of its own that C2 does not take into it ({@link NotInlined}), as {@link
 * CalendarCallerTest} does for the other calendar fields. What C2 inlines depends on what has run
 * before, so {@code pom.xml} runs this in a JVM of its own.
 */
@DisplayName("CalendarWeekCallerTest: one method that calls every week field")
class CalendarWeekCallerTest {

  private static final int ROWS = 67;
  private static final int LANES = Rows.LANES;

  private static final long[] SECONDS = new long[ROWS];
  private static final long[] MICROS = new long[ROWS];
  private static final long[] NANOS = new long[ROWS];
  private static final long[] TO = new long[ROWS];
  private static LocalDateTimeVector in;

  @Test
  @Tag("alone")
  @DisplayName("a method that calls every week field allocates nothing after warm-up")
  void noCallAllocates() {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    assumeTrue(bean.isThreadAllocatedMemorySupported());
    long id = Thread.currentThread().threadId();
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int i = 0; i < ROWS; i++) {
      SECONDS[i] = random.nextLong(-100_000_000, 100_000_000);
      MICROS[i] = random.nextLong();
      NANOS[i] = random.nextLong();
    }
    in = LocalDateTimeVector.wrap(SECONDS, new long[ROWS]);
    calls();
    // The JIT compiles beside this thread, and may replace code that allocates nothing with code
    // that does. So the calls run until 300 rounds in a row allocate nothing. A run whose time is
    // up before that fails, since it has not seen what it is for.
    long until = System.nanoTime() + 20_000_000_000L;
    long allocated = 0;
    int calm = 0;
    while (calm < 300 && System.nanoTime() < until) {
      long before = bean.getThreadAllocatedBytes(id);
      for (int i = 0; i < 1000; i++) {
        calls();
      }
      allocated = bean.getThreadAllocatedBytes(id) - before;
      calm = allocated > 8192 ? 0 : calm + 1;
    }
    assertTrue(calm == 300,
        allocated + " bytes in 1000 calls, " + calm + " rounds of 300 with none");
  }

  private static void calls() {
    in.get(ChronoField.DAY_OF_WEEK, TO);
    in.get(IsoFields.QUARTER_OF_YEAR, TO);
    in.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR, TO);
    in.get(IsoFields.WEEK_BASED_YEAR, TO);
    dayOfWeekSeconds();
    dayOfWeekMicros();
    dayOfWeekNanos();
    quarterOfYearSeconds();
    quarterOfYearMicros();
    quarterOfYearNanos();
    weekOfWeekBasedYearSeconds();
    weekOfWeekBasedYearMicros();
    weekOfWeekBasedYearNanos();
    weekBasedYearSeconds();
    weekBasedYearMicros();
    weekBasedYearNanos();
  }

  // A loop is reached through a method: C2 inlines a method of a Throwable that the compiled method
  // calls itself, and refuses one that an inlined method calls (NotInlined).

  private static void dayOfWeekSeconds() {
    Loops.dayOfWeekSeconds(SECONDS, TO);
  }

  private static void dayOfWeekMicros() {
    Loops.dayOfWeekMicros(MICROS, TO);
  }

  private static void dayOfWeekNanos() {
    Loops.dayOfWeekNanos(NANOS, TO);
  }

  private static void quarterOfYearSeconds() {
    Loops.quarterOfYearSeconds(SECONDS, TO);
  }

  private static void quarterOfYearMicros() {
    Loops.quarterOfYearMicros(MICROS, TO);
  }

  private static void quarterOfYearNanos() {
    Loops.quarterOfYearNanos(NANOS, TO);
  }

  private static void weekOfWeekBasedYearSeconds() {
    Loops.weekOfWeekBasedYearSeconds(SECONDS, TO);
  }

  private static void weekOfWeekBasedYearMicros() {
    Loops.weekOfWeekBasedYearMicros(MICROS, TO);
  }

  private static void weekOfWeekBasedYearNanos() {
    Loops.weekOfWeekBasedYearNanos(NANOS, TO);
  }

  private static void weekBasedYearSeconds() {
    Loops.weekBasedYearSeconds(SECONDS, TO);
  }

  private static void weekBasedYearMicros() {
    Loops.weekBasedYearMicros(MICROS, TO);
  }

  private static void weekBasedYearNanos() {
    Loops.weekBasedYearNanos(NANOS, TO);
  }

  @SuppressWarnings("serial")
  private static final class Loops extends NotInlined {

    static void dayOfWeekSeconds(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.dayOfWeek(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void dayOfWeekMicros(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.dayOfWeekMicros(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void dayOfWeekNanos(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.dayOfWeekNanos(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void quarterOfYearSeconds(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.quarterOfYear(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void quarterOfYearMicros(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.quarterOfYearMicros(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void quarterOfYearNanos(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.quarterOfYearNanos(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void weekOfWeekBasedYearSeconds(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.weekOfWeekBasedYear(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void weekOfWeekBasedYearMicros(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.weekOfWeekBasedYearMicros(LongVector.fromArray(Rows.SPECIES, in, i))
            .intoArray(to, i);
      }
    }

    static void weekOfWeekBasedYearNanos(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.weekOfWeekBasedYearNanos(LongVector.fromArray(Rows.SPECIES, in, i))
            .intoArray(to, i);
      }
    }

    static void weekBasedYearSeconds(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.weekBasedYear(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void weekBasedYearMicros(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.weekBasedYearMicros(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void weekBasedYearNanos(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.weekBasedYearNanos(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }
  }
}

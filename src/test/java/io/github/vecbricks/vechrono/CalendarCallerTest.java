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
 * One method that calls the date getters of the upper level, and each calendar form of the base
 * level, in each shape, in a loop of its own that C2 does not take into it ({@link NotInlined}).
 * What C2 inlines depends on what has run before, so {@code pom.xml} runs this in a JVM of its own.
 */
@DisplayName("CalendarCallerTest: one method that calls every calendar field")
class CalendarCallerTest {

  private static final int ROWS = 299;
  private static final int LANES = Rows.LANES;

  private static final long[] SECONDS = new long[ROWS];
  private static final long[] MICROS = new long[ROWS];
  private static final long[] NANOS = new long[ROWS];
  private static final long[] TO = new long[ROWS];
  private static LocalDateTimeVector in;

  @Test
  @Tag("alone")
  @DisplayName("a method that calls every calendar field allocates nothing after warm-up")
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
    in.getYear(TO);
    in.getMonthValue(TO);
    in.getDayOfMonth(TO);
    in.getDayOfYear(TO);
    in.get(ChronoField.DAY_OF_WEEK, TO);
    in.get(IsoFields.QUARTER_OF_YEAR, TO);
    in.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR, TO);
    in.get(IsoFields.WEEK_BASED_YEAR, TO);
    epochDaySeconds();
    epochDayMicros();
    epochDayNanos();
    getYearSeconds();
    getYearMicros();
    getYearNanos();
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
    getMonthValueSeconds();
    getMonthValueMicros();
    getMonthValueNanos();
    getDayOfMonthSeconds();
    getDayOfMonthMicros();
    getDayOfMonthNanos();
    getDayOfYearSeconds();
    getDayOfYearMicros();
    getDayOfYearNanos();
  }

  // A loop is reached through a method: C2 inlines a method of a Throwable that the compiled method
  // calls itself, and refuses one that an inlined method calls (NotInlined).

  private static void epochDaySeconds() {
    Loops.epochDaySeconds(SECONDS, TO);
  }

  private static void epochDayMicros() {
    Loops.epochDayMicros(MICROS, TO);
  }

  private static void epochDayNanos() {
    Loops.epochDayNanos(NANOS, TO);
  }

  private static void getYearSeconds() {
    Loops.getYearSeconds(SECONDS, TO);
  }

  private static void getYearMicros() {
    Loops.getYearMicros(MICROS, TO);
  }

  private static void getYearNanos() {
    Loops.getYearNanos(NANOS, TO);
  }

  private static void getMonthValueSeconds() {
    Loops.getMonthValueSeconds(SECONDS, TO);
  }

  private static void getMonthValueMicros() {
    Loops.getMonthValueMicros(MICROS, TO);
  }

  private static void getMonthValueNanos() {
    Loops.getMonthValueNanos(NANOS, TO);
  }

  private static void getDayOfMonthSeconds() {
    Loops.getDayOfMonthSeconds(SECONDS, TO);
  }

  private static void getDayOfMonthMicros() {
    Loops.getDayOfMonthMicros(MICROS, TO);
  }

  private static void getDayOfMonthNanos() {
    Loops.getDayOfMonthNanos(NANOS, TO);
  }

  private static void getDayOfYearSeconds() {
    Loops.getDayOfYearSeconds(SECONDS, TO);
  }

  private static void getDayOfYearMicros() {
    Loops.getDayOfYearMicros(MICROS, TO);
  }

  private static void getDayOfYearNanos() {
    Loops.getDayOfYearNanos(NANOS, TO);
  }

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

    static void epochDaySeconds(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.epochDay(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void epochDayMicros(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.epochDayMicros(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void epochDayNanos(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.epochDayNanos(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void getYearSeconds(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.getYear(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void getYearMicros(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.getYearMicros(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void getYearNanos(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.getYearNanos(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void getMonthValueSeconds(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.getMonthValue(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void getMonthValueMicros(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.getMonthValueMicros(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void getMonthValueNanos(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.getMonthValueNanos(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void getDayOfMonthSeconds(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.getDayOfMonth(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void getDayOfMonthMicros(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.getDayOfMonthMicros(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void getDayOfMonthNanos(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.getDayOfMonthNanos(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void getDayOfYearSeconds(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.getDayOfYear(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void getDayOfYearMicros(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.getDayOfYearMicros(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

    static void getDayOfYearNanos(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.getDayOfYearNanos(LongVector.fromArray(Rows.SPECIES, in, i)).intoArray(to, i);
      }
    }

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

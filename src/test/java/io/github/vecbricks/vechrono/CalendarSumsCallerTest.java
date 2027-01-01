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
 * Calls in turn the calendar sums of {@link VChrono} in each shape with an amount for each lane,
 * and in seconds with one for all lanes too, in loops of their own ({@link NotInlined}). Those of
 * months and years are among the longest forms of the calendar. {@code pom.xml} runs this in a JVM
 * of its own, as it does {@link CalendarCallerTest}.
 */
@DisplayName("CalendarSumsCallerTest: the calendar sums, one after the other")
class CalendarSumsCallerTest {

  private static final int ROWS = 64;

  private static final long[] SECONDS = new long[ROWS];
  private static final long[] MICROS = new long[ROWS];
  private static final long[] NANOS = new long[ROWS];
  private static final long[] BY = new long[ROWS];
  private static final long[] TO = new long[ROWS];

  @Test
  @Tag("alone")
  @DisplayName("the calendar sums, called in turn, allocate nothing once warm")
  void noCallAllocates() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (int i = 0; i < ROWS; i++) {
      SECONDS[i] = random.nextLong(-100_000_000, 100_000_000);
      MICROS[i] = random.nextLong();
      NANOS[i] = random.nextLong();
      BY[i] = random.nextLong(-40, 40);
    }
    allocatesNothing(
        () -> Loops.days(SECONDS, BY, TO),
        () -> Loops.daysMicros(MICROS, BY, TO),
        () -> Loops.daysNanos(NANOS, BY, TO),
        () -> Loops.daysOfOne(SECONDS, 7, TO),
        () -> Loops.months(SECONDS, BY, TO),
        () -> Loops.monthsMicros(MICROS, BY, TO),
        () -> Loops.monthsNanos(NANOS, BY, TO),
        () -> Loops.monthsOfOne(SECONDS, 7, TO),
        () -> Loops.years(SECONDS, BY, TO),
        () -> Loops.yearsMicros(MICROS, BY, TO),
        () -> Loops.yearsNanos(NANOS, BY, TO),
        () -> Loops.yearsOfOne(SECONDS, 7, TO));
  }

  /**
   * Runs the calls in turn until they allocate nothing for long enough, or fails. Each call is to
   * run one loop. C2 inlines a method of a {@code Throwable} that the compiled method calls itself,
   * and refuses one that an inlined method calls ({@link NotInlined}). So a call with several
   * loops may take one of them into its own compile, where it may allocate: a loop of {@code
   * CalendarUntil.days} did.
   */
  static void allocatesNothing(Runnable... calls) {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    assumeTrue(bean.isThreadAllocatedMemorySupported());
    long id = Thread.currentThread().threadId();
    for (Runnable call : calls) {
      call.run();
    }
    // As in CalendarCallerTest: 300 rounds in a row with nothing allocated, before time is up.
    long until = System.nanoTime() + 20_000_000_000L;
    long allocated = 0;
    int calm = 0;
    while (calm < 300 && System.nanoTime() < until) {
      long before = bean.getThreadAllocatedBytes(id);
      for (int i = 0; i < 1000; i++) {
        for (Runnable call : calls) {
          call.run();
        }
      }
      allocated = bean.getThreadAllocatedBytes(id) - before;
      calm = allocated > 8192 ? 0 : calm + 1;
    }
    assertTrue(calm == 300,
        allocated + " bytes in 1000 calls, " + calm + " rounds of 300 with none");
  }

  @SuppressWarnings("serial")
  private static final class Loops extends NotInlined {

    static void days(long[] in, long[] by, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        VChrono.plusDays(LongVector.fromArray(Rows.SPECIES, in, i),
            LongVector.fromArray(Rows.SPECIES, by, i)).intoArray(to, i);
      }
    }

    static void daysMicros(long[] in, long[] by, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        VChrono.plusDaysMicros(LongVector.fromArray(Rows.SPECIES, in, i),
            LongVector.fromArray(Rows.SPECIES, by, i)).intoArray(to, i);
      }
    }

    static void daysNanos(long[] in, long[] by, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        VChrono.plusDaysNanos(LongVector.fromArray(Rows.SPECIES, in, i),
            LongVector.fromArray(Rows.SPECIES, by, i)).intoArray(to, i);
      }
    }

    static void daysOfOne(long[] in, long by, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        VChrono.plusDays(LongVector.fromArray(Rows.SPECIES, in, i), by).intoArray(to, i);
      }
    }

    static void months(long[] in, long[] by, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        VChrono.plusMonths(LongVector.fromArray(Rows.SPECIES, in, i),
            LongVector.fromArray(Rows.SPECIES, by, i)).intoArray(to, i);
      }
    }

    static void monthsMicros(long[] in, long[] by, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        VChrono.plusMonthsMicros(LongVector.fromArray(Rows.SPECIES, in, i),
            LongVector.fromArray(Rows.SPECIES, by, i)).intoArray(to, i);
      }
    }

    static void monthsNanos(long[] in, long[] by, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        VChrono.plusMonthsNanos(LongVector.fromArray(Rows.SPECIES, in, i),
            LongVector.fromArray(Rows.SPECIES, by, i)).intoArray(to, i);
      }
    }

    static void years(long[] in, long[] by, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        VChrono.plusYears(LongVector.fromArray(Rows.SPECIES, in, i),
            LongVector.fromArray(Rows.SPECIES, by, i)).intoArray(to, i);
      }
    }

    static void yearsMicros(long[] in, long[] by, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        VChrono.plusYearsMicros(LongVector.fromArray(Rows.SPECIES, in, i),
            LongVector.fromArray(Rows.SPECIES, by, i)).intoArray(to, i);
      }
    }

    static void yearsNanos(long[] in, long[] by, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        VChrono.plusYearsNanos(LongVector.fromArray(Rows.SPECIES, in, i),
            LongVector.fromArray(Rows.SPECIES, by, i)).intoArray(to, i);
      }
    }

    static void monthsOfOne(long[] in, long by, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        VChrono.plusMonths(LongVector.fromArray(Rows.SPECIES, in, i), by).intoArray(to, i);
      }
    }

    static void yearsOfOne(long[] in, long by, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        VChrono.plusYears(LongVector.fromArray(Rows.SPECIES, in, i), by).intoArray(to, i);
      }
    }
  }
}

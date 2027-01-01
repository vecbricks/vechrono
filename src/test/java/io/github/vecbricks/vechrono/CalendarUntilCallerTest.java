/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.util.Arrays;
import jdk.incubator.vector.LongVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** {@code pom.xml} runs this in a JVM of its own, as it does {@link CalendarSumsCallerTest}. */
@DisplayName("CalendarUntilCallerTest: one method that calls the forms of until")
class CalendarUntilCallerTest {

  private static final int ROWS = 64;

  private static final long[] IN = new long[ROWS];
  private static final long[] END = new long[ROWS];
  private static final long[] NANO = new long[ROWS];
  private static final long[] TO = new long[ROWS];

  @Test
  @Tag("alone")
  @DisplayName("a method that calls the forms of until allocates nothing once warm")
  void noCallAllocates() {
    Arrays.setAll(IN, i -> i * 1_000_003L);
    Arrays.setAll(END, i -> (40 - i) * 10_000_019L);
    try {
      CalendarSumsCallerTest.allocatesNothing(() -> {
        days();
        months();
        bothWords();
      });
    } finally {
      bytes("days", () -> Loops.days(IN, END, TO));
      bytes("daysMicros", () -> Loops.daysMicros(IN, END, TO));
      bytes("daysNanos", () -> Loops.daysNanos(IN, END, TO));
      bytes("months", () -> Loops.months(IN, END, TO));
      bytes("monthsMicros", () -> Loops.monthsMicros(IN, END, TO));
      bytes("monthsNanos", () -> Loops.monthsNanos(IN, END, TO));
      bytes("monthsOfBothWords", () -> Loops.monthsOfBothWords(IN, NANO, END, TO));
      bytes("monthsOfBothWordsMicros", () -> Loops.monthsOfBothWordsMicros(IN, NANO, END, TO));
    }
  }

  /** Scratch: what each loop alone allocates in a step, after the test above has warmed it. */
  private static void bytes(String name, Runnable loop) {
    var bean = (com.sun.management.ThreadMXBean)
        java.lang.management.ManagementFactory.getThreadMXBean();
    long id = Thread.currentThread().threadId();
    long least = Long.MAX_VALUE;
    for (int round = 0; round < 20; round++) {
      long before = bean.getThreadAllocatedBytes(id);
      for (int i = 0; i < 1000; i++) {
        loop.run();
      }
      least = Math.min(least, bean.getThreadAllocatedBytes(id) - before);
    }
    System.out.println("PROBE " + name + ": " + least / 1000.0 / (ROWS / Rows.LANES)
        + " bytes a step, " + Rows.LANES + " lanes");
  }

  private static void days() {
    Loops.days(IN, END, TO);
    Loops.daysMicros(IN, END, TO);
    Loops.daysNanos(IN, END, TO);
  }

  private static void months() {
    Loops.months(IN, END, TO);
    Loops.monthsMicros(IN, END, TO);
    Loops.monthsNanos(IN, END, TO);
  }

  private static void bothWords() {
    Loops.monthsOfBothWords(IN, NANO, END, TO);
    Loops.monthsOfBothWordsMicros(IN, NANO, END, TO);
  }

  @SuppressWarnings("serial")
  private static final class Loops extends NotInlined {

    static void days(long[] in, long[] end, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        VChrono.daysUntil(LongVector.fromArray(Rows.SPECIES, in, i),
            LongVector.fromArray(Rows.SPECIES, end, i)).intoArray(to, i);
      }
    }

    static void daysMicros(long[] in, long[] end, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        VChrono.daysUntilMicros(LongVector.fromArray(Rows.SPECIES, in, i),
            LongVector.fromArray(Rows.SPECIES, end, i)).intoArray(to, i);
      }
    }

    static void daysNanos(long[] in, long[] end, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        VChrono.daysUntilNanos(LongVector.fromArray(Rows.SPECIES, in, i),
            LongVector.fromArray(Rows.SPECIES, end, i)).intoArray(to, i);
      }
    }

    static void months(long[] in, long[] end, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        VChrono.monthsUntil(LongVector.fromArray(Rows.SPECIES, in, i),
            LongVector.fromArray(Rows.SPECIES, end, i)).intoArray(to, i);
      }
    }

    static void monthsMicros(long[] in, long[] end, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        VChrono.monthsUntilMicros(LongVector.fromArray(Rows.SPECIES, in, i),
            LongVector.fromArray(Rows.SPECIES, end, i)).intoArray(to, i);
      }
    }

    static void monthsNanos(long[] in, long[] end, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        VChrono.monthsUntilNanos(LongVector.fromArray(Rows.SPECIES, in, i),
            LongVector.fromArray(Rows.SPECIES, end, i)).intoArray(to, i);
      }
    }

    /** As a caller has it whose values have nanoseconds. */
    static void monthsOfBothWords(long[] in, long[] nano, long[] end, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        var x = LongVector.fromArray(Rows.SPECIES, in, i);
        var y = LongVector.fromArray(Rows.SPECIES, end, i);
        var n = LongVector.fromArray(Rows.SPECIES, nano, i);
        VChrono.monthsUntil(x, x.add(VChrono.secondsUntil(x, n, y, n))).intoArray(to, i);
      }
    }

    static void monthsOfBothWordsMicros(long[] in, long[] nano, long[] end, long[] to) {
      for (int i = 0; i < ROWS; i += Rows.LANES) {
        var x = LongVector.fromArray(Rows.SPECIES, in, i);
        var y = LongVector.fromArray(Rows.SPECIES, end, i);
        var n = LongVector.fromArray(Rows.SPECIES, nano, i);
        VChrono.monthsUntilMicros(x, x.add(VChrono.microsUntil(x, n, y, n))).intoArray(to, i);
      }
    }
  }
}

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
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.SplittableRandom;
import jdk.incubator.vector.LongVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * One method that calls {@code truncatedTo} of the upper level, and each form of the micros and the
 * one-long arms in a loop of its own that C2 does not take into it ({@link NotInlined}), as {@link
 * ClockCallerTest} does. {@code pom.xml} runs this in a JVM of its own.
 */
@DisplayName("TruncatedToCallerTest: one method that calls every truncatedTo")
class TruncatedToCallerTest {

  private static final int ROWS = 299;
  private static final int LANES = Rows.LANES;

  private static final long[] MICROS = new long[ROWS];
  private static final long[] TO = new long[ROWS];
  private static InstantVector instants;
  private static LocalDateTimeVector locals;
  private static InstantVector instantResult;
  private static LocalDateTimeVector localResult;
  private static ZonedDateTimeVector zoned;
  private static ZonedDateTimeVector zonedResult;
  private static ZonedDateTimeVector aYear;

  @Test
  @Tag("alone")
  @DisplayName("a method that calls every truncatedTo allocates nothing after warm-up")
  void noCallAllocates() {
    var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    assumeTrue(bean.isThreadAllocatedMemorySupported());
    long id = Thread.currentThread().threadId();
    var random = new SplittableRandom(ZoneFixtures.SEED);
    long[] seconds = random.longs(ROWS, -100_000_000, 100_000_000).toArray();
    long[] nanos = random.longs(ROWS, 0, 1_000_000_000).toArray();
    for (int i = 0; i < ROWS; i++) {
      MICROS[i] = random.nextLong(Long.MIN_VALUE / 2, Long.MAX_VALUE / 2);
    }
    instants = InstantVector.wrap(seconds, nanos);
    locals = LocalDateTimeVector.wrap(seconds, nanos);
    instantResult = new InstantVector(ROWS);
    localResult = new LocalDateTimeVector(ROWS);
    zoned = instants.atZone(ZoneId.of("America/New_York"));
    zonedResult = new ZonedDateTimeVector(ROWS);
    // Rows of one year, whose two changes the steps serve; the years of the rows above have more
    // than the steps do, so those are done a row at a time.
    long year2025 = 1_735_689_600;
    aYear = InstantVector
        .wrap(random.longs(ROWS, year2025, year2025 + 365 * 86_400).toArray(), nanos)
        .atZone(ZoneId.of("America/New_York"));
    calls();
    // As in ClockCallerTest: until 300 rounds in a row allocate nothing or time is up.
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
    // Both words have a loop for a unit below a second, and one of them for every other unit.
    instants.truncatedTo(ChronoUnit.MILLIS, instantResult);
    instants.truncatedTo(ChronoUnit.HOURS, instantResult);
    locals.truncatedTo(ChronoUnit.MICROS, localResult);
    // Minutes take the two divisions, and hours and days one, each in a loop of its own.
    locals.truncatedTo(ChronoUnit.MINUTES, localResult);
    locals.truncatedTo(ChronoUnit.DAYS, localResult);
    zoned.truncatedTo(ChronoUnit.HOURS, zonedResult);
    zoned.truncatedTo(ChronoUnit.DAYS, zonedResult);
    aYear.truncatedTo(ChronoUnit.HOURS, zonedResult);
    aYear.truncatedTo(ChronoUnit.DAYS, zonedResult);
    micros();
    oneLong();
  }

  private static void micros() {
    Loops.micros(MICROS, TO);
  }

  private static void oneLong() {
    Loops.oneLong(MICROS, TO);
  }

  @SuppressWarnings("serial")
  private static final class Loops extends NotInlined {

    static void micros(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.truncatedToMicros(
            LongVector.fromArray(Rows.SPECIES, in, i), ChronoUnit.HOURS).intoArray(to, i);
      }
    }

    static void oneLong(long[] in, long[] to) {
      for (int i = 0; i < Rows.SPECIES.loopBound(in.length); i += LANES) {
        VChrono.truncatedToNanos(
            LongVector.fromArray(Rows.SPECIES, in, i), ChronoUnit.HOURS).intoArray(to, i);
      }
    }
  }
}

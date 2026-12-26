/*
 * Copyright (c) 2007-present, Stephen Colebourne & Michael Nascimento Santos
 *
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 *  * Redistributions of source code must retain the above copyright notice,
 *    this list of conditions and the following disclaimer.
 *
 *  * Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 *  * Neither the name of JSR-310 nor the names of its contributors
 *    may be used to endorse or promote products derived from this software
 *    without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS
 * "AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT
 * LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR
 * A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR
 * CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
 * EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
 * PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR
 * PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF
 * LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING
 * NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package io.github.vecbricks.vechrono;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The cases of the sums of threetenbp's {@code TestInstant}, under its test names. */
@DisplayName("PortedInstantTest: the sums of TestInstant, through VChrono")
class PortedInstantTest {

  private static final long MIN_SECOND = Instant.MIN.getEpochSecond();
  private static final long MAX_SECOND = Instant.MAX.getEpochSecond();

  /** The seconds and nanoseconds of an instant, of a duration, and of their sum. */
  private static final long[][] PLUS = {
      {MIN_SECOND, 0, -MIN_SECOND, 0, 0, 0},

      {MIN_SECOND, 0, 1, 0, MIN_SECOND + 1, 0},
      {MIN_SECOND, 0, 0, 500, MIN_SECOND, 500},
      {MIN_SECOND, 0, 0, 1000000000L, MIN_SECOND + 1, 0},

      {MIN_SECOND + 1, 0, -1, 0, MIN_SECOND, 0},
      {MIN_SECOND + 1, 0, 0, -500, MIN_SECOND, 999999500},
      {MIN_SECOND + 1, 0, 0, -1000000000L, MIN_SECOND, 0},

      {-4, 666666667, -4, 666666667, -7, 333333334},
      {-4, 666666667, -3, 0, -7, 666666667},
      {-4, 666666667, -2, 0, -6, 666666667},
      {-4, 666666667, -1, 0, -5, 666666667},
      {-4, 666666667, -1, 333333334, -4, 1},
      {-4, 666666667, -1, 666666667, -4, 333333334},
      {-4, 666666667, -1, 999999999, -4, 666666666},
      {-4, 666666667, 0, 0, -4, 666666667},
      {-4, 666666667, 0, 1, -4, 666666668},
      {-4, 666666667, 0, 333333333, -3, 0},
      {-4, 666666667, 0, 666666666, -3, 333333333},
      {-4, 666666667, 1, 0, -3, 666666667},
      {-4, 666666667, 2, 0, -2, 666666667},
      {-4, 666666667, 3, 0, -1, 666666667},
      {-4, 666666667, 3, 333333333, 0, 0},

      {-3, 0, -4, 666666667, -7, 666666667},
      {-3, 0, -3, 0, -6, 0},
      {-3, 0, -2, 0, -5, 0},
      {-3, 0, -1, 0, -4, 0},
      {-3, 0, -1, 333333334, -4, 333333334},
      {-3, 0, -1, 666666667, -4, 666666667},
      {-3, 0, -1, 999999999, -4, 999999999},
      {-3, 0, 0, 0, -3, 0},
      {-3, 0, 0, 1, -3, 1},
      {-3, 0, 0, 333333333, -3, 333333333},
      {-3, 0, 0, 666666666, -3, 666666666},
      {-3, 0, 1, 0, -2, 0},
      {-3, 0, 2, 0, -1, 0},
      {-3, 0, 3, 0, 0, 0},
      {-3, 0, 3, 333333333, 0, 333333333},

      {-2, 0, -4, 666666667, -6, 666666667},
      {-2, 0, -3, 0, -5, 0},
      {-2, 0, -2, 0, -4, 0},
      {-2, 0, -1, 0, -3, 0},
      {-2, 0, -1, 333333334, -3, 333333334},
      {-2, 0, -1, 666666667, -3, 666666667},
      {-2, 0, -1, 999999999, -3, 999999999},
      {-2, 0, 0, 0, -2, 0},
      {-2, 0, 0, 1, -2, 1},
      {-2, 0, 0, 333333333, -2, 333333333},
      {-2, 0, 0, 666666666, -2, 666666666},
      {-2, 0, 1, 0, -1, 0},
      {-2, 0, 2, 0, 0, 0},
      {-2, 0, 3, 0, 1, 0},
      {-2, 0, 3, 333333333, 1, 333333333},

      {-1, 0, -4, 666666667, -5, 666666667},
      {-1, 0, -3, 0, -4, 0},
      {-1, 0, -2, 0, -3, 0},
      {-1, 0, -1, 0, -2, 0},
      {-1, 0, -1, 333333334, -2, 333333334},
      {-1, 0, -1, 666666667, -2, 666666667},
      {-1, 0, -1, 999999999, -2, 999999999},
      {-1, 0, 0, 0, -1, 0},
      {-1, 0, 0, 1, -1, 1},
      {-1, 0, 0, 333333333, -1, 333333333},
      {-1, 0, 0, 666666666, -1, 666666666},
      {-1, 0, 1, 0, 0, 0},
      {-1, 0, 2, 0, 1, 0},
      {-1, 0, 3, 0, 2, 0},
      {-1, 0, 3, 333333333, 2, 333333333},

      {-1, 666666667, -4, 666666667, -4, 333333334},
      {-1, 666666667, -3, 0, -4, 666666667},
      {-1, 666666667, -2, 0, -3, 666666667},
      {-1, 666666667, -1, 0, -2, 666666667},
      {-1, 666666667, -1, 333333334, -1, 1},
      {-1, 666666667, -1, 666666667, -1, 333333334},
      {-1, 666666667, -1, 999999999, -1, 666666666},
      {-1, 666666667, 0, 0, -1, 666666667},
      {-1, 666666667, 0, 1, -1, 666666668},
      {-1, 666666667, 0, 333333333, 0, 0},
      {-1, 666666667, 0, 666666666, 0, 333333333},
      {-1, 666666667, 1, 0, 0, 666666667},
      {-1, 666666667, 2, 0, 1, 666666667},
      {-1, 666666667, 3, 0, 2, 666666667},
      {-1, 666666667, 3, 333333333, 3, 0},

      {0, 0, -4, 666666667, -4, 666666667},
      {0, 0, -3, 0, -3, 0},
      {0, 0, -2, 0, -2, 0},
      {0, 0, -1, 0, -1, 0},
      {0, 0, -1, 333333334, -1, 333333334},
      {0, 0, -1, 666666667, -1, 666666667},
      {0, 0, -1, 999999999, -1, 999999999},
      {0, 0, 0, 0, 0, 0},
      {0, 0, 0, 1, 0, 1},
      {0, 0, 0, 333333333, 0, 333333333},
      {0, 0, 0, 666666666, 0, 666666666},
      {0, 0, 1, 0, 1, 0},
      {0, 0, 2, 0, 2, 0},
      {0, 0, 3, 0, 3, 0},
      {0, 0, 3, 333333333, 3, 333333333},

      {0, 333333333, -4, 666666667, -3, 0},
      {0, 333333333, -3, 0, -3, 333333333},
      {0, 333333333, -2, 0, -2, 333333333},
      {0, 333333333, -1, 0, -1, 333333333},
      {0, 333333333, -1, 333333334, -1, 666666667},
      {0, 333333333, -1, 666666667, 0, 0},
      {0, 333333333, -1, 999999999, 0, 333333332},
      {0, 333333333, 0, 0, 0, 333333333},
      {0, 333333333, 0, 1, 0, 333333334},
      {0, 333333333, 0, 333333333, 0, 666666666},
      {0, 333333333, 0, 666666666, 0, 999999999},
      {0, 333333333, 1, 0, 1, 333333333},
      {0, 333333333, 2, 0, 2, 333333333},
      {0, 333333333, 3, 0, 3, 333333333},
      {0, 333333333, 3, 333333333, 3, 666666666},

      {1, 0, -4, 666666667, -3, 666666667},
      {1, 0, -3, 0, -2, 0},
      {1, 0, -2, 0, -1, 0},
      {1, 0, -1, 0, 0, 0},
      {1, 0, -1, 333333334, 0, 333333334},
      {1, 0, -1, 666666667, 0, 666666667},
      {1, 0, -1, 999999999, 0, 999999999},
      {1, 0, 0, 0, 1, 0},
      {1, 0, 0, 1, 1, 1},
      {1, 0, 0, 333333333, 1, 333333333},
      {1, 0, 0, 666666666, 1, 666666666},
      {1, 0, 1, 0, 2, 0},
      {1, 0, 2, 0, 3, 0},
      {1, 0, 3, 0, 4, 0},
      {1, 0, 3, 333333333, 4, 333333333},

      {2, 0, -4, 666666667, -2, 666666667},
      {2, 0, -3, 0, -1, 0},
      {2, 0, -2, 0, 0, 0},
      {2, 0, -1, 0, 1, 0},
      {2, 0, -1, 333333334, 1, 333333334},
      {2, 0, -1, 666666667, 1, 666666667},
      {2, 0, -1, 999999999, 1, 999999999},
      {2, 0, 0, 0, 2, 0},
      {2, 0, 0, 1, 2, 1},
      {2, 0, 0, 333333333, 2, 333333333},
      {2, 0, 0, 666666666, 2, 666666666},
      {2, 0, 1, 0, 3, 0},
      {2, 0, 2, 0, 4, 0},
      {2, 0, 3, 0, 5, 0},
      {2, 0, 3, 333333333, 5, 333333333},

      {3, 0, -4, 666666667, -1, 666666667},
      {3, 0, -3, 0, 0, 0},
      {3, 0, -2, 0, 1, 0},
      {3, 0, -1, 0, 2, 0},
      {3, 0, -1, 333333334, 2, 333333334},
      {3, 0, -1, 666666667, 2, 666666667},
      {3, 0, -1, 999999999, 2, 999999999},
      {3, 0, 0, 0, 3, 0},
      {3, 0, 0, 1, 3, 1},
      {3, 0, 0, 333333333, 3, 333333333},
      {3, 0, 0, 666666666, 3, 666666666},
      {3, 0, 1, 0, 4, 0},
      {3, 0, 2, 0, 5, 0},
      {3, 0, 3, 0, 6, 0},
      {3, 0, 3, 333333333, 6, 333333333},

      {3, 333333333, -4, 666666667, 0, 0},
      {3, 333333333, -3, 0, 0, 333333333},
      {3, 333333333, -2, 0, 1, 333333333},
      {3, 333333333, -1, 0, 2, 333333333},
      {3, 333333333, -1, 333333334, 2, 666666667},
      {3, 333333333, -1, 666666667, 3, 0},
      {3, 333333333, -1, 999999999, 3, 333333332},
      {3, 333333333, 0, 0, 3, 333333333},
      {3, 333333333, 0, 1, 3, 333333334},
      {3, 333333333, 0, 333333333, 3, 666666666},
      {3, 333333333, 0, 666666666, 3, 999999999},
      {3, 333333333, 1, 0, 4, 333333333},
      {3, 333333333, 2, 0, 5, 333333333},
      {3, 333333333, 3, 0, 6, 333333333},
      {3, 333333333, 3, 333333333, 6, 666666666},

      {MAX_SECOND - 1, 0, 1, 0, MAX_SECOND, 0},
      {MAX_SECOND - 1, 0, 0, 500, MAX_SECOND - 1, 500},
      {MAX_SECOND - 1, 0, 0, 1000000000L, MAX_SECOND, 0},

      {MAX_SECOND, 0, -1, 0, MAX_SECOND - 1, 0},
      {MAX_SECOND, 0, 0, -500, MAX_SECOND - 1, 999999500},
      {MAX_SECOND, 0, 0, -1000000000L, MAX_SECOND - 1, 0},

      {MAX_SECOND, 0, -MAX_SECOND, 0, 0, 0},
  };

  /** An instant, a number of seconds, and the sum; the three tables below have this form. */
  static final long[][] PLUS_SECONDS = {
      {0, 0, 0, 0, 0},
      {0, 0, 1, 1, 0},
      {0, 0, -1, -1, 0},
      {0, 0, MAX_SECOND, MAX_SECOND, 0},
      {0, 0, MIN_SECOND, MIN_SECOND, 0},
      {1, 0, 0, 1, 0},
      {1, 0, 1, 2, 0},
      {1, 0, -1, 0, 0},
      {1, 0, MAX_SECOND - 1, MAX_SECOND, 0},
      {1, 0, MIN_SECOND, MIN_SECOND + 1, 0},
      {1, 1, 0, 1, 1},
      {1, 1, 1, 2, 1},
      {1, 1, -1, 0, 1},
      {1, 1, MAX_SECOND - 1, MAX_SECOND, 1},
      {1, 1, MIN_SECOND, MIN_SECOND + 1, 1},
      {-1, 1, 0, -1, 1},
      {-1, 1, 1, 0, 1},
      {-1, 1, -1, -2, 1},
      {-1, 1, MAX_SECOND, MAX_SECOND - 1, 1},
      {-1, 1, MIN_SECOND + 1, MIN_SECOND, 1},

      {MAX_SECOND, 2, -MAX_SECOND, 0, 2},
      {MIN_SECOND, 2, -MIN_SECOND, 0, 2},
  };

  private static final long[][] PLUS_MILLIS = {
      {0, 0, 0, 0, 0},
      {0, 0, 1, 0, 1000000},
      {0, 0, 999, 0, 999000000},
      {0, 0, 1000, 1, 0},
      {0, 0, 1001, 1, 1000000},
      {0, 0, 1999, 1, 999000000},
      {0, 0, 2000, 2, 0},
      {0, 0, -1, -1, 999000000},
      {0, 0, -999, -1, 1000000},
      {0, 0, -1000, -1, 0},
      {0, 0, -1001, -2, 999000000},
      {0, 0, -1999, -2, 1000000},

      {0, 1, 0, 0, 1},
      {0, 1, 1, 0, 1000001},
      {0, 1, 998, 0, 998000001},
      {0, 1, 999, 0, 999000001},
      {0, 1, 1000, 1, 1},
      {0, 1, 1998, 1, 998000001},
      {0, 1, 1999, 1, 999000001},
      {0, 1, 2000, 2, 1},
      {0, 1, -1, -1, 999000001},
      {0, 1, -2, -1, 998000001},
      {0, 1, -1000, -1, 1},
      {0, 1, -1001, -2, 999000001},

      {0, 1000000, 0, 0, 1000000},
      {0, 1000000, 1, 0, 2000000},
      {0, 1000000, 998, 0, 999000000},
      {0, 1000000, 999, 1, 0},
      {0, 1000000, 1000, 1, 1000000},
      {0, 1000000, 1998, 1, 999000000},
      {0, 1000000, 1999, 2, 0},
      {0, 1000000, 2000, 2, 1000000},
      {0, 1000000, -1, 0, 0},
      {0, 1000000, -2, -1, 999000000},
      {0, 1000000, -999, -1, 2000000},
      {0, 1000000, -1000, -1, 1000000},
      {0, 1000000, -1001, -1, 0},
      {0, 1000000, -1002, -2, 999000000},

      {0, 999999999, 0, 0, 999999999},
      {0, 999999999, 1, 1, 999999},
      {0, 999999999, 999, 1, 998999999},
      {0, 999999999, 1000, 1, 999999999},
      {0, 999999999, 1001, 2, 999999},
      {0, 999999999, -1, 0, 998999999},
      {0, 999999999, -1000, -1, 999999999},
      {0, 999999999, -1001, -1, 998999999},

      {0, 0, Long.MAX_VALUE, Long.MAX_VALUE / 1000, (Long.MAX_VALUE % 1000) * 1000000},
      {0, 0, Long.MIN_VALUE, Long.MIN_VALUE / 1000 - 1,
          (Long.MIN_VALUE % 1000) * 1000000 + 1000000000L},
  };

  static final long[][] PLUS_NANOS = {
      {0, 0, 0, 0, 0},
      {0, 0, 1, 0, 1},
      {0, 0, 999999999, 0, 999999999},
      {0, 0, 1000000000L, 1, 0},
      {0, 0, 1000000001L, 1, 1},
      {0, 0, 1999999999L, 1, 999999999},
      {0, 0, 2000000000L, 2, 0},
      {0, 0, -1, -1, 999999999},
      {0, 0, -999999999, -1, 1},
      {0, 0, -1000000000L, -1, 0},
      {0, 0, -1000000001L, -2, 999999999},
      {0, 0, -1999999999L, -2, 1},

      {1, 0, 0, 1, 0},
      {1, 0, 1, 1, 1},
      {1, 0, 999999999, 1, 999999999},
      {1, 0, 1000000000L, 2, 0},
      {1, 0, 1000000001L, 2, 1},
      {1, 0, 1999999999L, 2, 999999999},
      {1, 0, 2000000000L, 3, 0},
      {1, 0, -1, 0, 999999999},
      {1, 0, -999999999, 0, 1},
      {1, 0, -1000000000L, 0, 0},
      {1, 0, -1000000001L, -1, 999999999},
      {1, 0, -1999999999L, -1, 1},

      {-1, 0, 0, -1, 0},
      {-1, 0, 1, -1, 1},
      {-1, 0, 999999999, -1, 999999999},
      {-1, 0, 1000000000L, 0, 0},
      {-1, 0, 1000000001L, 0, 1},
      {-1, 0, 1999999999L, 0, 999999999},
      {-1, 0, 2000000000L, 1, 0},
      {-1, 0, -1, -2, 999999999},
      {-1, 0, -999999999, -2, 1},
      {-1, 0, -1000000000L, -2, 0},
      {-1, 0, -1000000001L, -3, 999999999},
      {-1, 0, -1999999999L, -3, 1},

      {1, 1, 0, 1, 1},
      {1, 1, 1, 1, 2},
      {1, 1, 999999998, 1, 999999999},
      {1, 1, 999999999, 2, 0},
      {1, 1, 1000000000L, 2, 1},
      {1, 1, 1999999998L, 2, 999999999},
      {1, 1, 1999999999L, 3, 0},
      {1, 1, 2000000000L, 3, 1},
      {1, 1, -1, 1, 0},
      {1, 1, -2, 0, 999999999},
      {1, 1, -1000000000L, 0, 1},
      {1, 1, -1000000001L, 0, 0},
      {1, 1, -1000000002L, -1, 999999999},
      {1, 1, -2000000000L, -1, 1},

      {1, 999999999, 0, 1, 999999999},
      {1, 999999999, 1, 2, 0},
      {1, 999999999, 999999999, 2, 999999998},
      {1, 999999999, 1000000000L, 2, 999999999},
      {1, 999999999, 1000000001L, 3, 0},
      {1, 999999999, -1, 1, 999999998},
      {1, 999999999, -1000000000L, 0, 999999999},
      {1, 999999999, -1000000001L, 0, 999999998},
      {1, 999999999, -1999999999L, 0, 0},
      {1, 999999999, -2000000000L, -1, 999999999},

      {MAX_SECOND, 0, 999999999, MAX_SECOND, 999999999},
      {MAX_SECOND - 1, 0, 1999999999L, MAX_SECOND, 999999999},
      {MIN_SECOND, 1, -1, MIN_SECOND, 0},
      {MIN_SECOND + 1, 1, -1000000001L, MIN_SECOND, 0},

      {0, 0, MAX_SECOND, MAX_SECOND / 1000000000L, (MAX_SECOND % 1000000000L)},
      {0, 0, MIN_SECOND, MIN_SECOND / 1000000000L - 1, (MIN_SECOND % 1000000000L) + 1000000000L},
  };

  private static Pair pair(long seconds, long nanos) {
    return Pair.of(Instant.ofEpochSecond(seconds, nanos));
  }

  private static Pair pair(Duration duration) {
    return new Pair(duration.getSeconds(), duration.getNano());
  }

  @ParameterizedTest
  @DisplayName("plusNanos adds a Duration as Instant.plus does")
  @EnumSource(VectorWidth.class)
  void plus_Duration(VectorWidth width) {
    var sums = new PortedSums(width);
    for (long[] r : PLUS) {
      Duration delta = Duration.ofSeconds(r[2], r[3]);
      sums.add(pair(r[0], r[1]), pair(delta), pair(r[4], r[5]),
          Instant.ofEpochSecond(r[0], r[1]).plus(delta));
    }
    sums.check(179, 165, 165);
  }

  /** The two units of the source, each added on its own. */
  @ParameterizedTest
  @DisplayName("plusNanos adds seconds and then nanoseconds as Instant.plus with a unit does")
  @EnumSource(VectorWidth.class)
  void plus_longTemporalUnit(VectorWidth width) {
    var seconds = new PortedSums(width);
    var nanos = new PortedSums(width);
    for (long[] r : PLUS) {
      Instant start = Instant.ofEpochSecond(r[0], r[1]);
      Instant between = start.plus(r[2], ChronoUnit.SECONDS);
      seconds.add(Pair.of(start), new Pair(r[2], 0), Pair.of(between), between);
      nanos.add(Pair.of(between), pair(Duration.ofNanos(r[3])), pair(r[4], r[5]),
          between.plus(r[3], ChronoUnit.NANOS));
    }
    seconds.check(179, 165, 165);
    // Two of the rows go from an end of the range to zero, where every shape holds the second sum.
    nanos.check(179, 167, 167);
  }

  @ParameterizedTest
  @DisplayName("plusNanos adds whole seconds as Instant.plusSeconds does")
  @EnumSource(VectorWidth.class)
  void plusSeconds_long(VectorWidth width) {
    var sums = new PortedSums(width);
    for (long[] r : PLUS_SECONDS) {
      sums.add(pair(r[0], r[1]), new Pair(r[2], 0), pair(r[3], r[4]),
          Instant.ofEpochSecond(r[0], r[1]).plusSeconds(r[2]));
    }
    sums.check(22, 12, 12);
  }

  @ParameterizedTest
  @DisplayName("plusNanos adds milliseconds as Instant.plusMillis does")
  @EnumSource(VectorWidth.class)
  void plusMillis_long(VectorWidth width) {
    plusMillis(width, 0);
  }

  @ParameterizedTest
  @DisplayName("plusNanos adds the same milliseconds to instants a second later")
  @EnumSource(VectorWidth.class)
  void plusMillis_long_oneMore(VectorWidth width) {
    plusMillis(width, 1);
  }

  @ParameterizedTest
  @DisplayName("plusNanos adds the same milliseconds to instants a second earlier")
  @EnumSource(VectorWidth.class)
  void plusMillis_long_minusOneLess(VectorWidth width) {
    plusMillis(width, -1);
  }

  private static void plusMillis(VectorWidth width, long later) {
    var sums = new PortedSums(width);
    for (long[] r : PLUS_MILLIS) {
      sums.add(pair(r[0] + later, r[1]), pair(Duration.ofMillis(r[2])), pair(r[3] + later, r[4]),
          Instant.ofEpochSecond(r[0] + later, r[1]).plusMillis(r[2]));
    }
    sums.check(48, 46, 46);
  }

  /** Also {@code plusMillis_long_min}: a millisecond to each end of the range. */
  @ParameterizedTest
  @DisplayName("a millisecond reaches the last instant, and one back reaches the first")
  @EnumSource(VectorWidth.class)
  void plusMillis_long_max(VectorWidth width) {
    var sums = new PortedSums(width);
    sums.add(pair(MAX_SECOND, 998_999_999), pair(Duration.ofMillis(1)),
        pair(MAX_SECOND, 999_999_999),
        Instant.ofEpochSecond(MAX_SECOND, 998_999_999).plusMillis(1));
    sums.add(pair(MIN_SECOND, 1_000_000), pair(Duration.ofMillis(-1)), pair(MIN_SECOND, 0),
        Instant.ofEpochSecond(MIN_SECOND, 1_000_000).plusMillis(-1));
    sums.check(2, 0, 0);
  }

  @ParameterizedTest
  @DisplayName("plusNanos adds nanoseconds as Instant.plusNanos does")
  @EnumSource(VectorWidth.class)
  void plusNanos_long(VectorWidth width) {
    var sums = new PortedSums(width);
    for (long[] r : PLUS_NANOS) {
      sums.add(pair(r[0], r[1]), pair(Duration.ofNanos(r[2])), pair(r[3], r[4]),
          Instant.ofEpochSecond(r[0], r[1]).plusNanos(r[2]));
    }
    sums.check(66, 62, 62);
  }
}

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

import static java.time.temporal.ChronoUnit.HALF_DAYS;
import static java.time.temporal.ChronoUnit.HOURS;
import static java.time.temporal.ChronoUnit.MICROS;
import static java.time.temporal.ChronoUnit.MILLIS;
import static java.time.temporal.ChronoUnit.MINUTES;
import static java.time.temporal.ChronoUnit.NANOS;
import static java.time.temporal.ChronoUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The cases of threetenbp's {@code TestLocalDateTime} for {@code until}, under its test names,
 * through {@link LocalDateTimeVector#until}.
 */
@DisplayName("PortedUntilTest: until of TestLocalDateTime")
class PortedUntilTest {

  private record Case(LocalDateTime start, LocalDateTime end, ChronoUnit unit, long expected) {
    Case(String start, String end, ChronoUnit unit, long expected) {
      this(LocalDateTime.parse(start), LocalDateTime.parse(end), unit, expected);
    }
  }

  /** The source's {@code provider_until}. */
  private static final List<Case> UNTIL = List.of(
      new Case("2012-06-15T00:00", "2012-06-15T00:00", NANOS, 0),
      new Case("2012-06-15T00:00", "2012-06-15T00:00", MICROS, 0),
      new Case("2012-06-15T00:00", "2012-06-15T00:00", MILLIS, 0),
      new Case("2012-06-15T00:00", "2012-06-15T00:00", SECONDS, 0),
      new Case("2012-06-15T00:00", "2012-06-15T00:00", MINUTES, 0),
      new Case("2012-06-15T00:00", "2012-06-15T00:00", HOURS, 0),
      new Case("2012-06-15T00:00", "2012-06-15T00:00", HALF_DAYS, 0),
      new Case("2012-06-15T00:00", "2012-06-15T00:00:01", NANOS, 1000000000),
      new Case("2012-06-15T00:00", "2012-06-15T00:00:01", MICROS, 1000000),
      new Case("2012-06-15T00:00", "2012-06-15T00:00:01", MILLIS, 1000),
      new Case("2012-06-15T00:00", "2012-06-15T00:00:01", SECONDS, 1),
      new Case("2012-06-15T00:00", "2012-06-15T00:00:01", MINUTES, 0),
      new Case("2012-06-15T00:00", "2012-06-15T00:00:01", HOURS, 0),
      new Case("2012-06-15T00:00", "2012-06-15T00:00:01", HALF_DAYS, 0),
      new Case("2012-06-15T00:00", "2012-06-15T00:01", NANOS, 60000000000L),
      new Case("2012-06-15T00:00", "2012-06-15T00:01", MICROS, 60000000),
      new Case("2012-06-15T00:00", "2012-06-15T00:01", MILLIS, 60000),
      new Case("2012-06-15T00:00", "2012-06-15T00:01", SECONDS, 60),
      new Case("2012-06-15T00:00", "2012-06-15T00:01", MINUTES, 1),
      new Case("2012-06-15T00:00", "2012-06-15T00:01", HOURS, 0),
      new Case("2012-06-15T00:00", "2012-06-15T00:01", HALF_DAYS, 0),
      new Case("2012-06-15T12:30:40.500", "2012-06-15T12:30:39.499", SECONDS, -1),
      new Case("2012-06-15T12:30:40.500", "2012-06-15T12:30:39.500", SECONDS, -1),
      new Case("2012-06-15T12:30:40.500", "2012-06-15T12:30:39.501", SECONDS, 0),
      new Case("2012-06-15T12:30:40.500", "2012-06-15T12:30:40.499", SECONDS, 0),
      new Case("2012-06-15T12:30:40.500", "2012-06-15T12:30:40.500", SECONDS, 0),
      new Case("2012-06-15T12:30:40.500", "2012-06-15T12:30:40.501", SECONDS, 0),
      new Case("2012-06-15T12:30:40.500", "2012-06-15T12:30:41.499", SECONDS, 0),
      new Case("2012-06-15T12:30:40.500", "2012-06-15T12:30:41.500", SECONDS, 1),
      new Case("2012-06-15T12:30:40.500", "2012-06-15T12:30:41.501", SECONDS, 1),
      new Case("2012-06-15T12:30:40.500", "2012-06-16T12:30:39.499", SECONDS, 86400 - 2),
      new Case("2012-06-15T12:30:40.500", "2012-06-16T12:30:39.500", SECONDS, 86400 - 1),
      new Case("2012-06-15T12:30:40.500", "2012-06-16T12:30:39.501", SECONDS, 86400 - 1),
      new Case("2012-06-15T12:30:40.500", "2012-06-16T12:30:40.499", SECONDS, 86400 - 1),
      new Case("2012-06-15T12:30:40.500", "2012-06-16T12:30:40.500", SECONDS, 86400 + 0),
      new Case("2012-06-15T12:30:40.500", "2012-06-16T12:30:40.501", SECONDS, 86400 + 0),
      new Case("2012-06-15T12:30:40.500", "2012-06-16T12:30:41.499", SECONDS, 86400 + 0),
      new Case("2012-06-15T12:30:40.500", "2012-06-16T12:30:41.500", SECONDS, 86400 + 1),
      new Case("2012-06-15T12:30:40.500", "2012-06-16T12:30:41.501", SECONDS, 86400 + 1));

  /** Holds the expected counts to {@code java.time} first, and then the calls of each unit. */
  private static void until(boolean reversed) {
    UNTIL.stream().collect(Collectors.groupingBy(Case::unit)).forEach((unit, cases) ->
        PortedRows.everyRow(cases, rows -> {
          List<LocalDateTime> starts = rows.stream().map(Case::start).toList();
          List<LocalDateTime> ends = rows.stream().map(Case::end).toList();
          for (Case row : rows) {
            long got = reversed ? row.end.until(row.start, unit) : row.start.until(row.end, unit);
            assertEquals(reversed ? -row.expected : row.expected, got, () -> "java.time, " + row);
          }
          assertArrayEquals(
              rows.stream().mapToLong(row -> reversed ? -row.expected : row.expected).toArray(),
              PortedRows.locals(reversed ? ends : starts)
                  .until(PortedRows.locals(reversed ? starts : ends), unit),
              () -> "the rows of " + rows);
        }));
  }

  @Test
  @DisplayName("until gives the whole units of each case, toward zero")
  void test_until() {
    until(false);
  }

  @Test
  @DisplayName("until the start from the end gives the same counts below zero")
  void test_until_reveresed() {
    until(true);
  }
}

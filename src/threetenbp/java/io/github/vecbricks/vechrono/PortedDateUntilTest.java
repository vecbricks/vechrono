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

import static java.time.temporal.ChronoUnit.CENTURIES;
import static java.time.temporal.ChronoUnit.DAYS;
import static java.time.temporal.ChronoUnit.DECADES;
import static java.time.temporal.ChronoUnit.MILLENNIA;
import static java.time.temporal.ChronoUnit.MONTHS;
import static java.time.temporal.ChronoUnit.WEEKS;
import static java.time.temporal.ChronoUnit.YEARS;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The cases of threetenbp's {@code TestLocalDate} for {@code until}, under its test name, through
 * {@link LocalDateVector#until}.
 */
@DisplayName("PortedDateUntilTest: until of TestLocalDate")
class PortedDateUntilTest {

  private record Case(LocalDate start, LocalDate end, ChronoUnit unit, long expected) {
    Case(String start, String end, ChronoUnit unit, long expected) {
      this(LocalDate.parse(start), LocalDate.parse(end), unit, expected);
    }
  }

  /** The source's {@code provider_until}. */
  private static final List<Case> UNTIL = List.of(
      new Case("2012-06-30", "2012-06-30", DAYS, 0),
      new Case("2012-06-30", "2012-06-30", WEEKS, 0),
      new Case("2012-06-30", "2012-06-30", MONTHS, 0),
      new Case("2012-06-30", "2012-06-30", YEARS, 0),
      new Case("2012-06-30", "2012-06-30", DECADES, 0),
      new Case("2012-06-30", "2012-06-30", CENTURIES, 0),
      new Case("2012-06-30", "2012-06-30", MILLENNIA, 0),
      new Case("2012-06-30", "2012-07-01", DAYS, 1),
      new Case("2012-06-30", "2012-07-01", WEEKS, 0),
      new Case("2012-06-30", "2012-07-01", MONTHS, 0),
      new Case("2012-06-30", "2012-07-01", YEARS, 0),
      new Case("2012-06-30", "2012-07-01", DECADES, 0),
      new Case("2012-06-30", "2012-07-01", CENTURIES, 0),
      new Case("2012-06-30", "2012-07-01", MILLENNIA, 0),
      new Case("2012-06-30", "2012-07-07", DAYS, 7),
      new Case("2012-06-30", "2012-07-07", WEEKS, 1),
      new Case("2012-06-30", "2012-07-07", MONTHS, 0),
      new Case("2012-06-30", "2012-07-07", YEARS, 0),
      new Case("2012-06-30", "2012-07-07", DECADES, 0),
      new Case("2012-06-30", "2012-07-07", CENTURIES, 0),
      new Case("2012-06-30", "2012-07-07", MILLENNIA, 0),
      new Case("2012-06-30", "2012-07-29", MONTHS, 0),
      new Case("2012-06-30", "2012-07-30", MONTHS, 1),
      new Case("2012-06-30", "2012-07-31", MONTHS, 1));

  private static LocalDateVector dates(List<Case> rows, Function<Case, LocalDate> date) {
    return LocalDateVector.wrap(
        rows.stream().map(date).mapToLong(LocalDate::toEpochDay).toArray());
  }

  /**
   * As the source does, from the start to the end and back. Holds the expected counts to {@code
   * java.time} first, and then the calls of each unit.
   */
  @Test
  @DisplayName("until gives the whole units of each case, and the same below zero the other way")
  void test_until() {
    UNTIL.stream().collect(Collectors.groupingBy(Case::unit)).forEach((unit, cases) ->
        PortedRows.everyRow(cases, rows -> {
          for (Case row : rows) {
            assertEquals(row.expected, row.start.until(row.end, unit), () -> "java.time, " + row);
            assertEquals(-row.expected, row.end.until(row.start, unit), () -> "java.time, " + row);
          }
          LocalDateVector starts = dates(rows, Case::start);
          LocalDateVector ends = dates(rows, Case::end);
          assertArrayEquals(rows.stream().mapToLong(Case::expected).toArray(),
              starts.until(ends, unit), () -> "the rows of " + rows);
          assertArrayEquals(rows.stream().mapToLong(row -> -row.expected).toArray(),
              ends.until(starts, unit), () -> "the rows of " + rows);
        }));
  }
}

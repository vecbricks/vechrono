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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The cases of threetenbp's {@code TestLocalDate} for the methods of {@link LocalDateVector}, under
 * its test names. {@link PortedRows} brings each case to each lane.
 */
@DisplayName("PortedLocalDateVectorTest: the cases of TestLocalDate, through LocalDateVector")
class PortedLocalDateVectorTest {

  private static LocalDateVector dates(List<LocalDate> rows) {
    return LocalDateVector.ofEpochDay(rows.stream().mapToLong(LocalDate::toEpochDay).toArray());
  }

  private static void refused(long day) {
    assertThrows(DateTimeException.class, () -> LocalDate.ofEpochDay(day), "java.time");
    PortedRows.refused(day, 0, (days, zeros) -> () -> LocalDateVector.ofEpochDay(days));
  }

  @Test
  @DisplayName("ofEpochDay throws for the day after the last")
  void factory_ofEpochDay_aboveMax() {
    refused(LocalDate.MAX.toEpochDay() + 1);
  }

  @Test
  @DisplayName("ofEpochDay throws for the day before the first")
  void factory_ofEpochDay_belowMin() {
    refused(LocalDate.MIN.toEpochDay() - 1);
  }

  /** The source's {@code atStartOfDay(zone)}, in two steps. */
  private static void atStartOfDay(LocalDate date, ZoneId zone, LocalDateTime expected) {
    assertEquals(ZonedDateTime.of(expected, zone), date.atStartOfDay(zone), "java.time");
    PortedRows.everyRow(List.of(date, date.minusDays(1), date.plusDays(1)), rows ->
        ZonedDateTimeVectorTest.check(rows.size(), null, zone,
            i -> rows.get(i).atStartOfDay(zone), dates(rows).atStartOfDay().atZone(zone)));
  }

  @Test
  @DisplayName("atStartOfDay and atZone give midnight in Paris")
  void test_atStartOfDay() {
    atStartOfDay(LocalDate.of(2008, 6, 30), ZoneId.of("Europe/Paris"),
        LocalDateTime.of(2008, 6, 30, 0, 0));
  }

  @Test
  @DisplayName("atStartOfDay and atZone give 01:00 where a gap of Gaza starts at midnight")
  void test_atStartOfDay_dstGap() {
    atStartOfDay(LocalDate.of(2007, 4, 1), ZoneId.of("Asia/Gaza"),
        LocalDateTime.of(2007, 4, 1, 1, 0));
  }
}

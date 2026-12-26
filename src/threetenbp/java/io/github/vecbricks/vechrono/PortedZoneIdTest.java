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

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The cases of threetenbp's {@code TestZoneId} that its {@code TestStandardZoneRules} does not
 * have, under its test names: local times half an hour inside a gap or an overlap. The other dates
 * of these tests are in {@link PortedStandardZoneRulesTest}.
 */
@DisplayName("PortedZoneIdTest: the gaps and overlaps of TestZoneId")
class PortedZoneIdTest {

  private static final ZoneId LONDON = ZoneId.of("Europe/London");
  private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
  private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
  private static final ZoneOffset UTC = ZoneOffset.UTC;
  private static final ZoneOffset PONE = ZoneOffset.ofHours(1);
  private static final ZoneOffset PTWO = ZoneOffset.ofHours(2);
  private static final ZoneOffset MFOUR = ZoneOffset.ofHours(-4);
  private static final ZoneOffset MFIVE = ZoneOffset.ofHours(-5);

  /** Half an hour inside the gap, which {@code atZone} moves the local time out of. */
  private static void gap(VectorWidth width, ZoneId zone, LocalDateTime local, ZoneOffset before,
      ZoneOffset after) {
    var cases = new PortedCases(width, zone);
    cases.gap(local, before, after, local.minusMinutes(30).toInstant(before), before, after);
    cases.check(0, 1);
    atZone(zone, local, ZonedDateTime.ofStrict(local.plusHours(1), after, zone));
  }

  /** Half an hour inside the overlap, where {@code atZone} takes the offset before the change. */
  private static void overlap(VectorWidth width, ZoneId zone, LocalDateTime local,
      ZoneOffset before, ZoneOffset after) {
    var cases = new PortedCases(width, zone);
    cases.overlap(local, before, after);
    cases.check(0, 1);
    atZone(zone, local, ZonedDateTime.ofStrict(local, before, zone));
  }

  /** The type over arrays, at the preferred width alone. */
  private static void atZone(ZoneId zone, LocalDateTime local, ZonedDateTime expected) {
    assertEquals(expected, local.atZone(zone), "java.time");
    PortedRows.aroundLocals(zone, List.of(local), rows -> ZonedDateTimeVectorTest.check(rows.size(),
        null, zone, i -> rows.get(i).atZone(zone), PortedRows.locals(rows).atZone(zone)));
  }

  @ParameterizedTest
  @DisplayName("each rule and atZone resolve the middle of the gap of London in March 2008")
  @EnumSource(VectorWidth.class)
  void test_London_getOffsetInfo_toDST(VectorWidth width) {
    gap(width, LONDON, LocalDateTime.of(2008, 3, 30, 1, 30), UTC, PONE);
  }

  @ParameterizedTest
  @DisplayName("each rule and atZone resolve the middle of the overlap of London in October 2008")
  @EnumSource(VectorWidth.class)
  void test_London_getOffsetInfo_fromDST(VectorWidth width) {
    overlap(width, LONDON, LocalDateTime.of(2008, 10, 26, 1, 30), PONE, UTC);
  }

  @ParameterizedTest
  @DisplayName("each rule and atZone resolve the middle of the gap of Paris in March 2008")
  @EnumSource(VectorWidth.class)
  void test_Paris_getOffsetInfo_toDST(VectorWidth width) {
    gap(width, PARIS, LocalDateTime.of(2008, 3, 30, 2, 30), PONE, PTWO);
  }

  @ParameterizedTest
  @DisplayName("each rule and atZone resolve the middle of the gap of New York in March 2008")
  @EnumSource(VectorWidth.class)
  void test_NewYork_getOffsetInfo_toDST(VectorWidth width) {
    gap(width, NEW_YORK, LocalDateTime.of(2008, 3, 9, 2, 30), MFIVE, MFOUR);
  }

  @ParameterizedTest
  @DisplayName(
      "each rule and atZone resolve the middle of the overlap of New York in November 2008")
  @EnumSource(VectorWidth.class)
  void test_NewYork_getOffsetInfo_fromDST(VectorWidth width) {
    overlap(width, NEW_YORK, LocalDateTime.of(2008, 11, 2, 1, 30), MFOUR, MFIVE);
  }
}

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

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The cases of threetenbp's {@code TestFixedZoneRules}, under its test names. */
@DisplayName("PortedFixedZoneRulesTest: the cases of TestFixedZoneRules, through VChrono")
class PortedFixedZoneRulesTest {

  private static final ZoneOffset PONE = ZoneOffset.ofHours(1);
  private static final ZoneOffset[] RULES = {PONE, ZoneOffset.ofHours(2), ZoneOffset.ofHours(-18)};
  private static final LocalDateTime LDT = LocalDateTime.of(2010, 12, 3, 11, 30);

  @ParameterizedTest
  @DisplayName("a fixed offset is the offset at an instant")
  @EnumSource(VectorWidth.class)
  void test_getOffset_Instant(VectorWidth width) {
    for (ZoneOffset offset : RULES) {
      var cases = new PortedCases(width, offset);
      cases.offsetAt(LDT.toInstant(PONE), offset);
      cases.check(1, 0);
    }
  }

  /**
   * Also the cases of {@code test_getValidOffsets_LDT}, {@code test_getTransition_LDT} and {@code
   * test_isValidOffset_LDT_ZO}: the one offset holds, and no other is kept.
   */
  @ParameterizedTest
  @DisplayName("a fixed offset is the one offset of a local time, whatever offset is kept")
  @EnumSource(VectorWidth.class)
  void test_getOffset_LocalDateTime(VectorWidth width) {
    for (ZoneOffset offset : RULES) {
      var cases = new PortedCases(width, offset);
      cases.oneOffset(LDT, offset);
      cases.check(0, 1);
    }
  }
}

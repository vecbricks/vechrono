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

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;

/**
 * The cases of threetenbp's {@code TestZonedDateTime} for {@link ZonedDateTimeVector#ofLocal},
 * under its test names: a local time put in a zone, with an offset to retain or with none.
 */
class PortedOfLocalTest {

  private static final ZoneOffset PONE = ZoneOffset.ofHours(1);
  private static final ZoneOffset PTWO = ZoneOffset.ofHours(2);
  private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
  private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
  private static final LocalDateTime LOCAL = LocalDateTime.of(2008, 6, 30, 23, 30, 59, 0);

  private static LocalDateTimeVector vector(LocalDateTime local) {
    return LocalDateTimeVector.wrap(
        new long[] {local.toEpochSecond(ZoneOffset.UTC)}, new long[] {local.getNano()});
  }

  /** The local time stays, with the offset that the source expects. */
  private static void ofLocal(
      LocalDateTime local, ZoneId zone, ZoneOffset preferred, ZoneOffset expected) {
    assertEquals(ZonedDateTime.ofStrict(local, expected, zone),
        ZonedDateTime.ofLocal(local, zone, preferred), "java.time");
    var got = ZonedDateTimeVector.ofLocal(vector(local), zone,
        preferred == null ? null : new long[] {preferred.getTotalSeconds()});
    assertEquals(zone, got.getZone());
    assertEquals(expected.getTotalSeconds(), got.getOffset()[0]);
    assertEquals(local.toEpochSecond(expected), got.toEpochSecond()[0]);
    assertEquals(local.getNano(), got.getNano()[0]);
  }

  @Test
  void factory_of_LocalDateTime() {
    ofLocal(LocalDateTime.of(2008, 6, 30, 11, 30, 10, 500), PARIS, null, PTWO);
  }

  @Test
  void factory_of_LocalDateTime_nullDateTime() {
    assertThrows(
        NullPointerException.class, () -> ZonedDateTimeVector.ofLocal(null, PARIS, null));
  }

  @Test
  void factory_of_LocalDateTime_nullZone() {
    assertThrows(
        NullPointerException.class, () -> ZonedDateTimeVector.ofLocal(vector(LOCAL), null, null));
  }

  @Test
  void factory_ofStrict_LDT_ZI_ZO() {
    ofLocal(LocalDateTime.of(2008, 6, 30, 11, 30, 10, 500), PARIS, PTWO, PTWO);
  }

  @Test
  void test_withZoneSameLocal() {
    ofLocal(LOCAL, PTWO, PONE, PTWO);
  }

  @Test
  void test_withZoneSameLocal_noChange() {
    ofLocal(LOCAL, PONE, PONE, PONE);
  }

  @Test
  void test_withZoneSameLocal_retainOffset1() {
    ZoneOffset four = ZoneOffset.ofHours(-4);
    ofLocal(LocalDateTime.of(2008, 11, 2, 1, 30, 59), NEW_YORK, four, four);
  }

  @Test
  void test_withZoneSameLocal_retainOffset2() {
    ZoneOffset five = ZoneOffset.ofHours(-5);
    ofLocal(LocalDateTime.of(2008, 11, 2, 1, 30, 59), NEW_YORK, five, five);
  }

  @Test
  void test_withZoneSameLocal_null() {
    assertThrows(NullPointerException.class,
        () -> ZonedDateTimeVector.ofLocal(vector(LOCAL), null, new long[] {3600}));
  }
}

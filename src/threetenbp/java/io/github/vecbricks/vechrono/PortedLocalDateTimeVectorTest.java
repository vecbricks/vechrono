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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

/**
 * The cases of threetenbp's {@code TestLocalDateTime} for the methods of {@link
 * LocalDateTimeVector}, under its test names. Each loop of the source is one call.
 */
class PortedLocalDateTimeVectorTest {

  private static final int COUNT = 100_000;
  private static final ZoneOffset OFFSET_PONE = ZoneOffset.ofHours(1);
  private static final ZoneOffset OFFSET_PTWO = ZoneOffset.ofHours(2);
  private static final LocalDateTime EPOCH = LocalDateTime.of(1970, 1, 1, 0, 0);

  private static LocalDateTimeVector vector(IntFunction<LocalDateTime> row) {
    LocalDateTime[] rows = IntStream.range(0, COUNT).mapToObj(row).toArray(LocalDateTime[]::new);
    return LocalDateTimeVector.wrap(
        Arrays.stream(rows).mapToLong(r -> r.toEpochSecond(ZoneOffset.UTC)).toArray(),
        Arrays.stream(rows).mapToLong(LocalDateTime::getNano).toArray());
  }

  private static void ofInstant(long second, int nano, ZoneId zone, LocalDateTime expected) {
    var got = LocalDateTimeVector.ofInstant(
        InstantVector.wrap(new long[] {second}, new long[] {nano}), zone);
    assertEquals(expected.toEpochSecond(ZoneOffset.UTC), got.secondArray()[0]);
    assertEquals(expected.getNano(), got.nanoArray()[0]);
  }

  @Test
  void factory_ofInstant_zone() {
    ofInstant(86_400 + 3600 + 120 + 4, 500, ZoneId.of("Europe/Paris"),
        LocalDateTime.of(1970, 1, 2, 2, 2, 4, 500));
  }

  @Test
  void factory_ofInstant_offset() {
    ofInstant(86_400 + 3600 + 120 + 4, 500, ZoneOffset.ofHours(-2),
        LocalDateTime.of(1970, 1, 1, 23, 2, 4, 500));
  }

  @Test
  void factory_ofInstant_offsetBeforeEpoch() {
    ofInstant(-86_400 + 4, 500, OFFSET_PTWO, LocalDateTime.of(1969, 12, 31, 2, 0, 4, 500));
  }

  /** The source's instant is one second past what a {@code LocalDateTime} holds. */
  @Test
  void factory_ofInstant_instantTooBig() {
    var in = InstantVector.wrap(
        new long[] {LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC) + 1}, new long[1]);
    assertThrows(
        DateTimeException.class, () -> LocalDateTimeVector.ofInstant(in, ZoneOffset.UTC));
  }

  @Test
  void factory_ofInstant_instantTooSmall() {
    var in = InstantVector.wrap(
        new long[] {LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC) - 1}, new long[1]);
    assertThrows(
        DateTimeException.class, () -> LocalDateTimeVector.ofInstant(in, ZoneOffset.UTC));
  }

  @Test
  void factory_ofInstant_nullInstant() {
    assertThrows(
        NullPointerException.class, () -> LocalDateTimeVector.ofInstant(null, ZoneOffset.UTC));
  }

  @Test
  void factory_ofInstant_nullZone() {
    var in = InstantVector.wrap(new long[1], new long[1]);
    assertThrows(NullPointerException.class, () -> LocalDateTimeVector.ofInstant(in, null));
  }

  private static void atZone(LocalDateTime local, ZoneId zone, LocalDateTime expected,
      ZoneOffset offset) {
    var in = LocalDateTimeVector.wrap(
        new long[] {local.toEpochSecond(ZoneOffset.UTC)}, new long[] {local.getNano()});
    ZonedDateTimeVector got = in.atZone(zone);
    assertEquals(zone, got.getZone());
    assertEquals(offset.getTotalSeconds(), got.getOffset()[0]);
    assertEquals(expected.toEpochSecond(ZoneOffset.UTC), got.toLocalDateTime().secondArray()[0]);
    assertEquals(expected.getNano(), got.getNano()[0]);
  }

  @Test
  void test_atZone() {
    LocalDateTime local = LocalDateTime.of(2008, 6, 30, 11, 30);
    atZone(local, ZoneId.of("Europe/Paris"), local, OFFSET_PTWO);
  }

  @Test
  void test_atZone_Offset() {
    LocalDateTime local = LocalDateTime.of(2008, 6, 30, 11, 30);
    atZone(local, OFFSET_PTWO, local, OFFSET_PTWO);
  }

  @Test
  void test_atZone_dstGap() {
    ZoneId gaza = ZoneId.of("Asia/Gaza");
    LocalDateTime end = LocalDateTime.of(2007, 4, 1, 1, 0);
    atZone(LocalDateTime.of(2007, 4, 1, 0, 0), gaza, end, end.atZone(gaza).getOffset());
  }

  @Test
  void test_atZone_dstOverlap() {
    LocalDateTime local = LocalDateTime.of(2007, 10, 28, 2, 30);
    atZone(local, ZoneId.of("Europe/Paris"), local, OFFSET_PTWO);
  }

  @Test
  void test_atZone_nullTimeZone() {
    var in = LocalDateTimeVector.wrap(new long[1], new long[1]);
    assertThrows(NullPointerException.class, () -> in.atZone(null));
  }

  private static void ofEpochSecond(int sign) {
    LocalDateTime base = LocalDateTime.of(1970, 1, 1, 2, 0, 0, 500);
    long[] nano = new long[COUNT];
    Arrays.fill(nano, 500);
    var got = LocalDateTimeVector.ofEpochSecond(
        LongStream.range(0, COUNT).map(i -> sign * i).toArray(), nano, OFFSET_PTWO);
    var expected = vector(i -> base.plusSeconds(sign * i));
    assertArrayEquals(expected.secondArray(), got.secondArray());
    assertArrayEquals(expected.nanoArray(), got.nanoArray());
  }

  @Test
  void factory_ofEpochSecond_longOffset_afterEpoch() {
    ofEpochSecond(1);
  }

  @Test
  void factory_ofEpochSecond_longOffset_beforeEpoch() {
    ofEpochSecond(-1);
  }

  private static void refused(long second, long nano) {
    assertThrows(DateTimeException.class, () -> LocalDateTimeVector.ofEpochSecond(
        new long[] {second}, new long[] {nano}, OFFSET_PONE));
  }

  @Test
  void factory_ofEpochSecond_longOffset_tooBig() {
    refused(Long.MAX_VALUE, 500);
  }

  @Test
  void factory_ofEpochSecond_longOffset_tooSmall() {
    refused(Long.MIN_VALUE, 500);
  }

  @Test
  void factory_ofEpochSecond_badNanos_toBig() {
    refused(0, 1000000000);
  }

  @Test
  void factory_ofEpochSecond_badNanos_toSmall() {
    refused(0, -1);
  }

  @Test
  void factory_ofEpochSecond_longOffset_nullOffset() {
    assertThrows(NullPointerException.class, () -> LocalDateTimeVector.ofEpochSecond(
        new long[] {0}, new long[] {500}, (ZoneOffset) null));
  }

  @Test
  void test_toEpochSecond_afterEpoch() {
    var in = vector(EPOCH::plusSeconds);
    for (int hours = -5; hours < 5; hours++) {
      int seconds = hours * 3600;
      assertArrayEquals(LongStream.range(0, COUNT).map(j -> j - seconds).toArray(),
          in.toEpochSecond(ZoneOffset.ofHours(hours)));
    }
  }

  @Test
  void test_toEpochSecond_beforeEpoch() {
    assertArrayEquals(LongStream.range(0, COUNT).map(i -> -i).toArray(),
        vector(EPOCH::minusSeconds).toEpochSecond(ZoneOffset.UTC));
  }
}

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
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * The cases of threetenbp's {@code TestInstant} for the methods of {@link InstantVector}, under
 * its test names. Each table is one call, a case a row.
 */
@DisplayName("PortedInstantVectorTest: the cases of TestInstant, through InstantVector")
class PortedInstantVectorTest {

  private static final long MIN_SECOND = Instant.MIN.getEpochSecond();
  private static final long MAX_SECOND = Instant.MAX.getEpochSecond();

  private static long[] column(long[][] rows, int column) {
    return Arrays.stream(rows).mapToLong(row -> row[column]).toArray();
  }

  /** Holds the two words to the columns from {@code first} on. */
  private static void check(long[][] rows, int first, InstantVector got) {
    assertArrayEquals(column(rows, first), got.getEpochSecond());
    assertArrayEquals(column(rows, first + 1), got.getNano());
  }

  private static InstantVector instants(long[][] rows) {
    return InstantVector.ofEpochSecond(column(rows, 0), column(rows, 1));
  }

  /** Also {@code factory_seconds_long}, whose cases have no adjustment. */
  @Test
  @DisplayName("ofEpochSecond takes adjustments below zero and up to a second")
  void factory_seconds_long_long() {
    List<long[]> rows = new ArrayList<>();
    for (long i = -2; i <= 2; i++) {
      for (int j = 0; j < 10; j++) {
        rows.add(new long[] {i, j, i, j});
      }
      for (int j = -10; j < 0; j++) {
        rows.add(new long[] {i, j, i - 1, j + 1000000000});
      }
      for (int j = 999999990; j < 1000000000; j++) {
        rows.add(new long[] {i, j, i, j});
      }
    }
    long[][] table = rows.toArray(long[][]::new);
    check(table, 2, instants(table));
  }

  @Test
  @DisplayName("ofEpochSecond borrows a second for an adjustment of -1")
  void factory_seconds_long_long_nanosNegativeAdjusted() {
    long[][] row = {{2, -1, 1, 999999999}};
    check(row, 2, instants(row));
  }

  @Test
  @DisplayName("ofEpochSecond throws for a second past the last instant")
  void factory_seconds_long_long_tooBig() {
    refused(DateTimeException.class, () -> instants(new long[][] {{MAX_SECOND, 1000000000}}));
  }

  @Test
  @DisplayName("ofEpochSecond throws ArithmeticException where the sum is no long")
  void factory_seconds_long_long_tooBigBig() {
    refused(ArithmeticException.class,
        () -> instants(new long[][] {{Long.MAX_VALUE, Long.MAX_VALUE}}));
  }

  @Test
  @DisplayName("plusSeconds adds one delta for all rows, and one a row")
  void plusSeconds_long() {
    long[][] rows = PortedInstantTest.PLUS_SECONDS;
    check(rows, 3, instants(rows).plusSeconds(column(rows, 2)));
    for (long[] row : rows) {
      long[][] one = {row};
      check(one, 3, instants(one).plusSeconds(row[2]));
    }
  }

  @Test
  @DisplayName("plusSeconds throws ArithmeticException past the greatest long")
  void plusSeconds_long_overflowTooBig() {
    plusSecondsRefused(1, Long.MAX_VALUE);
  }

  @Test
  @DisplayName("plusSeconds throws ArithmeticException past the least long")
  void plusSeconds_long_overflowTooSmall() {
    plusSecondsRefused(-1, Long.MIN_VALUE);
  }

  private static void plusSecondsRefused(long second, long delta) {
    var in = instants(new long[][] {{second, 0}});
    refused(ArithmeticException.class, () -> in.plusSeconds(delta));
    refused(ArithmeticException.class, () -> in.plusSeconds(new long[] {delta}));
  }

  @Test
  @DisplayName("plusNanos adds one delta for all rows, and one a row")
  void plusNanos_long() {
    long[][] rows = PortedInstantTest.PLUS_NANOS;
    check(rows, 3, instants(rows).plusNanos(column(rows, 2)));
    for (long[] row : rows) {
      long[][] one = {row};
      check(one, 3, instants(one).plusNanos(row[2]));
    }
  }

  @Test
  @DisplayName("plusNanos throws for a nanosecond past the last instant")
  void plusNanos_long_overflowTooBig() {
    plusNanosRefused(MAX_SECOND, 999999999, 1);
  }

  @Test
  @DisplayName("plusNanos throws for a nanosecond before the first instant")
  void plusNanos_long_overflowTooSmall() {
    plusNanosRefused(MIN_SECOND, 0, -1);
  }

  private static void plusNanosRefused(long second, long nano, long delta) {
    var in = instants(new long[][] {{second, nano}});
    refused(DateTimeException.class, () -> in.plusNanos(delta));
    refused(DateTimeException.class, () -> in.plusNanos(new long[] {delta}));
  }

  /** The table of {@code provider_factory_millis_long}: millis, nanos added, second, nano. */
  private static final long[][] MILLIS = {
      {0, 0, 0, 0},
      {0, 999999, 0, 999999},
      {1, 0, 0, 1000000},
      {1, 1, 0, 1000001},
      {2, 0, 0, 2000000},
      {999, 0, 0, 999000000},
      {1000, 0, 1, 0},
      {1001, 0, 1, 1000000},
      {-1, 1, -1, 999000001},
      {-1, 0, -1, 999000000},
      {-2, 999999, -1, 998999999},
      {-2, 0, -1, 998000000},
      {-999, 0, -1, 1000000},
      {-1000, 0, -1, 0},
      {-1001, 0, -2, 999000000},
      {Long.MAX_VALUE, 0, Long.MAX_VALUE / 1000, (int) (Long.MAX_VALUE % 1000) * 1000000},
      {Long.MAX_VALUE - 1, 0, (Long.MAX_VALUE - 1) / 1000,
          (int) ((Long.MAX_VALUE - 1) % 1000) * 1000000},
      {Long.MIN_VALUE, 0, (Long.MIN_VALUE / 1000) - 1,
          (int) (Long.MIN_VALUE % 1000) * 1000000 + 1000000000},
      {Long.MIN_VALUE, 1, (Long.MIN_VALUE / 1000) - 1,
          (int) (Long.MIN_VALUE % 1000) * 1000000 + 1000000000 + 1},
      {Long.MIN_VALUE + 1, 0, ((Long.MIN_VALUE + 1) / 1000) - 1,
          (int) ((Long.MIN_VALUE + 1) % 1000) * 1000000 + 1000000000},
      {Long.MIN_VALUE + 1, 1, ((Long.MIN_VALUE + 1) / 1000) - 1,
          (int) ((Long.MIN_VALUE + 1) % 1000) * 1000000 + 1000000000 + 1},
  };

  @Test
  @DisplayName("ofEpochMilli splits each count, and toEpochMilli gives it back")
  void factory_millis_long() {
    InstantVector got = InstantVector.ofEpochMilli(column(MILLIS, 0)).plusNanos(column(MILLIS, 1));
    check(MILLIS, 2, got);
    assertArrayEquals(column(MILLIS, 0), got.toEpochMilli());
  }

  @Test
  @DisplayName("toEpochMilli rounds down to a millisecond")
  void test_toEpochMilli() {
    long[][] rows = {{1, 1000000, 1001}, {1, 2000000, 1002}, {1, 567, 1000},
        {Long.MAX_VALUE / 1000, 0, (Long.MAX_VALUE / 1000) * 1000},
        {Long.MIN_VALUE / 1000, 0, (Long.MIN_VALUE / 1000) * 1000},
        {0, -1000000, -1}, {0, 1000000, 1}, {0, 999999, 0}, {0, 1, 0}, {0, 0, 0}, {0, -1, -1},
        {0, -999999, -1}, {0, -1000000, -1}, {0, -1000001, -2}};
    assertArrayEquals(column(rows, 2), instants(rows).toEpochMilli());
  }

  @Test
  @DisplayName("toEpochMilli throws for a second past the last count")
  void test_toEpochMilli_tooBig() {
    var in = instants(new long[][] {{Long.MAX_VALUE / 1000 + 1, 0}});
    refused(ArithmeticException.class, in::toEpochMilli);
  }

  @Test
  @DisplayName("toEpochMilli throws a millisecond past the greatest long")
  void test_toEpochMilli_tooBigDueToNanos() {
    var in = InstantVector.ofEpochMilli(new long[] {Long.MAX_VALUE}).plusNanos(1_000_000);
    refused(ArithmeticException.class, in::toEpochMilli);
  }

  @Test
  @DisplayName("toEpochMilli throws for a second before the first count")
  void test_toEpochMilli_tooSmall() {
    var in = instants(new long[][] {{Long.MIN_VALUE / 1000 - 1, 0}});
    refused(ArithmeticException.class, in::toEpochMilli);
  }

  @Test
  @DisplayName("toEpochMilli throws a millisecond before the least long")
  void test_toEpochMilli_tooSmallDueToNanos() {
    var in = InstantVector.ofEpochMilli(new long[] {Long.MIN_VALUE}).plusNanos(-1_000_000);
    refused(ArithmeticException.class, in::toEpochMilli);
  }

  private static void refused(Class<? extends Exception> thrown, Executable call) {
    assertEquals(thrown, assertThrows(thrown, call).getClass());
  }

  @Test
  @DisplayName("truncatedTo SECONDS goes down to the whole second, before 1970 too")
  void test_truncatedTo() {
    // The nanosecond adjustment of the source, and the second that it expects.
    long[][] table = {
        {2, 1000000, 2}, {2, -1000000, 1}, {0, -1000000, -1},
        {-1, 0, -1}, {-1, -1000000, -2}, {-2, 0, -2},
    };
    for (long[] row : table) {
      assertEquals(Instant.ofEpochSecond(row[2]),
          Instant.ofEpochSecond(row[0], row[1]).truncatedTo(ChronoUnit.SECONDS), "java.time");
    }
    InstantVector got = instants(table).truncatedTo(ChronoUnit.SECONDS);
    assertArrayEquals(column(table, 2), got.getEpochSecond());
    assertArrayEquals(new long[table.length], got.getNano());
  }
}

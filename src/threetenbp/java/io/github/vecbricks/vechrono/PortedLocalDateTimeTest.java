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

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.Month;
import java.time.Year;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.function.IntToLongFunction;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The cases of threetenbp's {@code TestLocalDateTime} on zones and sums, under its test names. */
@DisplayName("PortedLocalDateTimeTest: the cases of TestLocalDateTime, through VChrono")
class PortedLocalDateTimeTest {

  private static final ZoneOffset PTWO = ZoneOffset.ofHours(2);
  private static final ZoneOffset MTWO = ZoneOffset.ofHours(-2);
  private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
  private static final ZoneId GAZA = ZoneId.of("Asia/Gaza");
  private static final LocalDateTime BASE =
      LocalDateTime.of(2007, 7, 15, 12, 30, 40, 987_654_321);
  private static final LocalDateTime MIDNIGHT = LocalDateTime.of(2007, 7, 15, 0, 0);
  private static final LocalDateTime EPOCH = LocalDateTime.of(1970, 1, 1, 0, 0);

  // ofInstant

  @ParameterizedTest
  @DisplayName("toLocal gives the local time of a zone, Paris")
  @EnumSource(VectorWidth.class)
  void factory_ofInstant_zone(VectorWidth width) {
    var cases = new PortedCases(width, PARIS);
    cases.localAt(Instant.ofEpochSecond(86_400 + 3600 + 120 + 4, 500),
        LocalDateTime.of(1970, 1, 2, 2, 2, 4, 500));
    cases.check(1, 0);
  }

  @ParameterizedTest
  @DisplayName("toLocal gives the local time of an offset, on the day before")
  @EnumSource(VectorWidth.class)
  void factory_ofInstant_offset(VectorWidth width) {
    var cases = new PortedCases(width, MTWO);
    cases.localAt(Instant.ofEpochSecond(86_400 + 3600 + 120 + 4, 500),
        LocalDateTime.of(1970, 1, 1, 23, 2, 4, 500));
    cases.check(1, 0);
  }

  @ParameterizedTest
  @DisplayName("toLocal gives the local time of an offset before 1970")
  @EnumSource(VectorWidth.class)
  void factory_ofInstant_offsetBeforeEpoch(VectorWidth width) {
    var cases = new PortedCases(width, PTWO);
    cases.localAt(Instant.ofEpochSecond(-86_400 + 4, 500),
        LocalDateTime.of(1969, 12, 31, 2, 0, 4, 500));
    cases.check(1, 0);
  }

  // ofEpochSecond

  @ParameterizedTest
  @DisplayName("toLocal is right for 100,000 seconds from 1970 on")
  @EnumSource(VectorWidth.class)
  void factory_ofEpochSecond_longOffset_afterEpoch(VectorWidth width) {
    ofEpochSecond(width, 1);
  }

  @ParameterizedTest
  @DisplayName("toLocal is right for 100,000 seconds back from 1970")
  @EnumSource(VectorWidth.class)
  void factory_ofEpochSecond_longOffset_beforeEpoch(VectorWidth width) {
    ofEpochSecond(width, -1);
  }

  private static void ofEpochSecond(VectorWidth width, int sign) {
    var cases = new PortedCases(width, PTWO);
    LocalDateTime base = LocalDateTime.of(1970, 1, 1, 2, 0, 0, 500);
    for (int i = 0; i < 100_000; i++) {
      cases.localAt(Instant.ofEpochSecond(sign * i, 500), base.plusSeconds(sign * i));
    }
    cases.check(100_000, 0);
  }

  // plusSeconds and plusNanos

  private static Pair pair(Duration duration) {
    return new Pair(duration.getSeconds(), duration.getNano());
  }

  /** The sum of a date-time and a delta, which the source reads field by field. */
  private static void add(
      PortedSums sums, LocalDateTime value, Duration delta, LocalDateTime expected) {
    sums.add(Pair.of(value), pair(delta), Pair.of(expected),
        value.plus(delta).toInstant(ZoneOffset.UTC));
  }

  @ParameterizedTest
  @DisplayName("plusNanos adds a Duration of seconds and nanoseconds to a local time")
  @EnumSource(VectorWidth.class)
  void test_plus_adjuster(VectorWidth width) {
    var sums = new PortedSums(width);
    add(sums, BASE, Duration.ofSeconds(62, 3),
        LocalDateTime.of(2007, 7, 15, 12, 31, 42, 987_654_324));
    sums.check(1, 1, 1);
  }

  @ParameterizedTest
  @DisplayName("plusNanos adds one second to each second of an hour and more")
  @EnumSource(VectorWidth.class)
  void test_plusSeconds_one(VectorWidth width) {
    var sums = new PortedSums(width);
    for (int i = 0; i < 3700; i++) {
      add(sums, clock(i, 0), Duration.ofSeconds(1), clock(i + 1, 0));
    }
    sums.check(3700, 3700, 3700);
  }

  /** The date-time so many seconds after midnight, by its hour, minute and second. */
  private static LocalDateTime clock(int second, int nano) {
    return MIDNIGHT.withHour(second / 3600).withMinute(second / 60 % 60).withSecond(second % 60)
        .withNano(nano);
  }

  @ParameterizedTest
  @DisplayName("plusNanos adds up to 61 minutes to midnight, forward and back")
  @EnumSource(VectorWidth.class)
  void test_plusSeconds_fromZero(VectorWidth width) {
    var sums = new PortedSums(width);
    for (int i = -3660; i <= 3660; i += 30) {
      add(sums, MIDNIGHT, Duration.ofSeconds(i), fromZero(i, 0));
    }
    sums.check(245, 245, 245);
  }

  /** From 22:59 of the day before to 01:01, which is where the source's iterators walk. */
  private static LocalDateTime fromZero(int second, int nano) {
    return second < 0 ? clock(86_400 + second, nano).withDayOfMonth(14) : clock(second, nano);
  }

  @ParameterizedTest
  @DisplayName("a day of seconds changes the date alone")
  @EnumSource(VectorWidth.class)
  void test_plusSeconds_noChange_oneDay(VectorWidth width) {
    var sums = new PortedSums(width);
    add(sums, BASE, Duration.ofSeconds(24 * 60 * 60), BASE.withDayOfMonth(16));
    sums.check(1, 1, 1);
  }

  @ParameterizedTest
  @DisplayName("plusNanos adds half a second to each half second of an hour and more")
  @EnumSource(VectorWidth.class)
  void test_plusNanos_halfABillion(VectorWidth width) {
    var sums = new PortedSums(width);
    for (int i = 0; i < 7400; i++) {
      add(sums, clock(i / 2, i % 2 * 500_000_000), Duration.ofNanos(500_000_000),
          clock((i + 1) / 2, (i + 1) % 2 * 500_000_000));
    }
    sums.check(7400, 7400, 7400);
  }

  @ParameterizedTest
  @DisplayName("plusNanos adds up to 61 minutes of half seconds to midnight, forward and back")
  @EnumSource(VectorWidth.class)
  void test_plusNanos_fromZero(VectorWidth width) {
    var sums = new PortedSums(width);
    for (int half = -7320; half <= 7320; half += 15) {
      add(sums, MIDNIGHT, Duration.ofNanos(half * 500_000_000L),
          fromZero(Math.floorDiv(half, 2), Math.floorMod(half, 2) * 500_000_000));
    }
    sums.check(977, 977, 977);
  }

  @ParameterizedTest
  @DisplayName("a day of nanoseconds changes the date alone")
  @EnumSource(VectorWidth.class)
  void test_plusNanos_noChange_oneDay(VectorWidth width) {
    var sums = new PortedSums(width);
    add(sums, BASE, Duration.ofNanos(24 * 60 * 60 * 1_000_000_000L), BASE.withDayOfMonth(16));
    sums.check(1, 1, 1);
  }

  // atZone, whose expected values the source gives as a ZonedDateTime: here its instant

  @ParameterizedTest
  @DisplayName("toInstant takes the summer offset of Paris in June")
  @EnumSource(VectorWidth.class)
  void test_atZone(VectorWidth width) {
    var cases = new PortedCases(width, PARIS);
    LocalDateTime local = LocalDateTime.of(2008, 6, 30, 11, 30);
    cases.instantOf(local, local.toInstant(PTWO));
    cases.check(0, 1);
  }

  @ParameterizedTest
  @DisplayName("toInstant takes a fixed offset as the zone")
  @EnumSource(VectorWidth.class)
  void test_atZone_Offset(VectorWidth width) {
    var cases = new PortedCases(width, PTWO);
    LocalDateTime local = LocalDateTime.of(2008, 6, 30, 11, 30);
    cases.instantOf(local, local.toInstant(PTWO));
    cases.check(0, 1);
  }

  /** The local time is the first of the gap, and the expected one is where the gap ends. */
  @ParameterizedTest
  @DisplayName("toInstant moves the start of a gap of Gaza to its end")
  @EnumSource(VectorWidth.class)
  void test_atZone_dstGap(VectorWidth width) {
    var cases = new PortedCases(width, GAZA);
    cases.instantOf(LocalDateTime.of(2007, 4, 1, 0, 0),
        LocalDateTime.of(2007, 4, 1, 1, 0).atZone(GAZA).toInstant());
    cases.check(0, 1);
  }

  @ParameterizedTest
  @DisplayName("toInstant takes the earlier offset in an overlap of Paris")
  @EnumSource(VectorWidth.class)
  void test_atZone_dstOverlap(VectorWidth width) {
    var cases = new PortedCases(width, PARIS);
    LocalDateTime local = LocalDateTime.of(2007, 10, 28, 2, 30);
    cases.instantOf(local, local.toInstant(PTWO));
    cases.check(0, 1);
  }

  // toEpochSecond

  @ParameterizedTest
  @DisplayName("toInstant is right for 100,000 seconds from 1970 on, at ten offsets")
  @EnumSource(VectorWidth.class)
  void test_toEpochSecond_afterEpoch(VectorWidth width) {
    for (int hours = -5; hours < 5; hours++) {
      var cases = new PortedCases(width, ZoneOffset.ofHours(hours));
      for (int j = 0; j < 100_000; j++) {
        cases.instantOf(EPOCH.plusSeconds(j), Instant.ofEpochSecond(j - hours * 3600));
      }
      cases.check(0, 100_000);
    }
  }

  @ParameterizedTest
  @DisplayName("toInstant is right for 100,000 seconds back from 1970, at UTC")
  @EnumSource(VectorWidth.class)
  void test_toEpochSecond_beforeEpoch(VectorWidth width) {
    var cases = new PortedCases(width, ZoneOffset.UTC);
    for (int i = 0; i < 100_000; i++) {
      cases.instantOf(EPOCH.minusSeconds(i), Instant.ofEpochSecond(-i));
    }
    cases.check(0, 100_000);
  }

  // get*

  @ParameterizedTest
  @DisplayName("getYear, getMonthValue and getDayOfMonth give the source's sample dates")
  @EnumSource(VectorWidth.class)
  void test_get_dates(VectorWidth width) {
    for (int i = 0; i < DATES.length; i++) {
      LocalDateTime a = sample(i);
      assertEquals(DATES[i][0], a.getYear(), "java.time");
      assertEquals(DATES[i][1], a.getMonthValue(), "java.time");
      assertEquals(DATES[i][2], a.getDayOfMonth(), "java.time");
    }
    CalendarField[] fields =
        {CalendarField.YEAR, CalendarField.MONTH, CalendarField.DAY_OF_MONTH};
    for (int f = 0; f < fields.length; f++) {
      int part = f;
      samples(width, fields[f], row -> DATES[row][part]);
    }
  }

  @ParameterizedTest
  @DisplayName("getDayOfYear is the days of the months before and the day of the month")
  @EnumSource(VectorWidth.class)
  void test_getDOY(VectorWidth width) {
    IntToLongFunction dayOfYear = row -> {
      int[] date = DATES[row];
      int total = date[2];
      for (int month = 1; month < date[1]; month++) {
        total += Month.of(month).length(Year.isLeap(date[0]));
      }
      return total;
    };
    for (int i = 0; i < DATES.length; i++) {
      assertEquals(dayOfYear.applyAsLong(i), sample(i).getDayOfYear(), "java.time");
    }
    samples(width, CalendarField.DAY_OF_YEAR, dayOfYear);
  }

  private static final int[][] DATES = {
      {2008, 7, 5}, {2007, 7, 5}, {2006, 7, 5}, {2005, 7, 5}, {2004, 1, 1}, {-1, 1, 2}};

  private static LocalDateTime sample(int row) {
    return LocalDateTime.of(DATES[row][0], DATES[row][1], DATES[row][2], 12, 30);
  }

  /** The field of the sample dates in each lane, in each shape. */
  private static void samples(VectorWidth width, CalendarField field, IntToLongFunction want) {
    VectorSpecies<Long> species = width.species();
    for (Shape shape : Shape.values()) {
      // One long of nanoseconds does not hold the year -1.
      int held = shape == Shape.NANOS ? DATES.length - 1 : DATES.length;
      for (int first = 0; first < held; first++) {
        long[] in = new long[species.length()];
        long[] expected = new long[species.length()];
        for (int lane = 0; lane < in.length; lane++) {
          int row = (first + lane) % held;
          in[lane] = shape.first(Pair.of(sample(row)));
          expected[lane] = want.applyAsLong(row);
        }
        assertArrayEquals(expected,
            field.run(shape, LongVector.fromArray(species, in, 0), null).toArray(),
            field + " of " + shape);
      }
    }
  }
}

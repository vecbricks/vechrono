/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static io.github.vecbricks.vechrono.InstantVectorTest.LENGTHS;
import static io.github.vecbricks.vechrono.InstantVectorTest.bitmaps;
import static io.github.vecbricks.vechrono.InstantVectorTest.on;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.IsoFields;
import java.time.temporal.JulianFields;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalField;
import java.time.temporal.TemporalUnit;
import java.time.temporal.UnsupportedTemporalTypeException;
import java.time.temporal.ValueRange;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** The fields of {@link ZonedDateTimeVector} against {@code ZonedDateTime}, row by row. */
class ZonedFieldsTest {

  private static final List<String> ZONES = List.of("Z", "+18:00", "-18:00", "+05:30",
      "America/New_York", "Europe/Paris", "Australia/Lord_Howe", "Pacific/Apia");

  /** A getter in both forms, and the {@code ZonedDateTime} method it equals. */
  private record Getter(String name, Function<ZonedDateTimeVector, long[]> made,
      BiFunction<ZonedDateTimeVector, long[], long[]> into, ToIntFunction<ZonedDateTime> of) {}

  private static final List<Getter> GETTERS = List.of(
      new Getter("getYear", ZonedDateTimeVector::getYear, ZonedDateTimeVector::getYear,
          ZonedDateTime::getYear),
      new Getter("getMonthValue", ZonedDateTimeVector::getMonthValue,
          ZonedDateTimeVector::getMonthValue, ZonedDateTime::getMonthValue),
      new Getter("getDayOfMonth", ZonedDateTimeVector::getDayOfMonth,
          ZonedDateTimeVector::getDayOfMonth, ZonedDateTime::getDayOfMonth),
      new Getter("getDayOfYear", ZonedDateTimeVector::getDayOfYear,
          ZonedDateTimeVector::getDayOfYear, ZonedDateTime::getDayOfYear),
      new Getter("getHour", ZonedDateTimeVector::getHour, ZonedDateTimeVector::getHour,
          ZonedDateTime::getHour),
      new Getter("getMinute", ZonedDateTimeVector::getMinute, ZonedDateTimeVector::getMinute,
          ZonedDateTime::getMinute),
      new Getter("getSecond", ZonedDateTimeVector::getSecond, ZonedDateTimeVector::getSecond,
          ZonedDateTime::getSecond));

  static Map<String, Executable> faultCatchers() {
    return Map.<String, Executable>of(
        "zoned.fieldsAtUtc", () -> new ZonedFieldsTest().theFieldsAreThoseOfTheLocalTime())
        .entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
            e -> () -> PlantedFaultTest.assertCaught(e.getKey(), e.getValue())));
  }

  private static List<TemporalField> fields() {
    var fields = new ArrayList<TemporalField>(Arrays.asList(ChronoField.values()));
    fields.addAll(List.of(IsoFields.DAY_OF_QUARTER, IsoFields.QUARTER_OF_YEAR,
        IsoFields.WEEK_OF_WEEK_BASED_YEAR, IsoFields.WEEK_BASED_YEAR, JulianFields.JULIAN_DAY,
        WeekFields.ISO.dayOfWeek(), WeekFields.SUNDAY_START.weekOfYear()));
    return fields;
  }

  /**
   * Holds every getter, and {@code get} of every field, to {@code expected} on each valid row, in
   * both forms. Each result is an array of its own.
   */
  private static void check(ZonedDateTimeVector zoned, IntFunction<ZonedDateTime> expected) {
    int length = zoned.length();
    long[] valid = zoned.validArray();
    for (Getter getter : GETTERS) {
      long[] into = new long[length];
      assertSame(into, getter.into().apply(zoned, into), getter.name());
      long[] made = getter.made().apply(zoned);
      for (int i = 0; i < length; i++) {
        if (on(valid, i)) {
          ZonedDateTime want = expected.apply(i);
          String row = getter.name() + ", row " + i + ", " + want;
          assertEquals(getter.of().applyAsInt(want), into[i], row);
          assertEquals(into[i], made[i], row);
        }
      }
    }
    for (TemporalField field : fields()) {
      checkField(zoned, expected, field);
    }
  }

  private static void checkField(ZonedDateTimeVector zoned, IntFunction<ZonedDateTime> expected,
      TemporalField field) {
    int length = zoned.length();
    int[] rows = java.util.stream.IntStream.range(0, length)
        .filter(i -> on(zoned.validArray(), i)).toArray();
    if (rows.length == 0) {
      zoned.get(field);
      return;
    }
    DateTimeException refused = null;
    try {
      expected.apply(rows[0]).get(field);
    } catch (DateTimeException e) {
      refused = e;
    }
    if (refused != null) {
      var thrown = assertThrows(refused.getClass(), () -> zoned.get(field), field.toString());
      assertEquals(refused.getClass(), thrown.getClass(), field.toString());
      assertTrue(thrown.getMessage().startsWith("row " + rows[0] + ", ")
          && thrown.getMessage().endsWith(refused.getMessage()), thrown.getMessage());
      return;
    }
    long[] into = new long[length];
    assertSame(into, zoned.get(field, into), field.toString());
    long[] made = zoned.get(field);
    for (int i : rows) {
      ZonedDateTime want = expected.apply(i);
      assertEquals(want.get(field), into[i], field + ", row " + i + ", " + want);
      assertEquals(into[i], made[i], field + ", row " + i + ", " + want);
    }
  }

  /** Any longs in the words of the rows that are not valid, which no call may look at. */
  private static void spoil(ZonedDateTimeVector zoned, SplittableRandom random) {
    for (int i = 0; i < zoned.length(); i++) {
      if (!on(zoned.validArray(), i)) {
        zoned.secondArray()[i] = random.nextLong();
        zoned.nanoArray()[i] = random.nextLong();
        zoned.offsetArray()[i] = random.nextLong();
      }
    }
  }

  @Test
  @DisplayName("each field is that of the local time, not of the seconds since the epoch")
  void theFieldsAreThoseOfTheLocalTime() {
    var in = InstantVector.wrap(new long[] {0, 86_399}, new long[2]);
    var zoned = in.atZone(ZoneOffset.ofHours(5));
    assertArrayEquals(new long[] {5, 4}, zoned.getHour());
    assertArrayEquals(new long[] {1, 2}, zoned.getDayOfMonth());
  }

  @Test
  @DisplayName("the getters and get match ZonedDateTime across zones, lengths and bitmaps")
  void everyFieldAcrossLengthsAndZones() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    for (String id : ZONES) {
      ZoneId zone = ZoneId.of(id);
      for (int length : LENGTHS) {
        for (long[] valid : bitmaps(random, length)) {
          long[] second = random.longs(length, -4_000_000_000L, 8_000_000_000L).toArray();
          long[] nano = random.longs(length, 0, 1_000_000_000).toArray();
          var zoned = InstantVector.wrap(second, nano, valid).atZone(zone);
          spoil(zoned, random);
          check(zoned, i -> Instant.ofEpochSecond(second[i], nano[i]).atZone(zone));
        }
      }
    }
  }

  @Test
  @DisplayName("the fields match ZonedDateTime on every side of the changes of a zone")
  void besideTheChanges() {
    for (String id : ZONES) {
      ZoneId zone = ZoneId.of(id);
      var seconds = new ArrayList<Long>();
      var change = zone.getRules().nextTransition(Instant.parse("2007-01-01T00:00:00Z"));
      for (int i = 0; i < 6 && change != null; i++) {
        for (long by : new long[] {-3601, -1, 0, 1, 3599, 3600, 86_400}) {
          seconds.add(change.toEpochSecond() + by);
        }
        change = zone.getRules().nextTransition(change.getInstant());
      }
      long[] second = seconds.stream().mapToLong(Long::longValue).toArray();
      var zoned = InstantVector.wrap(second, new long[second.length]).atZone(zone);
      check(zoned, i -> Instant.ofEpochSecond(second[i]).atZone(zone));
    }
  }

  @Test
  @DisplayName("rows of one overlap with offsets of their own give the fields of their offset")
  void offsetsOfTheirOwnInAnOverlap() {
    ZoneId zone = ZoneId.of("Australia/Lord_Howe");
    var change = zone.getRules().nextTransition(Instant.parse("2024-01-01T00:00:00Z"));
    assertTrue(change.isOverlap());
    long first = change.getDateTimeAfter().toEpochSecond(ZoneOffset.UTC);
    int length = 67;
    long[] second = new long[length];
    long[] preferred = new long[length];
    Arrays.setAll(second, i -> first + 20L * i);
    Arrays.setAll(preferred, i -> (i % 3 == 0 ? change.getOffsetAfter()
        : change.getOffsetBefore()).getTotalSeconds());
    var local = LocalDateTimeVector.wrap(second, new long[length]);
    IntFunction<ZonedDateTime> want = i -> ZonedDateTime.ofLocal(
        LocalDateTime.ofEpochSecond(second[i], 0, ZoneOffset.UTC), zone,
        ZoneOffset.ofTotalSeconds((int) preferred[i]));
    var zoned = ZonedDateTimeVector.ofLocal(local, zone, preferred);
    check(zoned, want);
    check(zoned.withLaterOffsetAtOverlap(), i -> want.apply(i).withLaterOffsetAtOverlap());
  }

  @Test
  @DisplayName("the fields match ZonedDateTime at both ends of the range of LocalDateTime")
  void theEndsOfTheRange() {
    long min = LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC);
    long max = LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC);
    long[] second = {min, min + 1, min + 86_400, 0, max - 86_400, max - 1, max, min, max};
    long[] nano = {0, 999_999_999, 1, 2, 3, 4, 999_999_999, 0, 0};
    for (String id : ZONES) {
      ZoneId zone = ZoneId.of(id);
      var zoned = LocalDateTimeVector.wrap(second, nano).atZone(zone);
      check(zoned, i -> LocalDateTime.ofEpochSecond(second[i], (int) nano[i], ZoneOffset.UTC)
          .atZone(zone));
    }
  }

  @Test
  @DisplayName("a result may be any array of the object, which it then overwrites")
  void resultsSharedWithTheInputs() {
    var random = new SplittableRandom(ZoneFixtures.SEED);
    ZoneId zone = ZoneId.of("America/New_York");
    int length = 67;
    long[] second = random.longs(length, 0, 2_000_000_000).toArray();
    long[] nano = random.longs(length, 0, 1_000_000_000).toArray();
    var in = InstantVector.wrap(second, nano);
    List<Function<ZonedDateTimeVector, long[]>> arrays = List.of(
        ZonedDateTimeVector::secondArray, ZonedDateTimeVector::nanoArray,
        ZonedDateTimeVector::offsetArray);
    for (Function<ZonedDateTimeVector, long[]> array : arrays) {
      for (Getter getter : GETTERS) {
        var zoned = in.atZone(zone);
        long[] want = getter.made().apply(zoned);
        long[] shared = array.apply(zoned);
        assertSame(shared, getter.into().apply(zoned, shared), getter.name());
        assertArrayEquals(want, shared, getter.name());
      }
      for (TemporalField field : fields()) {
        if (supported(Instant.ofEpochSecond(second[0], nano[0]).atZone(zone), field)) {
          var zoned = in.atZone(zone);
          long[] want = zoned.get(field);
          long[] shared = array.apply(zoned);
          assertArrayEquals(want, zoned.get(field, shared), field.toString());
        }
      }
    }
  }

  /** Whether {@code java.time} gives the field of this date-time, rather than refusing it. */
  private static boolean supported(ZonedDateTime one, TemporalField field) {
    try {
      one.get(field);
      return true;
    } catch (DateTimeException e) {
      return false;
    }
  }

  @Test
  @DisplayName("each field refuses a result of another length, and get refuses a null field")
  void refusals() {
    var two = InstantVector.wrap(new long[2], new long[2]).atZone(ZoneOffset.UTC);
    for (int length : new int[] {0, 1, 3}) {
      for (Getter getter : GETTERS) {
        var thrown = assertThrows(IllegalArgumentException.class,
            () -> getter.into().apply(two, new long[length]), getter.name());
        assertTrue(thrown.getMessage().startsWith("result has " + length), thrown.getMessage());
      }
      for (TemporalField field : fields()) {
        var thrown = assertThrows(IllegalArgumentException.class,
            () -> two.get(field, new long[length]), field.toString());
        assertTrue(thrown.getMessage().startsWith("result has " + length), thrown.getMessage());
      }
    }
    var empty = InstantVector.wrap(new long[0], new long[0]).atZone(ZoneOffset.UTC);
    assertThrows(NullPointerException.class, () -> empty.get(null));
  }

  @Test
  @DisplayName("get gives the offset of each row, and refuses INSTANT_SECONDS as java.time does")
  void offsetAndInstantSeconds() {
    ZoneId zone = ZoneId.of("America/New_York");
    long[] second = {Instant.parse("2025-01-01T00:00:00Z").getEpochSecond(),
        Instant.parse("2025-07-01T00:00:00Z").getEpochSecond()};
    var zoned = InstantVector.wrap(second, new long[2]).atZone(zone);
    assertArrayEquals(new long[] {-18_000, -14_400}, zoned.get(ChronoField.OFFSET_SECONDS));
    var one = Instant.ofEpochSecond(second[0]).atZone(zone);
    assertEquals(-18_000, one.get(ChronoField.OFFSET_SECONDS));
    assertThrows(UnsupportedTemporalTypeException.class,
        () -> one.get(ChronoField.INSTANT_SECONDS));
    var thrown = assertThrows(UnsupportedTemporalTypeException.class,
        () -> zoned.get(ChronoField.INSTANT_SECONDS));
    assertTrue(thrown.getMessage().startsWith("row 0, "), thrown.getMessage());
  }

  @Test
  @DisplayName("a field of the caller's own is asked of a ZonedDateTime with the row's offset")
  void aFieldOfTheCallersOwn() {
    ZoneId zone = ZoneId.of("Europe/Paris");
    long[] second = new SplittableRandom(ZoneFixtures.SEED).longs(19, 0, 2_000_000_000).toArray();
    var zoned = InstantVector.wrap(second, new long[19], new long[] {0b101_1101_1101_1101_1110})
        .atZone(zone);
    var field = new ZoneAndOffset(zone);
    checkField(zoned, i -> Instant.ofEpochSecond(second[i]).atZone(zone), field);
    assertEquals(zoned.getOffset()[1], zoned.get(field)[1]);
  }

  /** A field of a caller's: the offset in seconds of a date-time of a zone, else -1. */
  private record ZoneAndOffset(ZoneId zone) implements TemporalField {

    @Override
    public long getFrom(TemporalAccessor temporal) {
      return temporal instanceof ZonedDateTime zoned && zoned.getZone().equals(zone)
          ? zoned.getOffset().getTotalSeconds() : -1;
    }

    @Override
    public TemporalUnit getBaseUnit() {
      return ChronoUnit.SECONDS;
    }

    @Override
    public TemporalUnit getRangeUnit() {
      return ChronoUnit.FOREVER;
    }

    @Override
    public ValueRange range() {
      return ValueRange.of(Integer.MIN_VALUE, Integer.MAX_VALUE);
    }

    @Override
    public boolean isDateBased() {
      return false;
    }

    @Override
    public boolean isTimeBased() {
      return true;
    }

    @Override
    public boolean isSupportedBy(TemporalAccessor temporal) {
      return true;
    }

    @Override
    public ValueRange rangeRefinedBy(TemporalAccessor temporal) {
      return range();
    }

    @Override
    public <R extends Temporal> R adjustInto(R temporal, long value) {
      throw new UnsupportedTemporalTypeException("read only");
    }
  }
}

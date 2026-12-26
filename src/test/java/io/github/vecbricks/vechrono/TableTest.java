/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.opentest4j.AssertionFailedError;

/** {@link VChrono#toLocal(LongVector, ZoneTable, int[])}, in each unit, against java.time. */
@DisplayName("TableTest: toLocal by table")
class TableTest {

  private static final long YEAR_1900 = -2_208_988_800L;
  private static final long YEAR_2100 = 4_102_444_800L;
  private static final ZoneId LOS_ANGELES = ZoneId.of("America/Los_Angeles");
  private static final List<Shape> SHAPES = List.of(Shape.values());

  static Map<String, Executable> faultCatchers() {
    var species = LongVector.SPECIES_PREFERRED;
    var bodies = new LinkedHashMap<String, Executable>();
    bodies.put("table.halvesSwapped", () -> everyZoneBody(species));
    bodies.put("table.unclampedIndex", () -> lanesOutsideTheTableBody(species));
    var catchers = new LinkedHashMap<String, Executable>();
    bodies.forEach((name, body) ->
        catchers.put(name, () -> PlantedFaultTest.assertCaught(name, body)));
    return catchers;
  }

  private static ZoneTable table(ZoneId zone, Shape shape) {
    ZoneData data = Zones.of(zone.getRules());
    return table(data, shape);
  }

  private static ZoneTable table(ZoneData data, Shape shape) {
    return switch (shape) {
      case SECONDS -> ZoneTable.of(data);
      case MICROS -> ZoneTable.ofMicros(data);
      case NANOS -> ZoneTable.ofNanos(data);
    };
  }

  private static boolean has(ZoneData data, Shape shape) {
    return switch (shape) {
      case SECONDS -> ZoneTable.has(data);
      case MICROS -> ZoneTable.hasMicros(data);
      case NANOS -> ZoneTable.hasNanos(data);
    };
  }

  private static LongVector form(
      LongVector x, ZoneTable table, int[] scratch, VectorMask<Long> live) {
    return switch (table.unit()) {
      case SECONDS -> live == null ? VChrono.toLocal(x, table, scratch)
          : VChrono.toLocal(x, table, scratch, live);
      case MICROS -> live == null ? VChrono.toLocalMicros(x, table, scratch)
          : VChrono.toLocalMicros(x, table, scratch, live);
      case NANOS -> live == null ? VChrono.toLocalNanos(x, table, scratch)
          : VChrono.toLocalNanos(x, table, scratch, live);
    };
  }

  /** Both lookups, over the first and the last value of the shape in each second. */
  private static void check(
      VectorSpecies<Long> species, ZoneId zone, Shape shape, long[] seconds) {
    check(species, zone, shape, seconds, 0);
  }

  /** The same without the first {@code skip} values, which puts each in another lane. */
  private static void check(
      VectorSpecies<Long> species, ZoneId zone, Shape shape, long[] seconds, int skip) {
    ZoneTable table = table(zone, shape);
    long[] first = Arrays.stream(seconds).flatMap(s -> LongStream.of(
        s * shape.perSecond, s * shape.perSecond + shape.perSecond - 1)).skip(skip).toArray();
    Lanes in = new Lanes(shape, first, new long[first.length]).padTo(species.length());
    Lanes gathered = in.copy();
    Lanes loaded = in.copy();
    int[] ints = new int[2 * species.length()];
    long[] longs = new long[species.length()];
    for (int i = 0; i < in.length(); i += species.length()) {
      var x = LongVector.fromArray(species, in.first(), i);
      form(x, table, ints, null).intoArray(gathered.first(), i);
      x.add(TableLookup.scalarLoads(x, table, longs)).intoArray(loaded.first(), i);
    }
    var call = new Oracle.Call("toLocal by table", zone, in);
    call.check(gathered, lane -> Oracle.toLocal(zone, lane.value()));
    call.check(loaded, lane -> Oracle.toLocal(zone, lane.value()));
    if (species.length() == 2) { // where the public form takes no gather
      for (int i = 0; i < in.length(); i += 2) {
        var x = LongVector.fromArray(species, in.first(), i);
        x.add(TableLookup.gather(x, table, ints)).intoArray(gathered.first(), i);
      }
      call.check(gathered, lane -> Oracle.toLocal(zone, lane.value()));
    }
  }

  private static boolean oneChangeABucket(ZoneData data, Shape shape) {
    long[] changes = data.changesAt(YEAR_1900, YEAR_2100);
    long bucket = switch (shape) {
      case SECONDS -> 1L << 19;
      case MICROS -> 1L << 39;
      case NANOS -> 1L << 49;
    };
    return Arrays.stream(changes).map(at -> (at - YEAR_1900) * shape.perSecond / bucket)
        .distinct().count() == changes.length;
  }

  /** Around each change of each zone, at both ends of the range and at random instants. */
  private static void everyZoneBody(VectorSpecies<Long> species) {
    ZoneFixtures.eachSet(Inputs.sets(), (set, wrong) -> {
      ZoneData data = Zones.of(set.rules());
      var random = new SplittableRandom(ZoneFixtures.SEED + set.id().hashCode());
      long[] seconds = LongStream.concat(
          LongStream.concat(LongStream.of(YEAR_1900, YEAR_2100 - 1),
              Arrays.stream(data.changesAt(YEAR_1900, YEAR_2100))
                  .flatMap(at -> LongStream.of(at - 1, at)).filter(at -> at >= YEAR_1900)),
          Arrays.stream(Inputs.random(random, YEAR_1900, YEAR_2100, 500))).toArray();
      for (Shape shape : SHAPES) {
        boolean has = has(data, shape);
        if (has != oneChangeABucket(data, shape)) {
          wrong.add(set.id() + " " + shape + ": has a table is " + has);
        }
        if (!has) {
          continue;
        }
        try {
          check(species, ZoneId.of(set.id()), shape, seconds);
          // Every lane beside another second too: the instants of one second fill two lanes.
          check(species, ZoneId.of(set.id()), shape, seconds, 1);
        } catch (AssertionFailedError e) {
          wrong.add(e.getMessage());
        }
      }
    });
  }

  @ParameterizedTest
  @DisplayName("the table matches java.time around every change, and a zone has one where it can")
  @EnumSource(VectorWidth.class)
  void everyZone(VectorWidth width) {
    everyZoneBody(width.species());
  }

  /** The host's widest species is not equal to the one of its width by name. */
  @Test
  @DisplayName("the table matches java.time for every zone at the host's widest species")
  void everyZoneAtTheMaxSpecies() {
    everyZoneBody(LongVector.SPECIES_MAX);
  }

  /** The ends of the buckets, which are not the ends of anything in the zone. */
  @ParameterizedTest
  @DisplayName("the table matches java.time on both sides of the start of each bucket")
  @EnumSource(VectorWidth.class)
  void edgesOfBuckets(VectorWidth width) {
    for (ZoneId zone : Inputs.hardZones()) {
      check(width.species(), zone, Shape.SECONDS, LongStream.iterate(
          YEAR_1900 + (1 << 19), at -> at < YEAR_2100, at -> at + (1 << 19))
          .flatMap(at -> LongStream.of(at - 1, at)).toArray());
    }
  }

  /** No zone changes at the first instant of a bucket; these rules do, and at the range's start. */
  @ParameterizedTest
  @DisplayName("a change at the first instant of a bucket counts from that instant on")
  @EnumSource(VectorWidth.class)
  void aChangeAtTheFirstInstantOfABucket(VectorWidth width) {
    long second = YEAR_1900 + 1000L * (1 << 19);
    ZoneRules rules = rules(YEAR_1900, second);
    ZoneData data = ZoneData.build(rules);
    int n = width.species().length();
    for (Shape shape : SHAPES) {
      ZoneTable table = table(data, shape);
      long unit = shape.perSecond;
      for (long at : new long[] {YEAR_1900, YEAR_1900 + 1, second - 1, second, second + 1}) {
        var x = LongVector.broadcast(width.species(), at * unit);
        long expected =
            (at + rules.getOffset(Instant.ofEpochSecond(at)).getTotalSeconds()) * unit;
        assertEquals(expected, form(x, table, new int[2 * n], null).lane(0));
        assertEquals(expected,
            x.add(TableLookup.scalarLoads(x, table, new long[n])).lane(0));
      }
    }
  }

  /** The words that Varka's kernels read: the change, and the offsets before and after it. */
  @Test
  @DisplayName("a bucket holds its change and the offsets before and after it")
  void layout() {
    long change = 1_741_514_400L; // 2025-03-09T10:00Z, from -08:00 to -07:00
    long[] seconds = table(LOS_ANGELES, Shape.SECONDS).words;
    int i = 2 * (int) ((change - YEAR_1900) >> 19);
    assertEquals(change, seconds[i]);
    assertEquals(-28_800L << 32 | 0xFFFF_FFFFL & -25_200, seconds[i + 1]);
    long[] micros = table(LOS_ANGELES, Shape.MICROS).words;
    i = 2 * (int) ((change - YEAR_1900) * 1_000_000 >> 39);
    assertEquals(change * 1_000_000, micros[i]);
    assertEquals(-28_800L * 15_625 << 32 | 0xFFFF_FFFFL & -25_200 * 15_625, micros[i + 1]);
    assertEquals(Long.MAX_VALUE, micros[i + 2]);
    long[] nanos = table(LOS_ANGELES, Shape.NANOS).words;
    i = 2 * (int) ((change - YEAR_1900) * 1_000_000_000 >>> 49);
    assertEquals(change * 1_000_000_000, nanos[i]);
    assertEquals(-28_800L << 32 | 0xFFFF_FFFFL & -25_200, nanos[i + 1]);
  }

  /** A lane that is not live may hold any long: it reads nothing past the table and stays. */
  private static void lanesOutsideTheTableBody(VectorSpecies<Long> species) {
    long[] far = {Long.MIN_VALUE, Long.MAX_VALUE, -1, 0, Long.MAX_VALUE / 2};
    for (Shape shape : SHAPES) {
      ZoneTable table = table(LOS_ANGELES, shape);
      for (VectorMask<Long> live : Inputs.masks(species, ZoneFixtures.SEED)) {
        for (int shift = 0; shift < far.length + 2; shift++) {
          long[] first = new long[species.length()];
          for (int i = 0; i < first.length; i++) {
            int k = (i + shift) % (far.length + 2);
            first[i] = live.laneIsSet(i) ? 1_751_328_000L * shape.perSecond
                : k < far.length ? far[k]
                : (k == far.length ? YEAR_1900 * shape.perSecond - 1
                    : YEAR_2100 * shape.perSecond);
          }
          var in = new Lanes(shape, first, new long[first.length]);
          Lanes got = in.copy();
          LongVector x = LongVector.fromArray(species, first, 0);
          try {
            form(x, table, new int[2 * species.length()], live).intoArray(got.first(), 0);
            // Two lanes take no gather in the public form.
            TableLookup.gather(x, table, new int[2 * species.length()]);
            TableLookup.scalarLoads(x, table, new long[species.length()]);
          } catch (IndexOutOfBoundsException e) {
            throw new AssertionFailedError("a lane that is not live read past the table", e);
          }
          new Oracle.Call("toLocal by table", LOS_ANGELES, in).withLive(live.toArray())
              .check(got, lane -> Oracle.toLocal(LOS_ANGELES, lane.value()));
        }
      }
    }
  }

  @ParameterizedTest
  @DisplayName(
      "a lane that is not live may hold any long: it reads nothing past the table and stays")
  @EnumSource(VectorWidth.class)
  void lanesOutsideTheTable(VectorWidth width) {
    lanesOutsideTheTableBody(width.species());
  }

  @Test
  @DisplayName("a table covers 1900 to 2099, and nothing before or after")
  void covers() {
    for (Shape shape : SHAPES) {
      ZoneTable table = table(LOS_ANGELES, shape);
      long least = YEAR_1900 * shape.perSecond;
      long limit = YEAR_2100 * shape.perSecond;
      assertTrue(table.covers(least, limit - 1));
      assertFalse(table.covers(least - 1, 0));
      assertFalse(table.covers(0, limit));
    }
  }

  @Test
  @DisplayName("the entry of a zone keeps its tables, one a unit, of the expected lengths")
  void anEntryKeepsItsTables() {
    ZoneData data = Zones.of(LOS_ANGELES.getRules());
    assertSame(ZoneTable.of(data), ZoneTable.of(data));
    assertSame(ZoneTable.ofMicros(data), ZoneTable.ofMicros(data));
    assertEquals(2 * 12_040, ZoneTable.of(data).words.length);
    assertEquals(2 * 11_482, ZoneTable.ofMicros(data).words.length);
    assertSame(ZoneTable.ofNanos(data), ZoneTable.ofNanos(data));
    assertEquals(2 * 11_213, ZoneTable.ofNanos(data).words.length);
  }

  @Test
  @DisplayName(
      "the table refuses zones it cannot hold, wrong units, short scratch arrays and nulls")
  void refusals() {
    LongVector x = LongVector.zero(LongVector.SPECIES_PREFERRED);
    int needs = 2 * x.length();
    ZoneTable seconds = table(LOS_ANGELES, Shape.SECONDS);
    ZoneTable micros = table(LOS_ANGELES, Shape.MICROS);
    ZoneData twice = ZoneData.build(rules(946_684_800L, 946_688_400L));
    assertTrue(twice.served(), twice.check().failure());
    assertFalse(ZoneTable.has(twice));
    assertFalse(ZoneTable.hasMicros(twice));
    assertFalse(ZoneTable.hasNanos(twice));
    refused("the zone has no table: two changes in one bucket at 2000-01-01T01:00:00Z",
        () -> ZoneTable.of(twice));
    // The buckets of the three units do not end together.
    ZoneData onlySeconds = ZoneData.build(rules(-2_208_988_700L, -2_208_458_700L));
    assertTrue(ZoneTable.has(onlySeconds));
    assertFalse(ZoneTable.hasMicros(onlySeconds));
    ZoneData noNanos = ZoneData.build(rules(-2_208_988_700L, -2_208_433_800L));
    assertTrue(ZoneTable.has(noNanos));
    assertTrue(ZoneTable.hasMicros(noNanos));
    assertFalse(ZoneTable.hasNanos(noNanos));
    assertThrows(IllegalArgumentException.class, () -> ZoneTable.ofNanos(noNanos));
    ZoneData broken = ZoneData.build(ZoneFixtures.outOfYear());
    refused("the zone is not served: " + broken.check().failure(), () -> ZoneTable.has(broken));
    refused("the zone is not served: " + broken.check().failure(),
        () -> ZoneTable.hasMicros(broken));
    refused("the table is in MICROS, not SECONDS",
        () -> VChrono.toLocal(x, micros, new int[needs]));
    refused("the table is in SECONDS, not MICROS",
        () -> VChrono.toLocalMicros(x, seconds, new int[needs]));
    refused("scratch holds " + (needs - 1) + " ints, the species needs " + needs,
        () -> VChrono.toLocal(x, seconds, new int[needs - 1]));
    refused("scratch holds 1 longs, the species needs " + x.length(),
        () -> TableLookup.scalarLoads(x, seconds, new long[1]));
    isNull("zone", () -> ZoneTable.of(null));
    isNull("epochSecond", () -> VChrono.toLocal(null, seconds, new int[needs]));
    refused("the zone is not served: " + broken.check().failure(),
        () -> ZoneTable.hasNanos(broken));
    refused("the table is in MICROS, not NANOS",
        () -> VChrono.toLocalNanos(x, micros, new int[needs]));
    isNull("epochNano", () -> VChrono.toLocalNanos(null, micros, new int[needs]));
    isNull("epochMicro", () -> VChrono.toLocalMicros(null, micros, new int[needs]));
    isNull("table", () -> VChrono.toLocal(x, null, new int[needs]));
    isNull("scratch", () -> VChrono.toLocal(x, seconds, null));
    isNull("live", () -> VChrono.toLocal(x, seconds, new int[needs], null));
  }

  /** From UTC to one hour ahead of it at {@code first}, and to two at {@code second}. */
  private static ZoneRules rules(long first, long second) {
    ZoneOffset one = ZoneOffset.ofHours(1);
    ZoneOffset two = ZoneOffset.ofHours(2);
    return ZoneRules.of(ZoneOffset.UTC, ZoneOffset.UTC, List.of(), List.of(
        ZoneOffsetTransition.of(
            LocalDateTime.ofEpochSecond(first, 0, ZoneOffset.UTC), ZoneOffset.UTC, one),
        ZoneOffsetTransition.of(LocalDateTime.ofEpochSecond(second, 0, one), one, two)),
        List.of());
  }

  private static void refused(String message, Executable call) {
    assertEquals(message, assertThrows(IllegalArgumentException.class, call).getMessage());
  }

  private static void isNull(String name, Executable call) {
    assertEquals(name, assertThrows(NullPointerException.class, call).getMessage());
  }
}

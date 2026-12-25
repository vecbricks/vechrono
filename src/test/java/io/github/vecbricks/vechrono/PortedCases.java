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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.LongUnaryOperator;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;
import org.opentest4j.AssertionFailedError;

/**
 * Runs a ported test's cases, whose expected values come from its source, in one zone.
 *
 * <p>Each value is held to {@code java.time} as it is added, so a wrong port and a rule that has
 * changed since fail alike. {@link #check} then gives every case to the steps, table and scalar
 * forms of its method, in every shape, with each case in each lane, live and not live.
 */
final class PortedCases {

  private static final long DAY = 86_400L;

  /** The years 1717 to 2223, which a long holds in every shape with a year to spare. */
  private static final long WIDEST = 8_000_000_000L;

  private static final long YEAR_1900 = -2_208_988_800L;
  private static final long YEAR_2100 = 4_102_444_800L;

  /** One case; {@code kept} counts under {@link Resolve#KEPT} alone, null for no preference. */
  private record Case(Pair in, ZoneOffset kept, Pair expected, boolean insideGap) {}

  private final VectorSpecies<Long> species;
  private final ZoneId zone;
  private final ZoneData data;
  private final List<Case> toLocal = new ArrayList<>();
  private final Map<Resolve, List<Case>> toInstant = new EnumMap<>(Resolve.class);

  PortedCases(VectorWidth width, ZoneId zone) {
    this.species = width.species();
    this.zone = zone;
    this.data = Zones.of(zone.getRules());
  }

  /** The offset of an instant, as {@code ZoneRules.getOffset(Instant)} is tested. */
  void offsetAt(Instant instant, ZoneOffset expected) {
    assertEquals(expected, zone.getRules().getOffset(instant), "java.time at " + instant + where());
    toLocal.add(new Case(Pair.of(instant), null,
        Pair.of(LocalDateTime.ofEpochSecond(
            instant.getEpochSecond(), instant.getNano(), expected)), false));
  }

  /** The local time of an instant, as {@code ofInstant} is tested. */
  void localAt(Instant instant, LocalDateTime expected) {
    LocalDateTime java = LocalDateTime.ofInstant(instant, zone);
    if (!expected.equals(java)) {
      throw new AssertionFailedError("java.time at " + instant + where(), expected, java);
    }
    toLocal.add(new Case(Pair.of(instant), null, Pair.of(expected), false));
  }

  /** The instant of a local time, as {@code atZone} is tested. */
  void instantOf(LocalDateTime local, Instant expected) {
    resolve(Resolve.EARLIER, local, null, expected, false);
  }

  /** The instant of a local time that an offset is kept for. */
  void keptAt(LocalDateTime local, ZoneOffset kept, Instant expected) {
    resolve(Resolve.KEPT, local, kept, expected, false);
  }

  /** A local time with one offset, which every rule takes, whatever offset is kept. */
  void oneOffset(LocalDateTime local, ZoneOffset expected) {
    assertEquals(List.of(expected), zone.getRules().getValidOffsets(local),
        "java.time at " + local + where());
    Instant instant = local.toInstant(expected);
    resolve(Resolve.EARLIER, local, null, instant, false);
    resolve(Resolve.LATER, local, null, instant, false);
    resolve(Resolve.GAP_END, local, null, instant, false);
    for (ZoneOffset kept : new ZoneOffset[] {
        null, expected, ZoneOffset.UTC,
        ZoneOffset.ofTotalSeconds(expected.getTotalSeconds() / 2 + 1800)}) {
      resolve(Resolve.KEPT, local, kept, instant, false);
    }
  }

  /** A local time in the gap at {@code change}, for which no offset is valid. */
  void gap(LocalDateTime local, ZoneOffset before, ZoneOffset after, Instant change,
      ZoneOffset... notValid) {
    assertEquals(List.of(), zone.getRules().getValidOffsets(local), "java.time at " + local
        + where());
    assertEquals(ZoneOffsetTransition.of(LocalDateTime.ofInstant(change, before), before, after),
        zone.getRules().getTransition(local), "java.time at " + local + where());
    Instant earlier = local.toInstant(before);
    resolve(Resolve.EARLIER, local, null, earlier, true);
    resolve(Resolve.LATER, local, null, earlier, true);
    resolve(Resolve.GAP_END, local, null, change, true);
    for (ZoneOffset kept : notValid) {
      resolve(Resolve.KEPT, local, kept, earlier, true);
    }
  }

  /** A local time with two offsets, for which those in {@code notValid} are not kept. */
  void overlap(
      LocalDateTime local, ZoneOffset before, ZoneOffset after, ZoneOffset... notValid) {
    assertEquals(List.of(before, after), zone.getRules().getValidOffsets(local),
        "java.time at " + local + where());
    Instant earlier = local.toInstant(before);
    resolve(Resolve.EARLIER, local, null, earlier, false);
    resolve(Resolve.LATER, local, null, local.toInstant(after), false);
    resolve(Resolve.GAP_END, local, null, earlier, false);
    resolve(Resolve.KEPT, local, before, earlier, false);
    resolve(Resolve.KEPT, local, after, local.toInstant(after), false);
    for (ZoneOffset kept : notValid) {
      resolve(Resolve.KEPT, local, kept, earlier, false);
    }
  }

  private void resolve(
      Resolve rule, LocalDateTime local, ZoneOffset kept, Instant expected, boolean insideGap) {
    Pair in = Pair.of(local);
    Pair java = rule == Resolve.KEPT ? Oracle.toInstantKept(zone, in, kept)
        : Oracle.toInstant(zone, in, rule);
    if (!Pair.of(expected).equals(java)) {
      throw new AssertionFailedError(
          "java.time at " + local + " " + rule + where(), Pair.of(expected), java);
    }
    toInstant.computeIfAbsent(rule, r -> new ArrayList<>())
        .add(new Case(in, kept, Pair.of(expected), insideGap));
  }

  private String where() {
    return " in " + zone + ", tzdb " + Inputs.tzdb();
  }

  // ---------------------------------------------------------------------------------------------

  /** Checks cases of {@link #keptAt} alone. */
  void checkKept(int cases) {
    assertTrue(cases > 0 && toLocal.isEmpty(), "cases of another method are never run");
    assertEquals(Set.of(Resolve.KEPT), toInstant.keySet());
    assertEquals(cases, toInstant.get(Resolve.KEPT).size(), "cases of toInstantKept");
    for (Shape shape : Shape.values()) {
      checkToInstant(shape, Resolve.KEPT, toInstant.get(Resolve.KEPT));
    }
  }

  /** Checks the cases, which the caller counts so that none is lost on the way. */
  void check(int toLocalCases, int toInstantCases) {
    assertTrue(toLocalCases + toInstantCases > 0);
    assertEquals(toLocalCases, toLocal.size(), "cases of toLocal");
    assertEquals(toInstantCases,
        toInstant.getOrDefault(Resolve.EARLIER, List.of()).size(), "cases of toInstant");
    assertTrue(!toInstant.containsKey(Resolve.KEPT) || toInstant.containsKey(Resolve.GAP_END),
        "cases of keptAt are not counted here");
    for (Shape shape : Shape.values()) {
      if (!toLocal.isEmpty()) {
        checkToLocal(shape, toLocal);
      }
      toInstant.forEach((rule, cases) -> checkToInstant(shape, rule, cases));
    }
  }

  /** Checks cases of {@code toLocal} that a long does not hold in every shape: so many in each. */
  void checkToLocal(int seconds, int micros, int nanos) {
    assertTrue(toInstant.isEmpty(), "cases of another method are never run");
    assertEquals(toLocal.size(), seconds, "every case fits the shape of the contract");
    var counts = new ArrayList<Integer>();
    for (Shape shape : Shape.values()) {
      // Steps need 36 hours of room at the ends of a long.
      long most = Long.MAX_VALUE / shape.perSecond - 2 * DAY;
      List<Case> held = toLocal.stream()
          .filter(c -> c.in().seconds() >= -most && c.in().seconds() <= most).toList();
      counts.add(held.size());
      if (!held.isEmpty()) {
        checkToLocal(shape, held);
      }
    }
    assertEquals(List.of(seconds, micros, nanos), counts, "cases in each shape");
  }

  /**
   * The ranges to make steps of: that of the cases, and one a year wider on each side, since one
   * case alone has no change in its range and so no step to test.
   */
  private static List<long[]> ranges(Shape shape, long[] in) {
    long least = LongStream.of(in).min().getAsLong();
    long greatest = LongStream.of(in).max().getAsLong();
    var ranges = new ArrayList<long[]>();
    ranges.add(new long[] {least, greatest});
    long year = 365 * DAY * shape.perSecond;
    if (least > -WIDEST * shape.perSecond && greatest < WIDEST * shape.perSecond) {
      ranges.add(new long[] {least - year, greatest + year});
    }
    return ranges;
  }

  private void checkToLocal(Shape shape, List<Case> cases) {
    long[] in = words(shape, cases, Case::in);
    long[] expected = words(shape, cases, Case::expected);
    for (long[] range : ranges(shape, in)) {
      ZoneSteps steps = switch (shape) {
        case SECONDS -> ZoneSteps.of(data, range[0], range[1]);
        case MICROS -> ZoneSteps.ofMicros(data, range[0], range[1]);
        case NANOS -> ZoneSteps.ofNanos(data, range[0], range[1]);
      };
      lanes("toLocal by steps, " + shape, in, null, expected, (x, kept, live) -> switch (shape) {
        case SECONDS -> live == null ? VChrono.toLocal(x, steps) : VChrono.toLocal(x, steps, live);
        case MICROS -> live == null
            ? VChrono.toLocalMicros(x, steps) : VChrono.toLocalMicros(x, steps, live);
        case NANOS -> live == null
            ? VChrono.toLocalNanos(x, steps) : VChrono.toLocalNanos(x, steps, live);
      });
    }
    scalar("toLocal, " + shape, in, expected, x -> switch (shape) {
      case SECONDS -> VChrono.toLocal(x, data);
      case MICROS -> VChrono.toLocalMicros(x, data);
      case NANOS -> VChrono.toLocalNanos(x, data);
    });
    if (shape != Shape.NANOS) {
      boolean seconds = shape == Shape.SECONDS;
      ZoneTable table = seconds ? ZoneTable.of(data) : ZoneTable.ofMicros(data);
      // The table holds the years 1900 to 2099, and no form of its own takes the others.
      int[] held = IntStream.range(0, in.length)
          .filter(i -> table.covers(in[i], in[i])).toArray();
      assertEquals(cases.stream().mapToLong(c -> c.in().seconds())
          .filter(s -> s >= YEAR_1900 && s < YEAR_2100).count(), held.length, "cases of the table");
      if (held.length == 0) {
        return;
      }
      int[] scratch = new int[2 * species.length()];
      lanes("toLocal by table, " + shape, IntStream.of(held).mapToLong(i -> in[i]).toArray(), null,
          IntStream.of(held).mapToLong(i -> expected[i]).toArray(), (x, kept, live) ->
          seconds ? live == null ? VChrono.toLocal(x, table, scratch)
                  : VChrono.toLocal(x, table, scratch, live)
              : live == null ? VChrono.toLocalMicros(x, table, scratch)
                  : VChrono.toLocalMicros(x, table, scratch, live));
    }
  }

  private void checkToInstant(Shape shape, Resolve rule, List<Case> cases) {
    long[] in = words(shape, cases, Case::in);
    long[] expected = words(shape, cases, Case::expected);
    // A kept offset of no preference is a value that is no offset.
    long[] kept = cases.stream().mapToLong(c -> c.kept() == null ? Long.MIN_VALUE
        : c.kept().getTotalSeconds() * shape.perSecond).toArray();
    for (long[] range : ranges(shape, in)) {
      LocalSteps steps = switch (shape) {
        case SECONDS -> LocalSteps.of(data, rule, range[0], range[1]);
        case MICROS -> LocalSteps.ofMicros(data, rule, range[0], range[1]);
        case NANOS -> LocalSteps.ofNanos(data, rule, range[0], range[1]);
      };
      if (rule == Resolve.KEPT) {
        checkKeptSteps(shape, steps, in, kept, expected);
      } else {
        checkSteps(shape, steps, in, expected);
      }
      if (rule == Resolve.GAP_END) {
        long[] gap = cases.stream().mapToLong(c -> c.insideGap() ? -1 : 0).toArray();
        lanes("insideGap, " + shape, in, null, gap, (x, k, live) -> {
          LongVector inside = (LongVector) VChrono.insideGap(x, steps).toVector();
          return live == null ? inside : x.blend(inside, live);
        });
      }
    }
    String form = "toInstant " + rule + ", " + shape;
    if (rule != Resolve.KEPT) {
      scalar(form, in, expected, x -> switch (shape) {
        case SECONDS -> VChrono.toInstant(x, data, rule);
        case MICROS -> VChrono.toInstantMicros(x, data, rule);
        case NANOS -> VChrono.toInstantNanos(x, data, rule);
      });
      return;
    }
    for (int i = 0; i < in.length; i++) {
      assertEquals(expected[i], switch (shape) {
        case SECONDS -> VChrono.toInstantKept(in[i], kept[i], data);
        case MICROS -> VChrono.toInstantKeptMicros(in[i], kept[i], data);
        case NANOS -> VChrono.toInstantKeptNanos(in[i], kept[i], data);
      }, form + " scalar, case " + i + where());
    }
  }

  private void checkKeptSteps(
      Shape shape, LocalSteps steps, long[] in, long[] kept, long[] expected) {
    lanes("toInstantKept, " + shape, in, kept, expected, (x, k, live) -> switch (shape) {
      case SECONDS -> live == null ? VChrono.toInstantKept(x, k, steps)
          : VChrono.toInstantKept(x, k, steps, live);
      case MICROS -> live == null ? VChrono.toInstantKeptMicros(x, k, steps)
          : VChrono.toInstantKeptMicros(x, k, steps, live);
      case NANOS -> live == null ? VChrono.toInstantKeptNanos(x, k, steps)
          : VChrono.toInstantKeptNanos(x, k, steps, live);
    });
  }

  private void checkSteps(Shape shape, LocalSteps steps, long[] in, long[] expected) {
    lanes("toInstant " + steps.rule() + ", " + shape, in, null, expected,
        (x, k, live) -> switch (shape) {
          case SECONDS -> live == null
              ? VChrono.toInstant(x, steps) : VChrono.toInstant(x, steps, live);
          case MICROS -> live == null
              ? VChrono.toInstantMicros(x, steps) : VChrono.toInstantMicros(x, steps, live);
          case NANOS -> live == null
              ? VChrono.toInstantNanos(x, steps) : VChrono.toInstantNanos(x, steps, live);
        });
  }

  private static long[] words(
      Shape shape, List<Case> cases, Function<Case, Pair> pair) {
    for (Case c : cases) {
      assertEquals(c.in().nanos(), c.expected().nanos(), "the nanosecond must not change");
    }
    return cases.stream().map(pair).mapToLong(shape::first).toArray();
  }

  private interface Form {
    LongVector apply(LongVector x, LongVector kept, VectorMask<Long> live);
  }

  /** Each case in each lane: with every lane live, and with every other one live. */
  private void lanes(String form, long[] in, long[] kept, long[] expected, Form call) {
    int width = species.length();
    for (int shift = 0; shift < width; shift++) {
      int from = shift;
      int[] cases = IntStream.range(0, Math.ceilDiv(in.length + shift, width) * width)
          .map(i -> Math.floorMod(i - from, in.length)).toArray();
      long[] x = IntStream.of(cases).mapToLong(c -> in[c]).toArray();
      long[] k = IntStream.of(cases).mapToLong(c -> kept == null ? 0 : kept[c]).toArray();
      for (int i = 0; i < x.length; i += width) {
        var first = LongVector.fromArray(species, x, i);
        var second = LongVector.fromArray(species, k, i);
        for (VectorMask<Long> live : new VectorMask[] {null,
            VectorMask.fromLong(species, 0x5555), VectorMask.fromLong(species, 0xAAAA)}) {
          long[] got = call.apply(first, second, live).toArray();
          for (int lane = 0; lane < width; lane++) {
            boolean isLive = live == null || live.laneIsSet(lane);
            long want = isLive ? expected[cases[i + lane]] : x[i + lane];
            if (got[lane] != want) {
              throw new AssertionFailedError(form + (isLive ? "" : ", not live") + ", lane " + lane
                  + " of " + width + ", input " + x[i + lane] + where(), want, got[lane]);
            }
          }
        }
      }
    }
  }

  private void scalar(String form, long[] in, long[] expected, LongUnaryOperator call) {
    for (int i = 0; i < in.length; i++) {
      long got = call.applyAsLong(in[i]);
      if (got != expected[i]) {
        throw new AssertionFailedError(
            form + " scalar, input " + in[i] + where(), expected[i], got);
      }
    }
  }
}

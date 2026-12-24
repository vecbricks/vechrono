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
import static org.junit.jupiter.api.Assertions.assertThrows;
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
import java.util.function.Function;
import java.util.function.LongUnaryOperator;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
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
    assertEquals(cases, toInstant.get(Resolve.KEPT).size(), "cases of toInstantKept");
    for (Shape shape : Shape.values()) {
      checkToInstant(shape, Resolve.KEPT, toInstant.get(Resolve.KEPT));
    }
  }

  /** Checks the cases, which the caller counts so that none is lost on the way. */
  void check(int toLocalCases, int toInstantCases) {
    check(toLocalCases, toInstantCases, Shape.NANOS);
  }

  /** As {@link #check(int, int)}, where a long holds no shape finer than {@code finest}. */
  void check(int toLocalCases, int toInstantCases, Shape finest) {
    assertEquals(toLocalCases, toLocal.size(), "cases of toLocal");
    assertEquals(toInstantCases,
        toInstant.getOrDefault(Resolve.EARLIER, List.of()).size(), "cases of toInstant");
    assertTrue(toLocalCases + toInstantCases > 0);
    for (Shape shape : Shape.values()) {
      if (shape.compareTo(finest) > 0) {
        List<Case> all = Stream.concat(
            toLocal.stream(), toInstant.values().stream().flatMap(List::stream)).toList();
        assertThrows(ArithmeticException.class, () -> words(shape, all, Case::in));
        continue;
      }
      if (!toLocal.isEmpty()) {
        checkToLocal(shape);
      }
      toInstant.forEach((rule, cases) -> checkToInstant(shape, rule, cases));
    }
  }

  private void checkToLocal(Shape shape) {
    long[] in = words(shape, toLocal, Case::in);
    long[] expected = words(shape, toLocal, Case::expected);
    long least = LongStream.of(in).min().getAsLong();
    long greatest = LongStream.of(in).max().getAsLong();
    ZoneSteps steps = switch (shape) {
      case SECONDS -> ZoneSteps.of(data, least, greatest);
      case MICROS -> ZoneSteps.ofMicros(data, least, greatest);
      case NANOS -> ZoneSteps.ofNanos(data, least, greatest);
    };
    lanes("toLocal by steps, " + shape, in, null, expected, (x, kept, live) -> switch (shape) {
      case SECONDS -> live == null ? VChrono.toLocal(x, steps) : VChrono.toLocal(x, steps, live);
      case MICROS -> live == null
          ? VChrono.toLocalMicros(x, steps) : VChrono.toLocalMicros(x, steps, live);
      case NANOS -> live == null
          ? VChrono.toLocalNanos(x, steps) : VChrono.toLocalNanos(x, steps, live);
    });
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
      assertEquals(toLocal.stream().mapToLong(c -> c.in().seconds())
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
    long least = LongStream.of(in).min().getAsLong();
    long greatest = LongStream.of(in).max().getAsLong();
    LocalSteps steps = switch (shape) {
      case SECONDS -> LocalSteps.of(data, rule, least, greatest);
      case MICROS -> LocalSteps.ofMicros(data, rule, least, greatest);
      case NANOS -> LocalSteps.ofNanos(data, rule, least, greatest);
    };
    String form = "toInstant " + rule + ", " + shape;
    if (rule == Resolve.KEPT) {
      lanes(form, in, kept, expected, (x, k, live) -> switch (shape) {
        case SECONDS -> live == null ? VChrono.toInstantKept(x, k, steps)
            : VChrono.toInstantKept(x, k, steps, live);
        case MICROS -> live == null ? VChrono.toInstantKeptMicros(x, k, steps)
            : VChrono.toInstantKeptMicros(x, k, steps, live);
        case NANOS -> live == null ? VChrono.toInstantKeptNanos(x, k, steps)
            : VChrono.toInstantKeptNanos(x, k, steps, live);
      });
      for (int i = 0; i < in.length; i++) {
        assertEquals(expected[i], switch (shape) {
          case SECONDS -> VChrono.toInstantKept(in[i], kept[i], data);
          case MICROS -> VChrono.toInstantKeptMicros(in[i], kept[i], data);
          case NANOS -> VChrono.toInstantKeptNanos(in[i], kept[i], data);
        }, form + " scalar, case " + i + where());
      }
      return;
    }
    lanes(form, in, null, expected, (x, k, live) -> switch (shape) {
      case SECONDS -> live == null
          ? VChrono.toInstant(x, steps) : VChrono.toInstant(x, steps, live);
      case MICROS -> live == null
          ? VChrono.toInstantMicros(x, steps) : VChrono.toInstantMicros(x, steps, live);
      case NANOS -> live == null
          ? VChrono.toInstantNanos(x, steps) : VChrono.toInstantNanos(x, steps, live);
    });
    scalar(form, in, expected, x -> switch (shape) {
      case SECONDS -> VChrono.toInstant(x, data, rule);
      case MICROS -> VChrono.toInstantMicros(x, data, rule);
      case NANOS -> VChrono.toInstantNanos(x, data, rule);
    });
    if (rule == Resolve.GAP_END) {
      long[] gap = cases.stream().mapToLong(c -> c.insideGap() ? -1 : 0).toArray();
      lanes("insideGap, " + shape, in, null, gap, (x, k, live) -> {
        LongVector inside = (LongVector) VChrono.insideGap(x, steps).toVector();
        return live == null ? inside : x.blend(inside, live);
      });
    }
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

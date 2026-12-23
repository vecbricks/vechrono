/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorShape;
import jdk.incubator.vector.VectorSpecies;

/**
 * Compares one form with {@code java.time} on every second around every change of every distinct
 * set of rules in the JDK, in each shape that holds the change. Each arm of the form runs, and the
 * form for the lanes set in a mask. The nightly workflow runs it; by hand:
 *
 * <pre>
 *   mvn -q test-compile
 *   java --add-modules jdk.incubator.vector -cp target/classes:target/test-classes \
 *       io.github.vecbricks.vechrono.Sweep --form toLocal --species max
 * </pre>
 *
 * <p>The options are {@code --form} (toLocal, table, earlier, gapEnd or kept), {@code --species}
 * (128, 256, 512 or max), {@code --shard i/n} (the sets whose index is i modulo n), {@code --step}
 * (seconds between two points, 1 unless given) and {@code --out} (a file for the mismatches). The
 * last line printed is the number of mismatches, and the exit status is 0 only for none.
 */
final class Sweep {

  private static final long HOURS = 2 * 3600;

  /** A file of a night in which everything is wrong still tells what is. */
  private static final int MOST_LINES = 1000;

  private static final Set<String> FORMS =
      Set.of("toLocal", "table", "earlier", "gapEnd", "kept");

  private final String form;
  private final VectorSpecies<Long> species;
  private final long step;
  private final Consumer<long[]> tamper;

  private final LongAdder changes = new LongAdder();
  private final LongAdder lanes = new LongAdder();
  private final AtomicInteger noTable = new AtomicInteger();
  private final LongAdder mismatches = new LongAdder();
  private final List<String> lines = Collections.synchronizedList(new ArrayList<>());

  private Sweep(
      String form, VectorSpecies<Long> species, long step, Consumer<long[]> tamper) {
    this.form = form;
    this.species = species;
    this.step = step;
    this.tamper = tamper;
  }

  public static void main(String[] args) throws IOException {
    System.exit(run(System.out, results -> {}, args));
  }

  /**
   * Runs a sweep and returns the exit status.
   *
   * @param tamper is given the first words of each result before they are checked, so that a test
   *     can spoil one
   */
  static int run(PrintStream log, Consumer<long[]> tamper, String... args) throws IOException {
    Map<String, String> options = options(args);
    String form = options.getOrDefault("--form", "");
    if (!FORMS.contains(form)) {
      throw new IllegalArgumentException("--form must be one of " + FORMS + ", not " + form);
    }
    String bits = options.getOrDefault("--species", "max");
    VectorSpecies<Long> species = bits.equals("max") ? LongVector.SPECIES_MAX
        : VectorSpecies.of(long.class, VectorShape.forBitSize(Integer.parseInt(bits)));
    if (species.length() > LongVector.SPECIES_MAX.length()) {
      log.println(bits + ": not on this host");
      return 0;
    }
    String[] shard = options.getOrDefault("--shard", "0/1").split("/");
    int index = Integer.parseInt(shard[0]);
    int of = Integer.parseInt(shard[1]);
    long step = Long.parseLong(options.getOrDefault("--step", "1"));
    if (index < 0 || index >= of || step < 1) {
      throw new IllegalArgumentException("no such --shard or --step");
    }

    var sweep = new Sweep(form, species, step, tamper);
    var sets = Inputs.sets();
    int[] mine = IntStream.range(0, sets.size()).filter(i -> i % of == index).toArray();
    IntStream.of(mine).parallel().forEach(i -> sweep.set(sets.get(i)));

    log.println("JDK " + Runtime.version() + ", tzdb " + Inputs.tzdb() + ", " + species);
    log.println(form + ": " + mine.length + " sets, " + sweep.changes + " changes, "
        + sweep.lanes + " lanes" + (form.equals("table")
            ? ", no table: " + sweep.noTable + " sets and shapes" : ""));
    sweep.lines.forEach(log::println);
    if (options.containsKey("--out")) {
      Path out = Path.of(options.get("--out"));
      Files.createDirectories(out.toAbsolutePath().getParent());
      Files.write(out, sweep.lines);
    }
    if (sweep.lanes.sum() == 0) {
      log.println("nothing was checked");
      return 1;
    }
    log.println(sweep.mismatches + " mismatches");
    return sweep.mismatches.sum() == 0 ? 0 : 1;
  }

  private static Map<String, String> options(String[] args) {
    var known = Set.of("--form", "--species", "--shard", "--step", "--out");
    var options = new HashMap<String, String>();
    for (int i = 0; i < args.length; i += 2) {
      if (!known.contains(args[i]) || i + 1 == args.length) {
        throw new IllegalArgumentException("no such option, or no value for it: " + args[i]);
      }
      options.put(args[i], args[i + 1]);
    }
    return options;
  }

  // ---------------------------------------------------------------------------------------------

  private void set(Inputs.RuleSet set) {
    ZoneData data = Zones.of(set.rules());
    ZoneId zone = ZoneId.of(set.id());
    boolean instants = form.equals("toLocal") || form.equals("table");
    for (int r = 0; r < data.size(); r++) {
      long lo = instants ? data.atOf(r) : data.loOf(r);
      long hi = instants ? lo : data.hiOf(r);
      changes.increment();
      for (Shape shape : ZoneFixtures.shapes(lo - HOURS, hi + HOURS)) {
        Lanes in = points(shape, lo, hi);
        switch (form) {
          case "toLocal" -> toLocal(zone, data, in, lo, hi);
          case "table" -> table(zone, data, in, lo, hi, r);
          case "earlier" -> toInstant(zone, data, in, lo, hi, Resolve.EARLIER);
          case "gapEnd" -> toInstant(zone, data, in, lo, hi, Resolve.GAP_END);
          default -> kept(zone, data, in, lo, hi, r);
        }
      }
    }
  }

  /** Two hours either side of a window, with the finest neighbours of both its ends. */
  private Lanes points(Shape shape, long lo, long hi) {
    long unit = shape.perSecond;
    int n = (int) ((hi - lo + 2 * HOURS) / step) + 1;
    int padded = Math.ceilDiv(n + 6, species.length()) * species.length();
    long[] first = new long[padded];
    long[] second = new long[padded];
    long[] words = {0, 1 % shape.nanosPerUnit, shape.nanosPerUnit - 1};
    long[] ends = {
        lo * unit - 1, lo * unit, lo * unit + 1, hi * unit - 1, hi * unit, hi * unit + 1};
    for (int i = 0; i < padded; i++) {
      // Every other point is the last value of its second.
      first[i] = i < n ? (lo - HOURS + i * step) * unit + i % 2 * (unit - 1)
          : ends[(i - n) % ends.length];
      second[i] = words[i % 3];
    }
    return new Lanes(shape, first, second);
  }

  /** One vector of a form: its lanes, where in the arrays it is, and the lanes wanted or null. */
  private interface Body {
    LongVector apply(LongVector x, int i, VectorMask<Long> live);
  }

  private void toLocal(ZoneId zone, ZoneData data, Lanes in, long lo, long hi) {
    Shape shape = in.shape();
    ZoneSteps steps = ZoneFixtures.zoneSteps(data, shape, lo - HOURS, hi + HOURS, -1);
    Pair[] expected = new Pair[in.length()];
    for (int i = 0; i < expected.length; i++) {
      expected[i] = Oracle.toLocal(zone, in.pair(i));
    }
    Body form = (x, i, live) -> switch (shape) {
      case SECONDS -> live == null
          ? VChrono.toLocal(x, steps) : VChrono.toLocal(x, steps, live);
      case MICROS -> live == null
          ? VChrono.toLocalMicros(x, steps) : VChrono.toLocalMicros(x, steps, live);
      case NANOS -> live == null
          ? VChrono.toLocalNanos(x, steps) : VChrono.toLocalNanos(x, steps, live);
    };
    check("steps", zone, in, null, expected, false, form);
    check("steps, a mask", zone, in, null, expected, true, form);
    check("steps, compares", zone, in, null, expected, false,
        (x, i, live) -> x.add(ToLocal.maskedOffset(x, steps)));
    check("steps, signs", zone, in, null, expected, false,
        (x, i, live) -> x.add(ToLocal.noMaskOffset(x, steps)));
  }

  private void table(ZoneId zone, ZoneData data, Lanes in, long lo, long hi, int r) {
    Shape shape = in.shape();
    boolean has = switch (shape) {
      case SECONDS -> ZoneTable.has(data);
      case MICROS -> ZoneTable.hasMicros(data);
      case NANOS -> ZoneTable.hasNanos(data);
    };
    if (!has) {
      noTable.addAndGet(r == 0 ? 1 : 0);
      return;
    }
    ZoneTable table = switch (shape) {
      case SECONDS -> ZoneTable.of(data);
      case MICROS -> ZoneTable.ofMicros(data);
      case NANOS -> ZoneTable.ofNanos(data);
    };
    if (!table.covers((lo - HOURS) * shape.perSecond, (hi + HOURS + 1) * shape.perSecond)) {
      return;
    }
    Pair[] expected = new Pair[in.length()];
    for (int i = 0; i < expected.length; i++) {
      expected[i] = Oracle.toLocal(zone, in.pair(i));
    }
    int[] ints = new int[2 * species.length()];
    long[] longs = new long[species.length()];
    Body form = (x, i, live) -> switch (shape) {
      case SECONDS -> live == null
          ? VChrono.toLocal(x, table, ints) : VChrono.toLocal(x, table, ints, live);
      case MICROS -> live == null
          ? VChrono.toLocalMicros(x, table, ints) : VChrono.toLocalMicros(x, table, ints, live);
      case NANOS -> live == null
          ? VChrono.toLocalNanos(x, table, ints) : VChrono.toLocalNanos(x, table, ints, live);
    };
    check("table", zone, in, null, expected, false, form);
    check("table, a mask", zone, in, null, expected, true, form);
    check("table, loads", zone, in, null, expected, false,
        (x, i, live) -> x.add(TableLookup.scalarLoads(x, table, longs)));
  }

  private void toInstant(
      ZoneId zone, ZoneData data, Lanes in, long lo, long hi, Resolve rule) {
    Shape shape = in.shape();
    LocalSteps steps =
        ZoneFixtures.localSteps(data, shape, rule, lo - HOURS, hi + HOURS, -1);
    Pair[] expected = new Pair[in.length()];
    for (int i = 0; i < expected.length; i++) {
      expected[i] = Oracle.toInstant(zone, in.pair(i), rule);
    }
    Body form = (x, i, live) -> switch (shape) {
      case SECONDS -> live == null
          ? VChrono.toInstant(x, steps) : VChrono.toInstant(x, steps, live);
      case MICROS -> live == null
          ? VChrono.toInstantMicros(x, steps) : VChrono.toInstantMicros(x, steps, live);
      case NANOS -> live == null
          ? VChrono.toInstantNanos(x, steps) : VChrono.toInstantNanos(x, steps, live);
    };
    Body second = rule == Resolve.EARLIER ? null : (x, i, live) -> {
      VectorMask<Long> gap = VChrono.insideGap(x, steps);
      return LongVector.fromArray(species, in.second(), i)
          .blend(0, live == null ? gap : gap.and(live));
    };
    check("steps", zone, in, second, expected, false, form);
    check("steps, a mask", zone, in, second, expected, true, form);
  }

  /** With the offset before the change kept, and then the one after it. */
  private void kept(ZoneId zone, ZoneData data, Lanes in, long lo, long hi, int r) {
    Shape shape = in.shape();
    LocalSteps steps =
        ZoneFixtures.localSteps(data, shape, Resolve.KEPT, lo - HOURS, hi + HOURS, -1);
    for (int seconds : new int[] {data.secondsOf(r), data.secondsOf(r + 1)}) {
      LongVector offset = LongVector.broadcast(species, seconds * shape.perSecond);
      Pair[] expected = new Pair[in.length()];
      for (int i = 0; i < expected.length; i++) {
        expected[i] = Oracle.toInstantKept(
            zone, in.pair(i), shape.offset(seconds * shape.perSecond));
      }
      Body form = (x, i, live) -> switch (shape) {
        case SECONDS -> live == null ? VChrono.toInstantKept(x, offset, steps)
            : VChrono.toInstantKept(x, offset, steps, live);
        case MICROS -> live == null ? VChrono.toInstantKeptMicros(x, offset, steps)
            : VChrono.toInstantKeptMicros(x, offset, steps, live);
        case NANOS -> live == null ? VChrono.toInstantKeptNanos(x, offset, steps)
            : VChrono.toInstantKeptNanos(x, offset, steps, live);
      };
      check("kept " + seconds, zone, in, null, expected, false, form);
      check("kept " + seconds + ", a mask", zone, in, null, expected, true, form);
    }
  }

  /**
   * Runs an arm over the lanes and holds both words to {@code expected}.
   *
   * @param second what the caller does to the second word, or null where it stays
   * @param masked whether two lanes of three are wanted: the third keeps its input
   */
  private void check(String arm, ZoneId zone, Lanes in, Body second, Pair[] expected,
      boolean masked, Body body) {
    Shape shape = in.shape();
    int n = in.length();
    long[] first = new long[n];
    long[] seconds = second == null ? in.second() : new long[n];
    boolean[] live = new boolean[n];
    for (int i = 0; i < n; i++) {
      live[i] = !masked || i % 3 != 0;
    }
    for (int i = 0; i < n; i += species.length()) {
      var x = LongVector.fromArray(species, in.first(), i);
      VectorMask<Long> mask = masked ? VectorMask.fromArray(species, live, i) : null;
      body.apply(x, i, mask).intoArray(first, i);
      if (second != null) {
        second.apply(x, i, mask).intoArray(seconds, i);
      }
    }
    tamper.accept(first);
    lanes.add(n);
    for (int i = 0; i < n; i++) {
      long wantFirst = live[i] ? shape.first(expected[i]) : in.first()[i];
      long wantSecond = live[i] ? shape.second(expected[i]) : in.second()[i];
      if (first[i] != wantFirst || shape.hasSecondWord() && seconds[i] != wantSecond) {
        mismatches.increment();
        if (lines.size() < MOST_LINES) {
          lines.add(form + " (" + arm + ") " + shape + " " + zone + (live[i] ? "" : " not live")
              + ": input " + in.first()[i] + " " + in.second()[i] + " expected " + wantFirst + " "
              + wantSecond + " got " + first[i] + " " + seconds[i]);
        }
      }
    }
  }
}

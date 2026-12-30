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
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import java.util.function.LongUnaryOperator;
import java.util.stream.IntStream;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;

/**
 * Compares one form with {@code java.time} on every second around every change of every distinct
 * set of rules in the JDK, in each shape that holds the change. Each vector arm of the form runs,
 * with the fewest steps and with 8, and the form for the lanes set in a mask, and the scalar form.
 * {@code plusNanos} reads no zone and is not here. The form {@code ofInstant} is {@code
 * LocalDateTimeVector.ofInstant}, over arrays that mix each change's seconds with rows from the
 * other side of 1900 to 2100, and the form {@code atZone} is {@code atZone} of the local times
 * around each change and {@code ofLocal} with the offset after it, over such arrays. The form
 * {@code clock} is {@code getHour}, {@code getMinute} and {@code getSecond}, the form {@code
 * calendar} {@code epochDay} and the calendar getters, and the form {@code truncated} {@code
 * truncatedTo} every unit, on the local times around each change. The form {@code zoned} is {@code
 * ZonedDateTimeVector.truncatedTo} on the instants around each change. The nightly workflow runs
 * it; by hand:
 *
 * <pre>
 *   mvn -q test-compile
 *   java --add-modules jdk.incubator.vector -cp target/classes:target/test-classes \
 *       io.github.vecbricks.vechrono.Sweep --form toLocal --species max
 * </pre>
 *
 * <p>The options are {@code --form} (toLocal, table, earlier, later, gapEnd, kept, clock, calendar,
 * truncated, zoned, ofInstant or atZone), {@code --species} (128, 256, 512 or max; the last two are
 * types over arrays and have the host's own), {@code --shard i/n} (the sets whose index is i modulo
 * n), {@code --step} (seconds between two points, 1 unless given) and {@code --out} (a file for the
 * mismatches, each written as it is found). The last line of both is the number of mismatches: a
 * file without it is of a run cut short. The exit status is 0 only for none, with every zone read.
 */
final class Sweep {

  private static final long HOURS = 2 * 3600;

  /** A file of a night in which everything is wrong still tells what is. */
  private static final int MOST_LINES = 1000;

  /** One zone does not fill the file. */
  private static final int MOST_LINES_A_ZONE = 3;

  /** The fewest steps that hold the window, and 8 for a range from up to seven changes before. */
  private static final int[] COUNTS = {-1, 8};

  /** The arms with compares and with signs, and the first alone. */
  private static final boolean[] BOTH = {false, true};
  private static final boolean[] MASKS = {false};

  private static final Set<String> FORMS =
      Set.of("toLocal", "table", "earlier", "later", "gapEnd", "kept", "clock", "calendar",
          "truncated", "zoned", "ofInstant", "atZone");

  private final String form;
  private final VectorSpecies<Long> species;
  private final long step;
  private final Consumer<long[]> tamper;

  private final PrintStream log;
  private final Writer out;

  private final LongAdder changes = new LongAdder();
  private final Map<Shape, LongAdder> checked = adders();
  private final LongAdder lanes = new LongAdder();
  /** The arrays of {@code ofInstant} and {@code atZone} that were answered a block at a time. */
  private final LongAdder blocks = new LongAdder();
  private final LongAdder mismatches = new LongAdder();
  private final Map<String, Integer> linesOf = new HashMap<>();
  private int lines;

  private Sweep(String form, VectorSpecies<Long> species, long step, Consumer<long[]> tamper,
      PrintStream log, Writer out) {
    this.form = form;
    this.species = species;
    this.step = step;
    this.tamper = tamper;
    this.log = log;
    this.out = out;
  }

  private static Map<Shape, LongAdder> adders() {
    var adders = new EnumMap<Shape, LongAdder>(Shape.class);
    for (Shape shape : Shape.values()) {
      adders.put(shape, new LongAdder());
    }
    return adders;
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
    VectorSpecies<Long> species = species(options.getOrDefault("--species", "max"));
    String shard = options.getOrDefault("--shard", "0/1");
    if (!shard.matches("\\d{1,6}/\\d{1,6}")) {
      throw new IllegalArgumentException("--shard must be i/n, not " + shard);
    }
    int index = Integer.parseInt(shard.substring(0, shard.indexOf('/')));
    int of = Integer.parseInt(shard.substring(shard.indexOf('/') + 1));
    long step = Long.parseLong(options.getOrDefault("--step", "1"));
    if (index >= of || step < 1) {
      throw new IllegalArgumentException("no such --shard or --step");
    }
    if (!options.containsKey("--out")) {
      return run(log, tamper, form, species, index, of, step, Writer.nullWriter());
    }
    Path out = Path.of(options.get("--out"));
    Files.createDirectories(out.toAbsolutePath().getParent());
    try (Writer writer = Files.newBufferedWriter(out)) {
      return run(log, tamper, form, species, index, of, step, writer);
    }
  }

  private static int run(PrintStream log, Consumer<long[]> tamper, String form,
      VectorSpecies<Long> species, int index, int of, long step, Writer out) throws IOException {
    var sweep = new Sweep(form, species, step, tamper, log, out);
    var sets = Inputs.sets();
    int[] mine = IntStream.range(0, sets.size()).filter(i -> i % of == index).toArray();
    log.println("JDK " + Runtime.version() + ", tzdb " + Inputs.tzdb() + ", " + species);
    IntStream.of(mine).parallel().forEach(i -> sweep.setOrFailure(sets.get(i)));

    // A shape is checked at fewer changes than there are where a long, or the table, ends first.
    log.println(form + ": " + mine.length + " sets, " + sweep.changes + " changes, checked in "
        + sweep.checked + ", " + sweep.lanes + " lanes"
        + (Set.of("ofInstant", "atZone").contains(form)
            ? ", " + sweep.blocks + " arrays by blocks" : ""));
    if (sweep.lanes.sum() == 0) {
      log.println("nothing was checked");
      return 1;
    }
    String last = sweep.mismatches + " mismatches";
    out.write(last + "\n");
    log.println(last);
    return sweep.mismatches.sum() == 0 ? 0 : 1;
  }

  static VectorSpecies<Long> species(String bits) {
    VectorSpecies<Long> species = switch (bits) {
      case "max" -> LongVector.SPECIES_MAX;
      case "128" -> LongVector.SPECIES_128;
      case "256" -> LongVector.SPECIES_256;
      case "512" -> LongVector.SPECIES_512;
      default -> throw new IllegalArgumentException("no such --species: " + bits);
    };
    if (species.length() > LongVector.SPECIES_MAX.length()) {
      throw new IllegalArgumentException("this host has no vectors of " + bits + " bits");
    }
    return species;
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

  /** A zone that throws is a mismatch, and the others are still swept. */
  private void setOrFailure(Inputs.RuleSet set) {
    try {
      set(set);
    } catch (RuntimeException e) {
      wrong("a failure", set.id(), failure(e));
    }
  }

  /** The JVM drops the trace of an exception that compiled code throws often. */
  static String failure(RuntimeException e) {
    StackTraceElement[] trace = e.getStackTrace();
    return trace.length == 0 ? e + ", with no trace" : e + " at " + trace[0];
  }

  private synchronized void wrong(String arm, String zone, String what) {
    mismatches.increment();
    if (lines == MOST_LINES
        || linesOf.merge(arm + " " + zone, 1, Integer::sum) > MOST_LINES_A_ZONE) {
      return;
    }
    lines++;
    String line = form + " (" + arm + ") " + zone + ": " + what;
    log.println(line);
    try {
      out.write(line + "\n");
      out.flush();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private void set(Inputs.RuleSet set) {
    ZoneData data = Zones.of(set.rules());
    if (!data.served()) {
      throw new IllegalStateException("the zone is refused");
    }
    ZoneId zone = ZoneId.of(set.id());
    boolean instants =
        form.equals("toLocal") || form.equals("table") || form.equals("zoned")
            || form.equals("ofInstant");
    for (int r = 0; r < data.size(); r++) {
      long lo = instants ? data.atOf(r) : data.loOf(r);
      long hi = instants ? lo : data.hiOf(r);
      changes.increment();
      for (Shape shape : ZoneFixtures.shapes(lo - HOURS, hi + HOURS)) {
        Lanes in = points(shape, lo, hi);
        boolean covered = true;
        switch (form) {
          case "toLocal" -> toLocal(zone, data, in, lo, hi, r);
          case "table" -> covered = table(zone, data, in, lo, hi);
          case "ofInstant" -> covered = ofInstant(zone, in, lo);
          case "atZone" -> covered = atZone(zone, in, lo, data.secondsOf(r + 1));
          case "earlier" -> toInstant(zone, data, in, lo, hi, r, Resolve.EARLIER);
          case "later" -> toInstant(zone, data, in, lo, hi, r, Resolve.LATER);
          case "gapEnd" -> toInstant(zone, data, in, lo, hi, r, Resolve.GAP_END);
          case "clock" -> fields(zone, in, ClockField.values());
          case "calendar" -> fields(zone, in, CalendarField.values());
          case "truncated" -> truncated(zone, in);
          case "zoned" -> zoned(zone, in);
          default -> kept(zone, data, in, lo, hi, r);
        }
        checked.get(shape).add(covered ? 1 : 0);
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

  /** Where the range of the steps starts, so that the change is in each of 8 steps in turn. */
  private long least(ZoneData data, Shape shape, int count, long lo, long hi, int r) {
    int from = r - r % 8;
    if (count < 8 || from == r) {
      return lo - HOURS;
    }
    boolean instants = form.equals("toLocal");
    long least = (instants ? data.atOf(from) : data.loOf(from)) - HOURS;
    int held = instants ? data.changes(least, hi + HOURS) : data.localChanges(least, hi + HOURS);
    return held <= 8 && ZoneFixtures.shapes(least, lo).contains(shape) ? least : lo - HOURS;
  }

  /** One vector of a form: its lanes, where in the arrays it is, and the lanes wanted or null. */
  private interface Body {
    LongVector apply(LongVector x, int i, VectorMask<Long> live);
  }

  private void toLocal(ZoneId zone, ZoneData data, Lanes in, long lo, long hi, int r) {
    Shape shape = in.shape();
    Pair[] expected = new Pair[in.length()];
    for (int i = 0; i < expected.length; i++) {
      expected[i] = Oracle.toLocal(zone, in.pair(i));
    }
    for (int count : COUNTS) {
      ZoneSteps steps = ZoneFixtures.zoneSteps(
          data, shape, least(data, shape, count, lo, hi, r), hi + HOURS, count);
      Body form = (x, i, live) -> switch (shape) {
        case SECONDS -> live == null
            ? VChrono.toLocal(x, steps) : VChrono.toLocal(x, steps, live);
        case MICROS -> live == null
            ? VChrono.toLocalMicros(x, steps) : VChrono.toLocalMicros(x, steps, live);
        case NANOS -> live == null
            ? VChrono.toLocalNanos(x, steps) : VChrono.toLocalNanos(x, steps, live);
      };
      String arm = steps.count() + " steps";
      check(arm, zone, in, null, expected, false, form);
      check(arm + ", a mask", zone, in, null, expected, true, form);
      check(arm + ", compares", zone, in, null, expected, false,
          (x, i, live) -> x.add(ToLocal.maskedOffset(x, steps)));
      if (steps.noMaskExact()) {
        check(arm + ", signs", zone, in, null, expected, false,
            (x, i, live) -> x.add(ToLocal.noMaskOffset(x, steps)));
      }
    }
    scalar(zone, in, expected, switch (shape) {
      case SECONDS -> x -> VChrono.toLocal(x, data);
      case MICROS -> x -> VChrono.toLocalMicros(x, data);
      case NANOS -> x -> VChrono.toLocalNanos(x, data);
    });
  }

  /** False where the table does not reach the change. */
  private boolean table(ZoneId zone, ZoneData data, Lanes in, long lo, long hi) {
    Shape shape = in.shape();
    boolean has = switch (shape) {
      case SECONDS -> ZoneTable.has(data);
      case MICROS -> ZoneTable.hasMicros(data);
      case NANOS -> ZoneTable.hasNanos(data);
    };
    if (!has) {
      throw new IllegalStateException("no table in " + shape);
    }
    ZoneTable table = switch (shape) {
      case SECONDS -> ZoneTable.of(data);
      case MICROS -> ZoneTable.ofMicros(data);
      case NANOS -> ZoneTable.ofNanos(data);
    };
    if (!table.covers((lo - HOURS) * shape.perSecond, (hi + HOURS + 1) * shape.perSecond)) {
      return false;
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
    return true;
  }

  /** Instants outside the table's years, and instants inside them that are far apart. */
  private static final long[] FAR = {253_386_532_800L, 5_689_612_800L, -5_364_662_400L,
      -2_208_988_801L, 4_102_444_800L};
  private static final long[] NEAR = {946_684_800L, 962_409_600L};
  private static final long[] APART = {-2_177_452_800L, 4_086_547_200L};

  /**
   * The type over arrays, over the points with every eighth row from the other side of the table's
   * years, so that a change in them is among far rows and a change outside them among near ones.
   * {@code wide} adds rows that are far apart inside those years, which takes the table where the
   * points alone take the steps. False in a shape other than seconds, which the type does not have.
   */
  private boolean ofInstant(ZoneId zone, Lanes in, long lo) {
    if (in.shape() != Shape.SECONDS) {
      return false;
    }
    for (boolean wide : BOTH) {
      Lanes rows = mixed(in, lo, wide);
      long[] first = rows.first();
      Pair[] expected = new Pair[rows.length()];
      for (int i = 0; i < expected.length; i++) {
        expected[i] = Oracle.toLocal(zone, rows.pair(i));
      }
      var got = LocalDateTimeVector.ofInstant(InstantVector.wrap(first, rows.second()), zone);
      blocks.add(Rows.workspace().offsets.form() == ZoneOffsets.Form.BLOCKS ? 1 : 0);
      boolean[] live = new boolean[rows.length()];
      Arrays.fill(live, true);
      hold(wide ? "arrays, far apart" : "arrays", zone, rows, got.secondArray(), got.nanoArray(),
          expected, live);
    }
    return true;
  }

  private static Lanes mixed(Lanes in, long lo, boolean wide) {
    boolean inside = ZoneTable.coversSeconds(lo - HOURS, lo + HOURS);
    long[] first = in.first().clone();
    for (int i = 3; i < first.length; i += 8) {
      first[i] = inside ? FAR[i / 8 % FAR.length] : NEAR[i / 8 % NEAR.length];
    }
    for (int i = 5; wide && i < first.length; i += 8) {
      first[i] = APART[i / 8 % APART.length];
    }
    return new Lanes(in.shape(), first, in.second());
  }

  /** As {@link #ofInstant}, for the way back: the instants, and the local times of the results. */
  private boolean atZone(ZoneId zone, Lanes in, long lo, int after) {
    if (in.shape() != Shape.SECONDS) {
      return false;
    }
    ZoneOffset kept = ZoneOffset.ofTotalSeconds(after);
    long[] preferred = new long[in.length()];
    Arrays.fill(preferred, after);
    boolean[] live = new boolean[in.length()];
    Arrays.fill(live, true);
    for (boolean wide : BOTH) {
      Lanes rows = mixed(in, lo, wide);
      var locals = LocalDateTimeVector.wrap(rows.first(), rows.second());
      for (boolean ofLocal : BOTH) {
        var got = ofLocal ? ZonedDateTimeVector.ofLocal(locals, zone, preferred)
            : locals.atZone(zone);
        blocks.add(Rows.workspace().instants.form() == ZoneOffsets.Form.BLOCKS ? 1 : 0);
        Pair[] instant = new Pair[rows.length()];
        Pair[] local = new Pair[rows.length()];
        for (int i = 0; i < instant.length; i++) {
          LocalDateTime at = rows.pair(i).local();
          ZonedDateTime want = ofLocal ? ZonedDateTime.ofLocal(at, zone, kept) : at.atZone(zone);
          instant[i] = Pair.of(want.toInstant());
          local[i] = Pair.of(want.toLocalDateTime());
        }
        String arm = (ofLocal ? "ofLocal" : "atZone") + (wide ? ", far apart" : "");
        hold(arm, zone, rows, got.secondArray(), got.nanoArray(), instant, live);
        var moved = got.toLocalDateTime();
        hold(arm + ", local", zone, rows, moved.secondArray(), moved.nanoArray(), local, live);
      }
    }
    return true;
  }

  private void toInstant(
      ZoneId zone, ZoneData data, Lanes in, long lo, long hi, int r, Resolve rule) {
    Shape shape = in.shape();
    Pair[] expected = new Pair[in.length()];
    for (int i = 0; i < expected.length; i++) {
      expected[i] = Oracle.toInstant(zone, in.pair(i), rule);
    }
    for (int count : COUNTS) {
      LocalSteps steps = ZoneFixtures.localSteps(
          data, shape, rule, least(data, shape, count, lo, hi, r), hi + HOURS, count);
      Body form = (x, i, live) -> ZoneFixtures.toInstant(x, steps, live);
      Body second = rule != Resolve.GAP_END ? null : (x, i, live) -> {
        VectorMask<Long> gap = VChrono.insideGap(x, steps);
        return LongVector.fromArray(species, in.second(), i)
            .blend(0, live == null ? gap : gap.and(live));
      };
      String arm = steps.count() + " steps";
      check(arm, zone, in, second, expected, false, form);
      check(arm + ", a mask", zone, in, second, expected, true, form);
      for (boolean noMask : steps.noMaskExact ? BOTH : MASKS) {
        Body inside = rule != Resolve.GAP_END ? null : (x, i, live) ->
            LongVector.fromArray(species, in.second(), i)
                .blend(0, ToInstant.insideGap(x, steps, noMask));
        check(arm + (noMask ? ", signs" : ", compares"), zone, in, inside, expected, false,
            (x, i, live) -> rule == Resolve.GAP_END ? ToInstant.gapEnd(x, steps, noMask)
                : ToInstant.earlier(x, steps, noMask));
      }
    }
    scalar(zone, in, expected, switch (shape) {
      case SECONDS -> x -> VChrono.toInstant(x, data, rule);
      case MICROS -> x -> VChrono.toInstantMicros(x, data, rule);
      case NANOS -> x -> VChrono.toInstantNanos(x, data, rule);
    });
  }

  /** With the offset before the change kept, the one after it, and one that is neither. */
  private void kept(ZoneId zone, ZoneData data, Lanes in, long lo, long hi, int r) {
    Shape shape = in.shape();
    long before = data.secondsOf(r) * shape.perSecond;
    long after = data.secondsOf(r + 1) * shape.perSecond;
    long neither = Math.max(before, after) + (shape == Shape.SECONDS ? 900 : 1);
    for (long kept : new long[] {before, after, neither}) {
      LongVector offset = LongVector.broadcast(species, kept);
      Pair[] expected = new Pair[in.length()];
      for (int i = 0; i < expected.length; i++) {
        expected[i] = Oracle.toInstantKept(zone, in.pair(i), shape.offset(kept));
      }
      for (int count : COUNTS) {
        LocalSteps steps = ZoneFixtures.localSteps(
            data, shape, Resolve.KEPT, least(data, shape, count, lo, hi, r), hi + HOURS, count);
        Body form = (x, i, live) -> switch (shape) {
          case SECONDS -> live == null ? VChrono.toInstantKept(x, offset, steps)
              : VChrono.toInstantKept(x, offset, steps, live);
          case MICROS -> live == null ? VChrono.toInstantKeptMicros(x, offset, steps)
              : VChrono.toInstantKeptMicros(x, offset, steps, live);
          case NANOS -> live == null ? VChrono.toInstantKeptNanos(x, offset, steps)
              : VChrono.toInstantKeptNanos(x, offset, steps, live);
        };
        String arm = "kept " + kept + ", " + steps.count() + " steps";
        check(arm, zone, in, null, expected, false, form);
        check(arm + ", a mask", zone, in, null, expected, true, form);
        for (boolean noMask : steps.noMaskExact ? BOTH : MASKS) {
          check(arm + (noMask ? ", signs" : ", compares"), zone, in, null, expected, false,
              (x, i, live) -> ToInstant.kept(x, offset, steps, noMask));
        }
      }
      scalar(zone, in, expected, switch (shape) {
        case SECONDS -> x -> VChrono.toInstantKept(x, kept, data);
        case MICROS -> x -> VChrono.toInstantKeptMicros(x, kept, data);
        case NANOS -> x -> VChrono.toInstantKeptNanos(x, kept, data);
      });
    }
  }

  /** The fields, for every lane and for some: a lane that is not live keeps any long. */
  private void fields(ZoneId zone, Lanes in, LocalField[] fields) {
    Shape shape = in.shape();
    int n = in.length();
    for (LocalField field : fields) {
      long[] want = Arrays.stream(in.first()).map(x -> field.of(shape, x)).toArray();
      for (boolean masked : new boolean[] {false, true}) {
        boolean[] live = new boolean[n];
        long[] input = in.first().clone();
        for (int i = 0; i < n; i++) {
          live[i] = !masked || i % 5 % 3 != 0;
          if (!live[i]) {
            input[i] = i % 5 == 0 ? Long.MAX_VALUE - i : Long.MIN_VALUE + i;
          }
        }
        long[] got = new long[n];
        for (int i = 0; i < n; i += species.length()) {
          VectorMask<Long> mask = masked ? VectorMask.fromArray(species, live, i) : null;
          field.run(shape, LongVector.fromArray(species, input, i), mask).intoArray(got, i);
        }
        tamper.accept(got);
        lanes.add(n);
        for (int i = 0; i < n; i++) {
          long expected = live[i] ? want[i] : input[i];
          if (got[i] != expected) {
            wrong(field + (masked ? ", a mask" : "") + ", " + shape, zone.getId(),
                (live[i] ? "" : "not live, ") + "input " + input[i] + " expected " + expected
                    + " got " + got[i]);
          }
        }
      }
    }
  }

  /** Each unit, on values around a change, for every lane and for some. */
  private void truncated(ZoneId zone, Lanes in) {
    Shape shape = in.shape();
    int n = in.length();
    for (ChronoUnit unit : Truncated.UNITS) {
      for (boolean masked : new boolean[] {false, true}) {
        boolean[] live = new boolean[n];
        long[] first = in.first().clone();
        long[] second = in.second().clone();
        Pair[] want = new Pair[n];
        for (int i = 0; i < n; i++) {
          live[i] = !masked || i % 5 % 3 != 0;
          if (live[i]) {
            want[i] = Pair.of(in.pair(i).instant().truncatedTo(unit));
          } else {
            first[i] = i % 5 == 0 ? Long.MAX_VALUE - i : Long.MIN_VALUE + i;
          }
        }
        long[] gotFirst = new long[n];
        long[] gotSecond = new long[n];
        for (int i = 0; i < n; i += species.length()) {
          VectorMask<Long> mask = masked ? VectorMask.fromArray(species, live, i) : null;
          Truncated.first(shape, LongVector.fromArray(species, first, i), unit, mask)
              .intoArray(gotFirst, i);
          Truncated.second(shape, LongVector.fromArray(species, second, i), unit, mask)
              .intoArray(gotSecond, i);
        }
        hold(unit + (masked ? ", a mask" : ""), zone, new Lanes(shape, first, second), gotFirst,
            gotSecond, want, live);
      }
    }
  }

  /** The type over arrays, in the units that a change can reach, on instants around one. */
  private void zoned(ZoneId zone, Lanes in) {
    if (in.shape() != Shape.SECONDS) {
      return; // The type has one shape.
    }
    var rows = InstantVector.wrap(in.first(), in.second()).atZone(zone);
    for (ChronoUnit unit : new ChronoUnit[] {
        ChronoUnit.MINUTES, ChronoUnit.HOURS, ChronoUnit.HALF_DAYS, ChronoUnit.DAYS}) {
      ZonedDateTimeVector got = rows.truncatedTo(unit);
      tamper.accept(got.secondArray());
      lanes.add(in.length());
      for (int i = 0; i < in.length(); i++) {
        ZonedDateTime want = in.pair(i).instant().atZone(zone).truncatedTo(unit);
        if (got.secondArray()[i] != want.toEpochSecond() || got.nanoArray()[i] != want.getNano()
            || got.offsetArray()[i] != want.getOffset().getTotalSeconds()) {
          wrong(unit.name(), zone.getId(), "input " + in.first()[i] + " " + in.second()[i]
              + " expected " + want + " got " + got.secondArray()[i] + " s, "
              + got.nanoArray()[i] + " ns, offset " + got.offsetArray()[i]);
        }
      }
    }
  }

  /** Runs the scalar form, which gives a first word. */
  private void scalar(ZoneId zone, Lanes in, Pair[] expected, LongUnaryOperator form) {
    boolean[] live = new boolean[in.length()];
    Arrays.fill(live, true);
    hold("scalar", zone, in, Arrays.stream(in.first()).map(form).toArray(), null, expected, live);
  }

  /**
   * Runs an arm over the lanes and holds both words to {@code expected}.
   *
   * @param second what the caller does to the second word, or null where it stays
   * @param masked whether some lanes are not wanted: they hold any long, and keep it
   */
  private void check(String arm, ZoneId zone, Lanes lanes, Body second, Pair[] expected,
      boolean masked, Body body) {
    int n = lanes.length();
    boolean[] live = new boolean[n];
    long[] input = lanes.first().clone();
    for (int i = 0; i < n; i++) {
      // Not in step with the second words, which repeat after three.
      live[i] = !masked || i % 5 % 3 != 0;
      if (!live[i]) {
        input[i] = i % 5 == 0 ? Long.MAX_VALUE - i : Long.MIN_VALUE + i;
      }
    }
    var in = new Lanes(lanes.shape(), input, lanes.second());
    long[] first = new long[n];
    long[] seconds = second == null ? in.second() : new long[n];
    for (int i = 0; i < n; i += species.length()) {
      var x = LongVector.fromArray(species, input, i);
      VectorMask<Long> mask = masked ? VectorMask.fromArray(species, live, i) : null;
      body.apply(x, i, mask).intoArray(first, i);
      if (second != null) {
        second.apply(x, i, mask).intoArray(seconds, i);
      }
    }
    hold(arm, zone, in, first, seconds, expected, live);
  }

  /** Holds the results to {@code expected}; {@code seconds} is null for a form that gives none. */
  private void hold(String arm, ZoneId zone, Lanes in, long[] first, long[] seconds,
      Pair[] expected, boolean[] live) {
    Shape shape = in.shape();
    tamper.accept(first);
    lanes.add(first.length);
    for (int i = 0; i < first.length; i++) {
      long wantFirst = live[i] ? shape.first(expected[i]) : in.first()[i];
      long wantSecond = live[i] ? shape.second(expected[i]) : in.second()[i];
      if (first[i] != wantFirst
          || seconds != null && shape.hasSecondWord() && seconds[i] != wantSecond) {
        wrong(arm + ", " + shape, zone.getId(), (live[i] ? "" : "not live, ") + "input "
            + in.first()[i] + " " + in.second()[i] + " expected " + wantFirst + " " + wantSecond
            + " got " + first[i] + (seconds == null ? "" : " " + seconds[i]));
      }
    }
  }
}

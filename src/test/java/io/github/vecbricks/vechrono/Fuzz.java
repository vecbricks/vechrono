/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import com.sun.management.HotSpotDiagnosticMXBean;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.lang.management.ManagementFactory;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Month;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneOffsetTransitionRule;
import java.time.zone.ZoneOffsetTransitionRule.TimeDefinition;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.IntStream;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;

/**
 * Compares every form with {@code java.time} on random zones, ranges, values, masks and offsets.
 * {@link Sweep} takes every second around the changes that the JDK's zones have; this takes what
 * they do not have. Half of the zones are made up: changes at random times between random offsets,
 * with or without rules for every later year. Each is put to all the forms over a few ranges, and
 * to the types over arrays ({@link FuzzArrays}); {@code plusNanos}, {@code splitNanos}, the
 * clock fields, the calendar fields, the calendar sums and {@code until} get random values. By
 * hand:
 *
 * <pre>
 *   mvn -q test-compile
 *   java --add-modules jdk.incubator.vector -cp target/classes:target/test-classes \
 *       io.github.vecbricks.vechrono.Fuzz --seed 1 --seconds 60
 * </pre>
 *
 * <p>The options are {@code --seed}, {@code --seconds} or {@code --cases} (when to stop),
 * {@code --case} (that one case alone), {@code --part} ({@code forms}, or {@code arrays} for the
 * types over arrays; both without it), {@code --species} (128, 256, 512 or max) and {@code --out}
 * (a file for the mismatches). A case is drawn from the seed and its number alone, so the options
 * that a mismatch's line starts with replay it, on a JDK with the time-zone data that the file's
 * first line names. The types over arrays take the vectors that the JVM prefers whatever {@code
 * --species} is, so a line of theirs also needs the {@code -XX} options of that first line, and a
 * case of theirs alone is refused at another width. Alone, a case also prints the rules of a
 * zone made up. The last line and the exit status are as those of {@link Sweep}.
 */
final class Fuzz {

  /** A run in which everything is wrong still tells what is. */
  private static final int MOST_LINES = 1000;

  /** The two values of {@code --part}. */
  private static final String FORMS = "forms";
  private static final String ARRAYS = "arrays";

  static final String MADE_UP = "a zone made up";

  private static final int LANES = 64;
  private static final int RANGES = 4;

  /** More entries of {@link Zones} than a JDK's zones have, and few enough for the heap. */
  private static final int MOST_ENTRIES = 1000;

  static final long DAY = 86_400L;

  /** Two days inside the seconds that a {@code LocalDateTime} holds. */
  private static final long FAR = LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC) - 2 * DAY;

  /** The last seconds of the ranges that each shape can have. */
  private static final long[] ENDS =
      {FAR, Long.MAX_VALUE / 1_000_000 - 5 * DAY, Long.MAX_VALUE / 1_000_000_000 - 5 * DAY};

  private final long seed;
  private final boolean alone;
  /** The one part to run, or null for both. */
  private final String only;
  private final VectorSpecies<Long> species;
  private final Consumer<long[]> tamper;
  private final PrintStream log;
  private final Writer out;

  private final LongAdder made = new LongAdder();
  private final LongAdder refused = new LongAdder();
  private final LongAdder lanes = new LongAdder();
  private final LongAdder mismatches = new LongAdder();
  private final Map<String, LongAdder> arrays = new ConcurrentSkipListMap<>();
  private int lines;

  private Fuzz(long seed, boolean alone, String only, VectorSpecies<Long> species,
      Consumer<long[]> tamper, PrintStream log, Writer out) {
    this.seed = seed;
    this.alone = alone;
    this.only = only;
    this.species = species;
    this.tamper = tamper;
    this.log = log;
    this.out = out;
  }

  public static void main(String[] args) throws IOException {
    System.exit(run(System.out, results -> {}, args));
  }

  /** Runs the cases and returns the exit status; {@code tamper} is as for {@link Sweep#run}. */
  static int run(PrintStream log, Consumer<long[]> tamper, String... args) throws IOException {
    var known =
        Set.of("--seed", "--seconds", "--cases", "--case", "--part", "--species", "--out");
    var options = new HashMap<String, String>();
    for (int i = 0; i < args.length; i += 2) {
      if (!known.contains(args[i]) || i + 1 == args.length) {
        throw new IllegalArgumentException("no such option, or no value for it: " + args[i]);
      }
      options.put(args[i], args[i + 1]);
    }
    if (!options.containsKey("--seed")
        || !options.containsKey("--seconds") && !options.containsKey("--cases")
            && !options.containsKey("--case")) {
      throw new IllegalArgumentException("--seed is needed, and --seconds, --cases or --case");
    }
    if (!options.containsKey("--out")) {
      return run(log, tamper, options, Writer.nullWriter());
    }
    Path path = Path.of(options.get("--out"));
    Files.createDirectories(path.toAbsolutePath().getParent());
    try (Writer writer = Files.newBufferedWriter(path)) {
      return run(log, tamper, options, writer);
    }
  }

  private static int run(PrintStream log, Consumer<long[]> tamper, Map<String, String> options,
      Writer out) throws IOException {
    long seed = Long.parseLong(options.get("--seed"));
    var species = Sweep.species(options.getOrDefault("--species", "max"));
    boolean alone = options.containsKey("--case");
    String only = options.get("--part");
    if (only != null && !only.equals(FORMS) && !only.equals(ARRAYS)) {
      throw new IllegalArgumentException("no such --part: " + only);
    }
    if (alone && !FORMS.equals(only) && options.containsKey("--species")
        && species.length() != Rows.LANES) {
      throw new IllegalArgumentException("the types over arrays run at "
          + Rows.SPECIES.vectorBitSize() + " bits in this JVM, not at " + species.vectorBitSize()
          + ": start it with -XX:MaxVectorSize=" + species.vectorByteSize()
          + " (and the -XX options of the mismatch's file), or give --part " + FORMS);
    }
    var fuzz = new Fuzz(seed, alone, only, species, tamper, log, out);
    String host = "JDK " + Runtime.version() + vectorOptions() + ", tzdb " + Inputs.tzdb() + ", "
        + species;
    log.println(host + ", seed " + seed);
    out.write(host + "\n");
    var next = new AtomicLong();
    if (alone) {
      fuzz.caseOrFailure(Long.parseLong(options.get("--case")));
      next.set(1);
    } else {
      long cases = Long.parseLong(options.getOrDefault("--cases", "" + Long.MAX_VALUE));
      long seconds = Long.parseLong(options.getOrDefault("--seconds", "1000000"));
      long end = System.nanoTime() + seconds * 1_000_000_000L;
      IntStream.range(0, Runtime.getRuntime().availableProcessors()).parallel().forEach(t -> {
        while (System.nanoTime() < end) {
          long n = next.getAndIncrement();
          if (n >= cases) {
            next.decrementAndGet();
            return;
          }
          fuzz.caseOrFailure(n);
        }
      });
    }
    log.println(next + " cases, " + fuzz.made + " zones made up, " + fuzz.refused
        + " of them refused, " + fuzz.lanes + " lanes, arrays " + fuzz.arrays);
    if (fuzz.lanes.sum() == 0 && fuzz.arrays.isEmpty() && !alone) {
      log.println("nothing was checked");
      return 1;
    }
    String last = fuzz.mismatches + " mismatches";
    out.write(last + "\n");
    log.println(last);
    return fuzz.mismatches.sum() == 0 ? 0 : 1;
  }

  /** The options that set the width of this JVM's vectors, as a command has them. */
  private static String vectorOptions() {
    var bean = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
    var options = new StringBuilder();
    for (String name : List.of("MaxVectorSize", "UseAVX")) {
      try {
        options.append(" -XX:").append(name).append('=').append(bean.getVMOption(name).getValue());
      } catch (IllegalArgumentException e) {
        // Arm has no UseAVX.
      }
    }
    return options.toString();
  }

  private synchronized void wrong(long n, String part, String what) {
    mismatches.increment();
    if (lines++ >= MOST_LINES) {
      return;
    }
    var width = part.equals(ARRAYS) ? Rows.SPECIES : species;
    String line = "--seed " + seed + " --species " + width.vectorBitSize() + " --case " + n
        + " --part " + part + ": " + what;
    log.println(line);
    try {
      out.write(line + "\n");
      out.flush();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  // ---------------------------------------------------------------------------------------------
  // A case

  /** A lane that differs from {@code java.time}. */
  static final class Mismatch extends RuntimeException {
    private static final long serialVersionUID = 1;

    final int lane;

    Mismatch(String message, int lane) {
      super(message, null, false, false);
      this.lane = lane;
    }

    /** This one, with more of what the lane was given. */
    Mismatch with(String more) {
      return new Mismatch(getMessage() + ", " + more, lane);
    }
  }

  private void caseOrFailure(long n) {
    // Not a step of SplittableRandom's own, so that two cases do not share their draws.
    var random = new SplittableRandom(seed + n * 0xD1B54A32D192ED03L);
    orWrong(n, FORMS, "", () -> oneCase(n, random));
  }

  private void orWrong(long n, String part, String more, Runnable body) {
    try {
      body.run();
    } catch (Mismatch e) {
      wrong(n, part, e.getMessage() + more);
    } catch (RuntimeException e) {
      wrong(n, part, "a failure: " + e + " at " + frames(e) + more);
    }
  }

  /** The frames of this library: the first is often a check of the JDK's. */
  static List<StackTraceElement> frames(RuntimeException e) {
    return Arrays.stream(e.getStackTrace())
        .filter(frame -> frame.getClassName().startsWith(Fuzz.class.getPackageName()))
        .limit(3).toList();
  }

  private void oneCase(long n, SplittableRandom random) {
    // The types over arrays ask Zones, which keeps each set of rules that was made up.
    if (Zones.cached() > MOST_ENTRIES) {
      Zones.clearForTesting();
    }
    ZoneRules rules;
    ZoneData data;
    String name;
    if (random.nextBoolean()) {
      var sets = Inputs.sets();
      var set = sets.get(random.nextInt(sets.size()));
      name = set.id();
      rules = set.rules();
      data = Zones.of(rules);
      if (!data.served()) {
        throw new Mismatch(name + " is refused: " + data.check(), 0);
      }
    } else {
      name = MADE_UP;
      rules = madeUp(random);
      // Not through Zones, which would keep every one of them.
      data = ZoneData.build(rules);
      made.increment();
      if (!data.served()) {
        refused.increment();
      }
    }
    // Long, so only for the case alone.
    String more = alone && name.equals(MADE_UP)
        ? ", " + rules.getTransitions() + ", then " + rules.getTransitionRules() : "";
    // Each has a random of its own and reports for itself, so that one that fails hides no other.
    Part part = (of, body) -> {
      SplittableRandom own = random.split();
      if (only == null || only.equals(of)) {
        orWrong(n, of, more, () -> body.accept(own));
      }
    };
    if (data.served()) {
      part.run(FORMS, own -> ranges(own, name, rules, data));
    }
    part.run(FORMS, this::splitNanos);
    for (Shape shape : Shape.values()) {
      part.run(FORMS, own -> plusNanos(own, shape));
    }
    // Rules that are not served too: the types over arrays then ask the rules themselves.
    for (int i = 0; i < FuzzArrays.METHODS; i++) {
      int method = i;
      part.run(ARRAYS, own ->
          new FuzzArrays(own, name, rules, data, tamper, arrays).run(method));
    }
    // Last, so that the parts above draw what they drew before it was here.
    part.run(FORMS, own -> localFields(own, ClockField.values()));
    part.run(FORMS, own -> localFields(own, CalendarField.values()));
    part.run(FORMS, this::truncated);
    part.run(ARRAYS, own -> new FuzzArrays(own, name, rules, data, tamper, arrays)
        .run(FuzzArrays.TRUNCATED));
    part.run(FORMS, this::epochCounts);
    part.run(ARRAYS, own -> new FuzzArrays(own, name, rules, data, tamper, arrays)
        .run(FuzzArrays.DATES));
    part.run(FORMS, this::calendarSums);
    part.run(ARRAYS, own -> new FuzzArrays(own, name, rules, data, tamper, arrays)
        .run(FuzzArrays.CALENDAR_SUMS));
    part.run(FORMS, this::untilOfBothWords);
    part.run(FORMS, this::calendarUntil);
    part.run(ARRAYS, own -> new FuzzArrays(own, name, rules, data, tamper, arrays)
        .run(FuzzArrays.UNTIL));
  }

  /** Runs what it is given with a split of the case's random. */
  private interface Part {
    void run(String of, Consumer<SplittableRandom> body);
  }

  private void ranges(SplittableRandom random, String name, ZoneRules rules, ZoneData data) {
    for (int i = 0; i < RANGES; i++) {
      long[] range = range(random, data);
      for (Shape shape : ZoneFixtures.shapes(range[0], range[1])) {
        toLocal(random, name, rules, data, shape, range);
        for (Resolve rule : Resolve.values()) {
          toInstant(random, name, rules, data, shape, range, rule);
        }
      }
    }
  }

  // ---------------------------------------------------------------------------------------------
  // What is drawn

  static ZoneOffset offset(SplittableRandom random) {
    return ZoneOffset.ofTotalSeconds(random.nextInt(4) == 0 ? random.nextInt(-64_800, 64_801)
        : 900 * random.nextInt(-56, 57));
  }

  private static ZoneOffset otherOffset(SplittableRandom random, ZoneOffset than) {
    // Most changes of the JDK's zones are of an hour or less.
    int seconds = than.getTotalSeconds() + 900 * random.nextInt(-8, 9);
    var other = random.nextInt(4) == 0 || Math.abs(seconds) > 64_800 ? offset(random)
        : ZoneOffset.ofTotalSeconds(seconds);
    return other.equals(than) ? otherOffset(random, than) : other;
  }

  /** From minutes to centuries, each size as likely as the next. */
  static long span(SplittableRandom random, long least, long most) {
    return (long) (least * Math.pow((double) most / least, random.nextDouble()));
  }

  private static ZoneRules madeUp(SplittableRandom random) {
    ZoneOffset base = offset(random);
    ZoneOffset wall = base;
    var changes = new ArrayList<ZoneOffsetTransition>();
    long at = random.nextLong(-5_000_000_000L, 2_000_000_000L);
    for (int n = random.nextInt(13); n > 0 && at < 4_000_000_000L; n--) {
      ZoneOffset next = otherOffset(random, wall);
      long second = random.nextInt(4) == 0 ? at : Math.floorDiv(at, 900) * 900;
      changes.add(
          ZoneOffsetTransition.of(LocalDateTime.ofEpochSecond(second, 0, wall), wall, next));
      wall = next;
      at = second + span(random, 3600, 40 * 365 * DAY);
    }
    var yearly = new ArrayList<ZoneOffsetTransitionRule>();
    int rules = changes.isEmpty() || random.nextInt(3) == 0 ? 0 : 1 + random.nextInt(4);
    if (rules > 1) {
      int month = 1 + random.nextInt(3);
      ZoneOffset first = wall;
      for (int i = 1; i <= rules; i++) {
        ZoneOffset next = i == rules ? first : otherOffset(random, wall);
        if (next.equals(wall)) {
          break; // The last rule has nothing to change; the data are refused, or served as is.
        }
        int day = random.nextBoolean() ? random.nextInt(1, 29) : -random.nextInt(1, 29);
        var weekday = random.nextInt(4) == 0 ? null : DayOfWeek.of(random.nextInt(1, 8));
        yearly.add(ZoneOffsetTransitionRule.of(Month.of(month), day, weekday,
            LocalTime.ofSecondOfDay(900 * random.nextInt(96)), false,
            TimeDefinition.values()[random.nextInt(3)], base, wall, next));
        wall = next;
        month += random.nextInt(1, 3);
      }
    }
    return ZoneRules.of(base, base, List.of(), changes, yearly);
  }

  /** A range of seconds with at most 8 changes, on the line of instants and on the local one. */
  static long[] range(SplittableRandom random, ZoneData data) {
    long width = span(random, 60, 100 * 365 * DAY);
    int kind = random.nextInt(16);
    if (kind == 0) {
      // Up to an end of a shape's range, or from one.
      long end = ENDS[random.nextInt(ENDS.length)];
      return random.nextBoolean() ? shortened(data, end - width, width, end)
          : shortened(data, -end, width, -end);
    }
    long middle;
    if (kind < 5 || data.size() == 0) {
      // Each size of number as likely as the next: drawn evenly, nearly all would be of years in
      // the millions, where only seconds fit.
      middle = span(random, DAY, FAR) * (random.nextBoolean() ? 1 : -1);
    } else {
      middle = data.atOf(random.nextInt(data.size()));
    }
    long least = Math.clamp(middle - random.nextLong(width + 1), -FAR, FAR - width);
    return shortened(data, least, width, middle);
  }

  /** The range, or a part of it that holds {@code middle} and at most 8 changes. */
  private static long[] shortened(ZoneData data, long least, long width, long middle) {
    while (data.changes(least, least + width) > 8 || data.localChanges(least, least + width) > 8) {
      width /= 2;
      least = Math.max(least, Math.min(middle, least + width));
    }
    return new long[] {least, least + width};
  }

  /** Values of the range: at its ends, close to a change, and anywhere. */
  static Lanes values(SplittableRandom random, ZoneData data, Shape shape, long[] range,
      boolean local, int length) {
    long from = range[0] * shape.perSecond;
    long to = range[1] * shape.perSecond + shape.perSecond - 1;
    long rank = local ? data.localRank(range[0]) : data.rank(range[0]);
    int changes =
        local ? data.localChanges(range[0], range[1]) : data.changes(range[0], range[1]);
    Lanes lanes = Lanes.empty(shape, length);
    for (int i = 0; i < length; i++) {
      long value = random.nextLong(from, to + 1);
      int kind = random.nextInt(8);
      if (kind == 0) {
        value = random.nextBoolean() ? from : to;
      } else if (kind < 5 && changes > 0) {
        long r = rank + random.nextInt(changes);
        long edge = !local ? data.atOf(r) : random.nextBoolean() ? data.loOf(r) : data.hiOf(r);
        value = edge * shape.perSecond + (random.nextBoolean() ? random.nextInt(-2, 3)
            : random.nextLong(-7200 * shape.perSecond, 7200 * shape.perSecond));
      }
      lanes.first()[i] = Math.clamp(value, from, to);
      lanes.second()[i] = second(random, shape);
    }
    return lanes;
  }

  static long second(SplittableRandom random, Shape shape) {
    return !shape.hasSecondWord() ? 0 : switch (random.nextInt(4)) {
      case 0 -> 0;
      case 1 -> shape.nanosPerUnit - 1;
      default -> random.nextLong(shape.nanosPerUnit);
    };
  }

  // ---------------------------------------------------------------------------------------------
  // The forms, each against java.time's rules

  /** One vector of a form: its lanes, where in the arrays it is, and the lanes wanted or null. */
  private interface Body {
    LongVector apply(LongVector x, int i, VectorMask<Long> live);
  }

  private void toLocal(SplittableRandom random, String name, ZoneRules rules, ZoneData data,
      Shape shape, long[] range) {
    Lanes in = values(random, data, shape, range, false, LANES);
    Function<Integer, Pair> expected = i -> {
      Pair p = in.pair(i);
      return Pair.of(LocalDateTime.ofEpochSecond(
          p.seconds(), (int) p.nanos(), rules.getOffset(p.instant())));
    };
    ZoneSteps steps =
        ZoneFixtures.zoneSteps(data, shape, range[0], range[1], random.nextBoolean() ? 8 : -1);
    String form = "toLocal, " + steps.count() + " steps, " + shape + ", " + name;
    check(random, form, in, null, expected, (x, i, live) -> switch (shape) {
      case SECONDS -> live == null ? VChrono.toLocal(x, steps) : VChrono.toLocal(x, steps, live);
      case MICROS -> live == null
          ? VChrono.toLocalMicros(x, steps) : VChrono.toLocalMicros(x, steps, live);
      case NANOS -> live == null
          ? VChrono.toLocalNanos(x, steps) : VChrono.toLocalNanos(x, steps, live);
    });
    arm(form + ", compares", in, expected, (x, i, live) ->
        x.add(ToLocal.maskedOffset(x, steps)));
    if (steps.noMaskExact()) {
      arm(form + ", signs", in, expected, (x, i, live) ->
          x.add(ToLocal.noMaskOffset(x, steps)));
    }
    scalar(form, in, expected, i -> switch (shape) {
      case SECONDS -> VChrono.toLocal(in.first()[i], data);
      case MICROS -> VChrono.toLocalMicros(in.first()[i], data);
      case NANOS -> VChrono.toLocalNanos(in.first()[i], data);
    });
    table(random, name, data, in, expected);
  }

  private void table(SplittableRandom random, String name, ZoneData data, Lanes in,
      Function<Integer, Pair> expected) {
    Shape shape = in.shape();
    boolean has = switch (shape) {
      case SECONDS -> ZoneTable.has(data);
      case MICROS -> ZoneTable.hasMicros(data);
      case NANOS -> ZoneTable.hasNanos(data);
    };
    if (!has) {
      return; // Two changes in one bucket: the made-up zones have some.
    }
    ZoneTable table = switch (shape) {
      case SECONDS -> ZoneTable.of(data);
      case MICROS -> ZoneTable.ofMicros(data);
      case NANOS -> ZoneTable.ofNanos(data);
    };
    for (long x : in.first()) {
      if (!table.covers(x, x)) {
        return;
      }
    }
    int[] ints = new int[2 * species.length()];
    long[] longs = new long[species.length()];
    String form = "toLocal, table, " + shape + ", " + name;
    check(random, form, in, null, expected, (x, i, live) -> switch (shape) {
      case SECONDS -> live == null
          ? VChrono.toLocal(x, table, ints) : VChrono.toLocal(x, table, ints, live);
      case MICROS -> live == null
          ? VChrono.toLocalMicros(x, table, ints) : VChrono.toLocalMicros(x, table, ints, live);
      case NANOS -> live == null
          ? VChrono.toLocalNanos(x, table, ints) : VChrono.toLocalNanos(x, table, ints, live);
    });
    arm(form + ", loads", in, expected, (x, i, live) ->
        x.add(TableLookup.scalarLoads(x, table, longs)));
  }

  private void toInstant(SplittableRandom random, String name, ZoneRules rules, ZoneData data,
      Shape shape, long[] range, Resolve rule) {
    Lanes in = values(random, data, shape, range, true, LANES);
    long[] kept = new long[LANES];
    for (int i = 0; i < LANES; i++) {
      List<ZoneOffset> valid = rules.getValidOffsets(in.pair(i).local());
      kept[i] = switch (random.nextInt(4)) {
        case 0 -> random.nextLong();
        case 1 -> offset(random).getTotalSeconds() * shape.perSecond;
        default -> valid.isEmpty() ? 0
            : valid.get(random.nextInt(valid.size())).getTotalSeconds() * shape.perSecond;
      };
    }
    Function<Integer, Pair> expected =
        i -> resolve(rules, in.pair(i), rule, shape.offset(kept[i]));
    LocalSteps steps = ZoneFixtures.localSteps(
        data, shape, rule, range[0], range[1], random.nextBoolean() ? 8 : -1);
    String form = "toInstant " + rule + ", " + steps.count() + " steps, " + shape + ", " + name;
    if (rule == Resolve.KEPT) {
      try {
        kept(random, form, in, expected, data, steps, kept);
      } catch (Mismatch e) {
        throw e.with("kept " + kept[e.lane]);
      }
      return;
    }
    Body second = rule != Resolve.GAP_END ? null : (x, i, live) -> {
      VectorMask<Long> gap = VChrono.insideGap(x, steps);
      return LongVector.fromArray(species, in.second(), i)
          .blend(0, live == null ? gap : gap.and(live));
    };
    check(random, form, in, second, expected,
        (x, i, live) -> ZoneFixtures.toInstant(x, steps, live));
    for (boolean noMask : arms(steps)) {
      Body inside = rule != Resolve.GAP_END ? null : (x, i, live) ->
          LongVector.fromArray(species, in.second(), i)
              .blend(0, ToInstant.insideGap(x, steps, noMask));
      vectors(form + (noMask ? ", signs" : ", compares"), in, inside, expected, (x, i, live) ->
          rule == Resolve.GAP_END ? ToInstant.gapEnd(x, steps, noMask)
              : ToInstant.earlier(x, steps, noMask), null);
    }
    scalar(form, in, expected, i -> switch (shape) {
      case SECONDS -> VChrono.toInstant(in.first()[i], data, rule);
      case MICROS -> VChrono.toInstantMicros(in.first()[i], data, rule);
      case NANOS -> VChrono.toInstantNanos(in.first()[i], data, rule);
    });
  }

  private void kept(SplittableRandom random, String form, Lanes in,
      Function<Integer, Pair> expected, ZoneData data, LocalSteps steps, long[] kept) {
    Shape shape = in.shape();
    check(random, form, in, null, expected, (x, i, live) -> {
      var k = LongVector.fromArray(species, kept, i);
      return switch (shape) {
        case SECONDS -> live == null ? VChrono.toInstantKept(x, k, steps)
            : VChrono.toInstantKept(x, k, steps, live);
        case MICROS -> live == null ? VChrono.toInstantKeptMicros(x, k, steps)
            : VChrono.toInstantKeptMicros(x, k, steps, live);
        case NANOS -> live == null ? VChrono.toInstantKeptNanos(x, k, steps)
            : VChrono.toInstantKeptNanos(x, k, steps, live);
      };
    });
    for (boolean noMask : arms(steps)) {
      arm(form + (noMask ? ", signs" : ", compares"), in, expected, (x, i, live) ->
          ToInstant.kept(x, LongVector.fromArray(species, kept, i), steps, noMask));
    }
    scalar(form, in, expected, i -> switch (shape) {
      case SECONDS -> VChrono.toInstantKept(in.first()[i], kept[i], data);
      case MICROS -> VChrono.toInstantKeptMicros(in.first()[i], kept[i], data);
      case NANOS -> VChrono.toInstantKeptNanos(in.first()[i], kept[i], data);
    });
  }

  /** The arm with compares, and the one with signs where the steps can run it. */
  private static boolean[] arms(LocalSteps steps) {
    return steps.noMaskExact ? new boolean[] {false, true} : new boolean[1];
  }

  /** {@link Oracle}'s definitions on rules that have no zone id. */
  static Pair resolve(ZoneRules rules, Pair value, Resolve rule, ZoneOffset kept) {
    LocalDateTime local = value.local();
    List<ZoneOffset> valid = rules.getValidOffsets(local);
    if (valid.isEmpty()) {
      ZoneOffsetTransition gap = rules.getTransition(local);
      return Pair.of(rule == Resolve.GAP_END ? gap.getInstant()
          : local.toInstant(gap.getOffsetBefore()));
    }
    return Pair.of(local.toInstant(switch (rule) {
      case EARLIER, GAP_END -> valid.getFirst();
      case LATER -> valid.getLast();
      case KEPT -> kept != null && valid.contains(kept) ? kept : valid.getFirst();
    }));
  }

  private void plusNanos(SplittableRandom random, Shape shape) {
    long most = shape == Shape.SECONDS ? Instant.MAX.getEpochSecond() / 2 : Long.MAX_VALUE / 2;
    Lanes in = Lanes.empty(shape, LANES);
    Lanes delta = Lanes.empty(shape, LANES);
    for (int i = 0; i < LANES; i++) {
      for (Lanes lanes : List.of(in, delta)) {
        long bound = span(random, 2, most);
        lanes.first()[i] = random.nextLong(-bound, bound);
        lanes.second()[i] = second(random, shape);
      }
    }
    try {
      check(random, "plusNanos, " + shape, in,
          (x, i, live) -> {
            var n = LongVector.fromArray(species, in.second(), i);
            var d = LongVector.fromArray(species, delta.second(), i);
            return PlusNanosTest.second(shape, n, d, live);
          },
          i -> Oracle.plusNanos(in.pair(i), delta.pair(i)),
          (x, i, live) -> PlusNanosTest.first(shape, x,
              LongVector.fromArray(species, in.second(), i),
              LongVector.fromArray(species, delta.first(), i),
              LongVector.fromArray(species, delta.second(), i), live));
    } catch (Mismatch e) {
      throw e.with("plus " + delta.first()[e.lane] + " " + delta.second()[e.lane]);
    }
  }

  /** Counts of any size, and those beside a whole second. */
  private void splitNanos(SplittableRandom random) {
    Lanes in = Lanes.empty(Shape.SECONDS, LANES);
    for (int i = 0; i < LANES; i++) {
      long count = random.nextLong() >> random.nextInt(64);
      in.first()[i] = random.nextBoolean() ? count
          : count / 1_000_000_000 * 1_000_000_000 + random.nextInt(-2, 3);
    }
    vectors("splitNanos", in, (x, i, live) -> VChrono.splitNanosNano(x, VChrono.splitNanos(x)),
        i -> Pair.of(Instant.ofEpochSecond(0, in.first()[i])),
        (x, i, live) -> VChrono.splitNanos(x), null);
  }

  /** Each field in each shape, on values of every size, for every lane and for some. */
  private void localFields(SplittableRandom random, LocalField[] fields) {
    for (Shape shape : Shape.values()) {
      long[] in = new long[LANES];
      boolean[] live = new boolean[LANES];
      for (int i = 0; i < LANES; i++) {
        long any = random.nextLong() >> random.nextInt(64);
        // A count of seconds past LocalDateTime's range has no field.
        in[i] = shape == Shape.SECONDS
            ? any % LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC) : any;
        live[i] = random.nextBoolean();
      }
      for (LocalField field : fields) {
        for (boolean masked : new boolean[] {false, true}) {
          long[] got = new long[LANES];
          for (int i = 0; i < LANES; i += species.length()) {
            VectorMask<Long> mask = masked ? VectorMask.fromArray(species, live, i) : null;
            field.run(shape, LongVector.fromArray(species, in, i), mask).intoArray(got, i);
          }
          tamper.accept(got);
          for (int i = 0; i < LANES; i++) {
            boolean isLive = !masked || live[i];
            long want = isLive ? field.of(shape, in[i]) : in[i];
            if (got[i] != want) {
              throw new Mismatch(field + (masked ? ", a mask" : "") + ", " + shape + ", lane "
                  + i % species.length() + ": input " + in[i] + " expected " + want + " got "
                  + got[i], i);
            }
          }
          lanes.add(LANES);
        }
      }
    }
  }

  /** Each unit in each shape, on values of every size, for every lane and for some. */
  private void truncated(SplittableRandom random) {
    ChronoUnit unit = Truncated.UNITS[random.nextInt(Truncated.UNITS.length)];
    for (Shape shape : Shape.values()) {
      Lanes in = Lanes.empty(shape, LANES);
      for (int i = 0; i < LANES; i++) {
        long any = random.nextLong() >> random.nextInt(64);
        // Past Instant's range there is no result, and below the first whole day of the longs a
        // long may not hold it.
        in.first()[i] = shape == Shape.SECONDS ? any % Instant.MAX.getEpochSecond()
            : Math.max(any, Long.MIN_VALUE + 86_400 * shape.perSecond);
        in.second()[i] = shape.hasSecondWord() ? second(random, shape) : 0;
      }
      check(random, "truncatedTo " + unit, in,
          // A body is given the first word, so the form of the second word loads its own.
          (x, i, live) -> Truncated.second(
              shape, LongVector.fromArray(species, in.second(), i), unit, live),
          i -> Pair.of(in.pair(i).instant().truncatedTo(unit)),
          (x, i, live) -> Truncated.first(shape, x, unit, live));
    }
  }

  /** The days and the months between two values of each shape, near each other or not. */
  private void calendarUntil(SplittableRandom random) {
    for (Shape shape : Shape.values()) {
      long[] in = new long[LANES];
      long[] end = new long[LANES];
      for (int i = 0; i < LANES; i++) {
        in[i] = CalendarSumsTest.any(random, shape) / 2;
        end[i] = random.nextBoolean() ? CalendarSumsTest.any(random, shape)
            : in[i] + random.nextLong(-100_000_000, 100_000_000) * shape.perSecond;
      }
      for (ChronoUnit unit : List.of(ChronoUnit.DAYS, ChronoUnit.MONTHS)) {
        long[] got = new long[LANES];
        for (int i = 0; i < LANES; i += species.length()) {
          CalendarUntilTest.run(unit, shape, LongVector.fromArray(species, in, i),
              LongVector.fromArray(species, end, i)).intoArray(got, i);
        }
        tamper.accept(got);
        for (int i = 0; i < LANES; i++) {
          long want = CalendarUntilTest.want(unit, shape, in[i], end[i]);
          if (got[i] != want) {
            throw new Mismatch(unit + " until, " + shape + ", lane " + i % species.length()
                + ": input " + in[i] + " to " + end[i] + " expected " + want + " got " + got[i], i);
          }
        }
        lanes.add(LANES);
      }
    }
  }

  /** The whole seconds or micros between values of both words, and the days and months by them. */
  private void untilOfBothWords(SplittableRandom random) {
    for (Shape shape : List.of(Shape.SECONDS, Shape.MICROS)) {
      boolean seconds = shape == Shape.SECONDS;
      long[] s = new long[LANES];
      long[] e = new long[LANES];
      long[] sn = new long[LANES];
      long[] en = new long[LANES];
      for (int i = 0; i < LANES; i++) {
        // Of half the range, so that a long holds each difference. Some are whole days.
        s[i] = CalendarSumsTest.any(random, shape) / 2;
        e[i] = random.nextBoolean() ? CalendarSumsTest.any(random, shape) / 2
            : s[i] + random.nextInt(-800, 800) * DAY * shape.perSecond;
        sn[i] = second(random, shape);
        en[i] = second(random, shape);
      }
      for (ChronoUnit unit : List.of(seconds ? ChronoUnit.SECONDS : ChronoUnit.MICROS,
          ChronoUnit.DAYS, ChronoUnit.MONTHS)) {
        long[] got = new long[LANES];
        for (int i = 0; i < LANES; i += species.length()) {
          var x = LongVector.fromArray(species, s, i);
          var y = LongVector.fromArray(species, e, i);
          var xn = LongVector.fromArray(species, sn, i);
          var yn = LongVector.fromArray(species, en, i);
          LongVector whole =
              seconds ? VChrono.secondsUntil(x, xn, y, yn) : VChrono.microsUntil(x, xn, y, yn);
          (unit == ChronoUnit.DAYS || unit == ChronoUnit.MONTHS
              ? CalendarUntilTest.run(unit, shape, x, x.add(whole)) : whole).intoArray(got, i);
        }
        tamper.accept(got);
        for (int i = 0; i < LANES; i++) {
          long want = shape.pair(s[i], sn[i]).local().until(shape.pair(e[i], en[i]).local(), unit);
          if (got[i] != want) {
            throw new Mismatch(unit + " until of both words, " + shape + ", lane "
                + i % species.length() + ": input " + s[i] + " " + sn[i] + " to " + e[i] + " "
                + en[i] + " expected " + want + " got " + got[i], i);
          }
        }
        lanes.add(LANES);
      }
    }
  }

  /** A calendar sum in each shape, with an amount for each lane and with one for a vector. */
  private void calendarSums(SplittableRandom random) {
    CalendarSum sum =
        CalendarSum.OF_VECTORS.get(random.nextInt(CalendarSum.OF_VECTORS.size()));
    for (Shape shape : Shape.values()) {
      long[] in = new long[LANES];
      long[] amount = new long[LANES];
      for (int i = 0; i < LANES; i++) {
        in[i] = CalendarSumsTest.any(random, shape);
        // To a value of the shape, so that the sum is one too.
        amount[i] = random.nextInt(8) == 0 ? random.nextInt(-50, 50)
            : sum.between(shape, in[i], CalendarSumsTest.any(random, shape));
      }
      calendarSum(sum, shape, in, amount, false);
      calendarSum(sum, shape, in, amount, true);
    }
  }

  private void calendarSum(
      CalendarSum sum, Shape shape, long[] in, long[] amount, boolean one) {
    long[] got = new long[LANES];
    for (int i = 0; i < LANES; i += species.length()) {
      var x = LongVector.fromArray(species, in, i);
      (one ? sum.run(shape, x, amount[i])
          : sum.run(shape, x, LongVector.fromArray(species, amount, i))).intoArray(got, i);
    }
    tamper.accept(got);
    for (int i = 0; i < LANES; i++) {
      long by = amount[one ? i - i % species.length() : i];
      Long want = sum.of(shape, in[i], by);
      // Null where the result is past the range, and then the lane is unspecified.
      if (want != null && got[i] != want) {
        throw new Mismatch(sum + (one ? ", one amount, " : ", ") + shape + ", lane "
            + i % species.length() + ": input " + in[i] + " by " + by + " expected " + want
            + " got " + got[i], i);
      }
    }
    lanes.add(LANES);
  }

  /** The forms of epoch milliseconds and microseconds, for every lane and for some. */
  private void epochCounts(SplittableRandom random) {
    for (boolean micros : new boolean[] {false, true}) {
      long perSecond = micros ? 1_000_000 : 1000;
      long last = Math.floorDiv(Long.MAX_VALUE, perSecond);
      long[] count = new long[LANES];
      long[] second = new long[LANES];
      long[] nano = new long[LANES];
      boolean[] live = new boolean[LANES];
      for (int i = 0; i < LANES; i++) {
        long any = random.nextLong() >> random.nextInt(64);
        count[i] = random.nextBoolean() ? any
            : any / perSecond * perSecond + random.nextInt(-2, 3);
        second[i] = random.nextBoolean() ? random.nextLong(-last, last)
            : (random.nextBoolean() ? last : -last) + random.nextInt(-2, 3);
        nano[i] = random.nextLong(1_000_000_000);
        live[i] = random.nextBoolean();
      }
      for (boolean masked : new boolean[] {false, true}) {
        long[] toSecond = new long[LANES];
        long[] toNano = new long[LANES];
        long[] joined = new long[LANES];
        for (int i = 0; i < LANES; i += species.length()) {
          VectorMask<Long> mask = masked ? VectorMask.fromArray(species, live, i) : null;
          LongVector x = LongVector.fromArray(species, count, i);
          LongVector s = LongVector.fromArray(species, second, i);
          LongVector n = LongVector.fromArray(species, nano, i);
          LongVector split = micros ? VChrono.splitMicros(x) : VChrono.splitMillis(x);
          if (masked) {
            (micros ? VChrono.splitMicros(x, mask) : VChrono.splitMillis(x, mask))
                .intoArray(toSecond, i);
            (micros ? VChrono.splitMicrosNano(x, split, mask)
                : VChrono.splitMillisNano(x, split, mask)).intoArray(toNano, i);
            (micros ? VChrono.joinMicros(s, n, mask) : VChrono.joinMillis(s, n, mask))
                .intoArray(joined, i);
          } else {
            split.intoArray(toSecond, i);
            (micros ? VChrono.splitMicrosNano(x, split) : VChrono.splitMillisNano(x, split))
                .intoArray(toNano, i);
            (micros ? VChrono.joinMicros(s, n) : VChrono.joinMillis(s, n)).intoArray(joined, i);
          }
        }
        tamper.accept(joined);
        for (int i = 0; i < LANES; i++) {
          boolean isLive = !masked || live[i];
          Instant instant = micros ? Instant.EPOCH.plus(count[i], ChronoUnit.MICROS)
              : Instant.ofEpochMilli(count[i]);
          // A lane holds the count modulo 2^64, also where java.time throws.
          long want = BigInteger.valueOf(second[i]).multiply(BigInteger.valueOf(perSecond))
              .add(BigInteger.valueOf(nano[i] / (1_000_000_000 / perSecond))).longValue();
          String what = (micros ? "epoch micros" : "epoch millis") + (masked ? ", a mask" : "")
              + ", lane " + i % species.length();
          if (toSecond[i] != (isLive ? instant.getEpochSecond() : count[i])
              || toNano[i] != (isLive ? instant.getNano() : count[i])) {
            throw new Mismatch(what + ": input " + count[i] + " got " + toSecond[i] + " s and "
                + toNano[i] + " ns", i);
          }
          if (joined[i] != (isLive ? want : second[i])) {
            throw new Mismatch(what + ": input " + second[i] + " s and " + nano[i]
                + " ns expected " + want + " got " + joined[i], i);
          }
        }
        lanes.add(LANES);
      }
    }
  }

  // ---------------------------------------------------------------------------------------------
  // The comparison

  /** The form for every lane, and for the lanes of a random mask. */
  private void check(SplittableRandom random, String form, Lanes in, Body second,
      Function<Integer, Pair> expected, Body first) {
    vectors(form, in, second, expected, first, null);
    boolean[] live = new boolean[LANES];
    long[] input = in.first().clone();
    for (int i = 0; i < LANES; i++) {
      live[i] = random.nextBoolean();
      if (!live[i]) {
        input[i] = random.nextLong(); // Such a lane may hold any long, and keeps it.
      }
    }
    vectors(form + ", a mask", new Lanes(in.shape(), input, in.second()), second, expected,
        first, live);
  }

  /** An arm alone, without the lanes of a gap's end, whose second word the public form gives. */
  private void arm(String form, Lanes in, Function<Integer, Pair> expected, Body first) {
    vectors(form, in, null, expected, first, null);
  }

  private void scalar(
      String form, Lanes in, Function<Integer, Pair> expected, Function<Integer, Long> result) {
    long[] first = new long[LANES];
    for (int i = 0; i < LANES; i++) {
      first[i] = result.apply(i);
    }
    hold(form + ", scalar", in, first, null, expected, null);
  }

  private void vectors(String form, Lanes in, Body second, Function<Integer, Pair> expected,
      Body first, boolean[] live) {
    long[] firsts = new long[LANES];
    long[] seconds = second == null ? null : new long[LANES];
    for (int i = 0; i < LANES; i += species.length()) {
      var x = LongVector.fromArray(species, in.first(), i);
      VectorMask<Long> mask = live == null ? null : VectorMask.fromArray(species, live, i);
      first.apply(x, i, mask).intoArray(firsts, i);
      if (second != null) {
        second.apply(x, i, mask).intoArray(seconds, i);
      }
    }
    hold(form, in, firsts, seconds, expected, live);
  }

  /** Throws at the first lane that differs; null second words are not looked at. */
  private void hold(String form, Lanes in, long[] firsts, long[] seconds,
      Function<Integer, Pair> expected, boolean[] live) {
    Shape shape = in.shape();
    tamper.accept(firsts);
    for (int i = 0; i < LANES; i++) {
      boolean isLive = live == null || live[i];
      long first = in.first()[i];
      long second = in.second()[i];
      if (isLive) {
        Pair p = expected.apply(i);
        first = shape.first(p);
        second = shape.second(p);
      }
      if (firsts[i] != first || seconds != null && seconds[i] != second) {
        throw new Mismatch(form + ", lane " + i % species.length() + (isLive ? "" : ", not live")
            + ": input " + in.first()[i] + " " + in.second()[i] + " expected " + first + " "
            + second + " got " + firsts[i] + (seconds == null ? "" : " " + seconds[i]), i);
      }
    }
    lanes.add(LANES);
  }
}

/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.math.BigInteger;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Year;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalField;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.ToIntFunction;
import java.util.function.LongSupplier;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

/**
 * The part of a case of {@link Fuzz} for the types over arrays: every public method, on random
 * lengths and bitmaps. A result is a new one, one used before, the receiver, or one that shares
 * arrays with an input. A row that is not valid holds any longs.
 *
 * <p>A JDK's zone goes through the methods that take a {@code ZoneId}, and the expected value is
 * what the {@code java.time} method of that name returns. Rules made up have no {@code ZoneId}, so
 * they go through the methods behind those, and the expected value is put together from {@code
 * ZoneRules} as the Javadoc of {@code java.time} says.
 *
 * <p>The night runs this with no JUnit on its class path, so nothing here may assert with it.
 */
final class FuzzArrays {

  private static final long SECOND = 1_000_000_000L;
  private static final long INSTANT_MIN = Instant.MIN.getEpochSecond();
  private static final long INSTANT_MAX = Instant.MAX.getEpochSecond();
  private static final long LOCAL_MIN = LocalDateTime.MIN.toEpochSecond(ZoneOffset.UTC);
  private static final long LOCAL_MAX = LocalDateTime.MAX.toEpochSecond(ZoneOffset.UTC);
  private static final long DAY_MIN = LocalDate.MIN.toEpochDay();
  private static final long DAY_MAX = LocalDate.MAX.toEpochDay();
  private static final int MOST_OFFSET = ZoneOffset.MAX.getTotalSeconds();

  /** The years that a table holds. */
  private static final long Y1900 = -2_208_988_800L;
  private static final long Y2100 = 4_102_444_800L;
  private static final long YEAR = 366 * Fuzz.DAY;

  /** The zone that a result has before the call, and the one that stands for rules made up. */
  private static final ZoneId OLD = ZoneOffset.MAX;
  private static final ZoneId NO_ID = ZoneOffset.MIN;

  private final SplittableRandom random;
  private final String name;
  private final ZoneRules rules;
  private final boolean served;
  /** What the ranges are drawn by; an entry that is not served answers nothing. */
  private final ZoneData data;
  /** Null for rules made up. */
  private final ZoneId zone;
  private final Consumer<long[]> tamper;
  /** What was checked, over all cases. */
  private final Map<String, LongAdder> counts;

  /** The rows of the method under test, and the bitmap of its first input. */
  private int length;
  private long[] valid;

  FuzzArrays(SplittableRandom random, String name, ZoneRules rules, ZoneData data,
      Consumer<long[]> tamper, Map<String, LongAdder> counts) {
    this.random = random;
    this.name = name;
    this.rules = rules;
    this.served = data.served();
    this.data = served ? data : ZoneData.build(ZoneOffset.UTC.getRules());
    this.zone = name.equals(Fuzz.MADE_UP) ? null : ZoneId.of(name);
    this.tamper = tamper;
    this.counts = counts;
  }

  /** The number of values that {@link #run} takes. */
  static final int METHODS = 10;

  /** Further values of {@link #run}, which a case takes after its other parts. */
  static final int TRUNCATED = METHODS;
  static final int DATES = METHODS + 1;
  static final int CALENDAR_SUMS = METHODS + 2;
  static final int UNTIL = METHODS + 3;

  void run(int method) {
    // The thread keeps its last zone. Another one first, so that what it leaves behind is a part of
    // the case, and the case alone shows it too.
    var sets = Inputs.sets();
    LocalDateTimeVector.ofInstant(InstantVector.wrap(new long[1], new long[1]),
        ZoneId.of(sets.get(random.nextInt(sets.size())).id()));
    length = switch (random.nextInt(4)) {
      case 0 -> random.nextInt(4);
      case 1 -> random.nextInt(4 * Long.SIZE / Long.BYTES + 1);
      case 2 -> 64 * random.nextInt(1, 3) + random.nextInt(-1, 2);
      default -> random.nextInt(200);
    };
    if (method == 8 && random.nextInt(4) == 0) {
      // ofLocal does a block of rows at a time, so some calls are to have more than one.
      length = ZoneInstants.BLOCK * random.nextInt(1, 3) + random.nextInt(-9, 10);
    }
    if (method == 4 && random.nextInt(4) == 0) {
      // So does ofInstant, with blocks of its own.
      length = ZoneOffsets.BLOCK * random.nextInt(1, 3) + random.nextInt(-9, 10);
    }
    valid = bitmap();
    switch (method) {
      case 0 -> instantOfEpochSecond();
      case 1 -> wraps();
      case 2 -> sums();
      case 3 -> localOfEpochSecond();
      case 4 -> ofInstant();
      case 5 -> atZone(false);
      case 6 -> atZone(true);
      case 7 -> toEpochSecond();
      case 8 -> ofLocal();
      case 9 -> epochCounts();
      case TRUNCATED -> truncated();
      case DATES -> dates();
      case CALENDAR_SUMS -> calendarSums();
      default -> until();
    }
  }

  /** Null, or a bitmap with any bits past the last row, and at times a long that no row needs. */
  private long[] bitmap() {
    if (random.nextInt(4) == 0) {
      return null;
    }
    long[] valid = new long[Rows.words(length) + (random.nextInt(4) == 0 ? 1 : 0)];
    int kind = random.nextInt(8);
    for (int i = 0; i < valid.length; i++) {
      valid[i] = kind == 0 ? 0 : kind < 3 ? -1
          : random.nextLong() | (kind < 5 ? random.nextLong() | random.nextLong() : 0);
    }
    return valid;
  }

  private long[] filled(long[] array) {
    Arrays.setAll(array, i -> junk());
    return array;
  }

  private long junk() {
    return random.nextBoolean() ? random.nextLong()
        : random.nextBoolean() ? Long.MIN_VALUE : Long.MAX_VALUE;
  }

  /** A word of each row: {@code usual}, in a third of the calls {@code rare} for some rows. */
  private long[] longs(long[] valid, LongSupplier usual, LongSupplier rare) {
    boolean rares = random.nextInt(3) == 0;
    long[] word = new long[length];
    for (int i = 0; i < length; i++) {
      word[i] = !Rows.isValid(valid, i) ? junk()
          : rares && random.nextInt(8) == 0 ? rare.getAsLong() : usual.getAsLong();
    }
    return word;
  }

  /** A field of the clock, up to {@code most}. */
  private long[] clock(int most) {
    return longs(valid, () -> random.nextInt(most + 1), () -> random.nextInt(4) > 0
        ? random.nextInt(most + 1) : random.nextBoolean() ? random.nextInt(-1, most + 2) : junk());
  }

  /** Each size of number as likely as the next. */
  private long signed(long most) {
    long bound = Fuzz.span(random, 2, most);
    return random.nextLong(-bound, bound);
  }

  private long nano() {
    return Fuzz.second(random, Shape.SECONDS);
  }

  /** Up to a long of nanoseconds from an end, and past it if {@code past}. */
  private long nearEnd(long min, long max, boolean past) {
    long inside = Fuzz.span(random, 1, 20 * SECOND) - 1;
    if (past && random.nextInt(4) == 0) {
      inside = -inside - 1;
    }
    return random.nextBoolean() ? min + inside : max - inside;
  }

  private long anyNanos() {
    return random.nextLong() >> random.nextInt(64);
  }

  /** A range for each form that finds an offset, and one about the ends of the two types. */
  private long[] range(boolean local) {
    long min = local ? LOCAL_MIN : INSTANT_MIN;
    long max = local ? LOCAL_MAX : INSTANT_MAX;
    int kind = random.nextInt(16);
    if (kind < 5) {
      return Fuzz.range(random, data);
    }
    long least;
    long greatest;
    if (kind < 9 && data.size() > 0) {
      // 8 changes, the most that the steps take, or 9.
      long first = random.nextInt(data.size());
      long last = first + random.nextInt(7, 9);
      if (data.block() == 0) {
        last = Math.min(last, data.size() - 1);
      }
      least = (local ? data.loOf(first) : data.atOf(first)) - 1 - random.nextLong(7 * Fuzz.DAY);
      greatest = (local ? data.hiOf(last) : data.atOf(last)) + random.nextLong(7 * Fuzz.DAY);
    } else if (kind < 12) {
      least = Y1900 + besideATable();
      greatest = Y2100 + besideATable();
    } else if (kind < 14) {
      least = -Math.abs(signed(LOCAL_MAX));
      greatest = signed(LOCAL_MAX / 2) + LOCAL_MAX / 2;
    } else {
      long[] ends = {LOCAL_MIN, LOCAL_MAX, min, max};
      long end = ends[random.nextInt(ends.length)];
      least = end - (random.nextBoolean() ? 0 : Fuzz.span(random, 1, 4 * YEAR));
      greatest = end + (random.nextBoolean() ? 0 : Fuzz.span(random, 1, 4 * YEAR));
    }
    return new long[] {Math.clamp(least, min, max), Math.clamp(greatest, min, max)};
  }

  private long besideATable() {
    return random.nextBoolean() ? random.nextInt(-2, 3) : random.nextLong(-40 * YEAR, 40 * YEAR);
  }

  /** The two words of instants, or of local times, that are valid where {@code valid} says. */
  private Lanes values(boolean local) {
    long[] range = range(local);
    Lanes lanes = Fuzz.values(random, data, Shape.SECONDS, range, local, length);
    if (length > 1 && random.nextInt(4) > 0) {
      lanes.first()[0] = range[0];
      lanes.first()[length - 1] = range[1];
    }
    List<ZoneOffsetTransition> changes = served ? List.of() : rules.getTransitions();
    for (int i = 0; i < length; i++) {
      if (!Rows.isValid(valid, i)) {
        lanes.first()[i] = junk();
        lanes.second()[i] = junk();
      } else if (!changes.isEmpty() && random.nextInt(4) == 0) {
        var change = random.nextBoolean() ? changes.get(random.nextInt(changes.size()))
            : yearly(changes.getLast());
        var side = random.nextBoolean() ? change.getDateTimeBefore() : change.getDateTimeAfter();
        lanes.first()[i] = random.nextInt(-2, 3)
            + (local ? side.toEpochSecond(ZoneOffset.UTC) : change.toEpochSecond());
      }
    }
    return lanes;
  }

  /** A change that the rules make in a year from that of the last stored one, or that one. */
  private ZoneOffsetTransition yearly(ZoneOffsetTransition last) {
    var yearly = rules.getTransitionRules();
    int later = random.nextBoolean() ? random.nextInt(3) : (int) Fuzz.span(random, 1, 10_000);
    return yearly.isEmpty() ? last : yearly.get(random.nextInt(yearly.size()))
        .createTransition(last.getDateTimeBefore().getYear() + later);
  }

  /** An object over arrays used before, whose bitmap is all 0 until {@code wrap} has checked it. */
  private <T> T old(Function<long[], T> wrap) {
    long[] own = new long[Rows.words(length) + (random.nextInt(4) == 0 ? 1 : 0)];
    T result = wrap.apply(own);
    filled(own);
    return result;
  }

  /** An array of an input, or one of its own that was used before. */
  private long[] sharedOrOld(long[] input) {
    return random.nextInt(3) == 0 ? input : filled(new long[input.length]);
  }

  private InstantVector instantResult(InstantVector receiver, long[] s, long[] n) {
    return switch (random.nextInt(3)) {
      case 0 -> receiver;
      case 1 -> new InstantVector(s.length);
      default -> old(v -> InstantVector.wrap(sharedOrOld(s), sharedOrOld(n), v));
    };
  }

  private LocalDateTimeVector localResult(long[] s, long[] n) {
    return switch (random.nextInt(3)) {
      case 0 -> null;
      case 1 -> new LocalDateTimeVector(s.length);
      default -> old(v -> LocalDateTimeVector.wrap(sharedOrOld(s), sharedOrOld(n), v));
    };
  }

  private LocalDateVector dateResult(long[] days) {
    return switch (random.nextInt(3)) {
      case 0 -> null;
      case 1 -> new LocalDateVector(days.length);
      default -> old(v -> LocalDateVector.wrap(sharedOrOld(days), v));
    };
  }

  private ZonedDateTimeVector zonedResult() {
    if (random.nextInt(3) == 0) {
      return null;
    }
    var result = new ZonedDateTimeVector(length);
    if (random.nextBoolean()) {
      // Such an object gets a zone and a bitmap from a call alone.
      InstantVector.wrap(new long[length], new long[length], new long[Rows.words(length)])
          .atZone(OLD, result);
      filled(result.validArray());
    }
    filled(result.secondArray());
    filled(result.nanoArray());
    filled(result.offsetArray());
    return result;
  }

  /** The words and the bitmap of an input, at times moved into the arrays of its result. */
  private long[][] input(Lanes in, ZonedDateTimeVector to) {
    if (to == null || random.nextBoolean()) {
      return new long[][] {in.first(), in.second(), valid};
    }
    System.arraycopy(in.first(), 0, to.secondArray(), 0, length);
    System.arraycopy(in.second(), 0, to.nanoArray(), 0, length);
    if (valid != null && to.validArray() != null) {
      System.arraycopy(valid, 0, to.validArray(), 0, to.validArray().length);
      valid = to.validArray();
    }
    return new long[][] {to.secondArray(), to.nanoArray(), valid};
  }

  /** Seconds, or days, of a type that ends at {@code min} and {@code max}; some are past them. */
  private long[] seconds(long min, long max) {
    return longs(valid, () -> signed(max / 2), () -> random.nextInt(4) > 0
        ? nearEnd(min, max, true) : random.nextBoolean() ? Long.MIN_VALUE : Long.MAX_VALUE);
  }

  /** The longs beside a nanosecond's range, one whose int is in it, or any. */
  private long badNano() {
    long[] beside = {-1, SECOND, (1L << 32) + nano(), junk()};
    return beside[random.nextInt(beside.length)];
  }

  private void instantOfEpochSecond() {
    long[] s = seconds(INSTANT_MIN, INSTANT_MAX);
    long[] n = longs(valid, this::anyNanos, this::junk);
    // An adjustment is another word than the nanosecond, so the two share no array.
    hold("InstantVector.ofEpochSecond", valid, null, instantResult(null, s, n.clone()),
        to -> valid == null
            ? to == null ? InstantVector.ofEpochSecond(s, n) : InstantVector.ofEpochSecond(s, n, to)
            : to == null ? InstantVector.ofEpochSecond(s, n, valid)
                : InstantVector.ofEpochSecond(s, n, valid, to),
        i -> words(Instant.ofEpochSecond(s[i], n[i])), s, n);
  }

  /** A count of milliseconds or microseconds to instants, and instants at the ends back. */
  private void epochCounts() {
    boolean micros = random.nextBoolean();
    long[] counts = longs(valid, this::anyNanos, this::junk);
    String of = micros ? "InstantVector.ofEpochMicros" : "InstantVector.ofEpochMilli";
    // A count is another word than a second, so the result shares no array with it.
    hold(of, valid, null, instantResult(null, counts.clone(), counts.clone()),
        to -> {
          if (micros) {
            return valid == null
                ? to == null ? InstantVector.ofEpochMicros(counts)
                    : InstantVector.ofEpochMicros(counts, to)
                : to == null ? InstantVector.ofEpochMicros(counts, valid)
                    : InstantVector.ofEpochMicros(counts, valid, to);
          }
          return valid == null
              ? to == null ? InstantVector.ofEpochMilli(counts)
                  : InstantVector.ofEpochMilli(counts, to)
              : to == null ? InstantVector.ofEpochMilli(counts, valid)
                  : InstantVector.ofEpochMilli(counts, valid, to);
        },
        i -> words(micros ? Instant.EPOCH.plus(counts[i], ChronoUnit.MICROS)
            : Instant.ofEpochMilli(counts[i])), counts);
    long perSecond = micros ? 1_000_000 : 1000;
    long[] ends = {Math.floorDiv(Long.MIN_VALUE, perSecond),
        Math.floorDiv(Long.MAX_VALUE, perSecond)};
    long[] s = longs(valid, () -> signed(ends[1]),
        () -> ends[random.nextInt(2)] + random.nextInt(-2, 3));
    long[] n = longs(valid, this::nano, this::nano);
    var in = InstantVector.wrap(s, n, valid);
    hold(micros ? "InstantVector.toEpochMicros" : "InstantVector.toEpochMilli", valid, null,
        random.nextBoolean() ? null : filled(new long[length]),
        to -> micros ? to == null ? in.toEpochMicros() : in.toEpochMicros(to)
            : to == null ? in.toEpochMilli() : in.toEpochMilli(to),
        i -> new long[] {micros ? exactMicros(s[i], n[i])
            : Instant.ofEpochSecond(s[i], n[i]).toEpochMilli()}, s, n);
  }

  /** Rounded down, by arithmetic that java.time has no method for at every instant. */
  private static long exactMicros(long second, long nano) {
    return BigInteger.valueOf(second).multiply(BigInteger.valueOf(1_000_000))
        .add(BigInteger.valueOf(nano / 1000)).longValueExact();
  }

  private void wraps() {
    long[] n = longs(valid, this::nano, this::badNano);
    long[] s = seconds(INSTANT_MIN, INSTANT_MAX);
    var instants = hold(true, "InstantVector.wrap", valid, null, (InstantVector) null,
        none -> valid == null ? InstantVector.wrap(s, n) : InstantVector.wrap(s, n, valid),
        i -> words(Instant.ofEpochSecond(s[i], nanoOfSecond(n[i]))), s, n);
    if (instants != null) {
      getter("InstantVector.getEpochSecond", s, instants.getEpochSecond(),
          instants.getEpochSecond(new long[length]));
      getter("InstantVector.getNano", n, instants.getNano(), instants.getNano(new long[length]));
    }
    long[] l = seconds(LOCAL_MIN, LOCAL_MAX);
    var locals = hold(true, "LocalDateTimeVector.wrap", valid, null, (LocalDateTimeVector) null,
        none -> valid == null
            ? LocalDateTimeVector.wrap(l, n) : LocalDateTimeVector.wrap(l, n, valid),
        i -> words(LocalDateTime.ofEpochSecond(l[i], nanoOfSecond(n[i]), ZoneOffset.UTC)), l, n);
    if (locals != null) {
      getter("LocalDateTimeVector.getNano", n, locals.getNano(), locals.getNano(new long[length]));
      field("getYear", l, locals.getYear(), locals.getYear(new long[length]),
          LocalDateTime::getYear);
      field("getMonthValue", l, locals.getMonthValue(), locals.getMonthValue(new long[length]),
          LocalDateTime::getMonthValue);
      field("getDayOfMonth", l, locals.getDayOfMonth(), locals.getDayOfMonth(new long[length]),
          LocalDateTime::getDayOfMonth);
      field("getDayOfYear", l, locals.getDayOfYear(), locals.getDayOfYear(new long[length]),
          LocalDateTime::getDayOfYear);
      field("get(DAY_OF_WEEK)", l, locals.get(ChronoField.DAY_OF_WEEK),
          locals.get(ChronoField.DAY_OF_WEEK, new long[length]),
          at -> at.get(ChronoField.DAY_OF_WEEK));
      field("get(QUARTER_OF_YEAR)", l, locals.get(IsoFields.QUARTER_OF_YEAR),
          locals.get(IsoFields.QUARTER_OF_YEAR, new long[length]),
          at -> at.get(IsoFields.QUARTER_OF_YEAR));
      field("get(WEEK_OF_WEEK_BASED_YEAR)", l, locals.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR),
          locals.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR, new long[length]),
          at -> at.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR));
      field("get(WEEK_BASED_YEAR)", l, locals.get(IsoFields.WEEK_BASED_YEAR),
          locals.get(IsoFields.WEEK_BASED_YEAR, new long[length]),
          at -> at.get(IsoFields.WEEK_BASED_YEAR));
      field("getHour", l, locals.getHour(), locals.getHour(new long[length]),
          LocalDateTime::getHour);
      field("getMinute", l, locals.getMinute(), locals.getMinute(new long[length]),
          LocalDateTime::getMinute);
      field("getSecond", l, locals.getSecond(), locals.getSecond(new long[length]),
          LocalDateTime::getSecond);
    }
  }

  /** Days and fields to dates, their fields and their midnights, and local times to dates. */
  private void dates() {
    long[] d = seconds(DAY_MIN, DAY_MAX);
    hold("LocalDateVector.ofEpochDay", valid, null, dateResult(d),
        to -> valid == null
            ? to == null ? LocalDateVector.ofEpochDay(d) : LocalDateVector.ofEpochDay(d, to)
            : to == null ? LocalDateVector.ofEpochDay(d, valid)
                : LocalDateVector.ofEpochDay(d, valid, to),
        i -> new long[] {LocalDate.ofEpochDay(d[i]).toEpochDay()}, d);
    var dates = hold(true, "LocalDateVector.wrap", valid, null, (LocalDateVector) null,
        none -> valid == null ? LocalDateVector.wrap(d) : LocalDateVector.wrap(d, valid),
        i -> new long[] {LocalDate.ofEpochDay(d[i]).toEpochDay()}, d);
    if (dates != null) {
      getter("LocalDateVector.toEpochDay", d,
          dates.toEpochDay(), dates.toEpochDay(new long[length]));
      dateField("getYear", d, dates.getYear(), dates.getYear(new long[length]),
          LocalDate::getYear);
      dateField("getMonthValue", d, dates.getMonthValue(), dates.getMonthValue(new long[length]),
          LocalDate::getMonthValue);
      dateField("getDayOfMonth", d, dates.getDayOfMonth(), dates.getDayOfMonth(new long[length]),
          LocalDate::getDayOfMonth);
      dateField("getDayOfYear", d, dates.getDayOfYear(), dates.getDayOfYear(new long[length]),
          LocalDate::getDayOfYear);
      dateField("lengthOfMonth", d, dates.lengthOfMonth(), dates.lengthOfMonth(new long[length]),
          LocalDate::lengthOfMonth);
      for (TemporalField field : new TemporalField[] {ChronoField.DAY_OF_WEEK,
          IsoFields.QUARTER_OF_YEAR, IsoFields.WEEK_OF_WEEK_BASED_YEAR, IsoFields.WEEK_BASED_YEAR,
          ChronoField.ALIGNED_WEEK_OF_YEAR}) {
        dateField("get(" + field + ")", d, dates.get(field), dates.get(field, new long[length]),
            date -> date.get(field));
      }
      hold("LocalDateVector.atStartOfDay", valid, null,
          localResult(new long[length], new long[length]),
          to -> to == null ? dates.atStartOfDay() : dates.atStartOfDay(to),
          i -> words(LocalDate.ofEpochDay(d[i]).atStartOfDay()), d);
    }
    long[] w = longs(valid, () -> random.nextInt() >> random.nextInt(32),
        () -> random.nextBoolean() ? Integer.MIN_VALUE : Integer.MAX_VALUE);
    int[] e = Arrays.stream(w).mapToInt(x -> (int) x).toArray();
    hold("LocalDateVector.ofEpochDay(int[])", valid, null,
        dateResult(w.clone()),
        to -> valid == null
            ? to == null ? LocalDateVector.ofEpochDay(e) : LocalDateVector.ofEpochDay(e, to)
            : to == null ? LocalDateVector.ofEpochDay(e, valid)
                : LocalDateVector.ofEpochDay(e, valid, to),
        i -> new long[] {LocalDate.ofEpochDay(e[i]).toEpochDay()}, w);
    // Days past the ends of an int too, for which the call throws.
    long[] p = longs(valid, () -> random.nextInt() >> random.nextInt(32),
        () -> random.nextBoolean() ? signed(DAY_MAX) : random.nextLong(-1, 2)
            + (random.nextBoolean() ? Integer.MIN_VALUE : Integer.MAX_VALUE));
    var wide = LocalDateVector.wrap(p, valid);
    int[] given = random.nextBoolean() ? null : new int[length];
    hold("LocalDateVector.toEpochDayInt", valid, null, (long[]) null,
        none -> Arrays.stream(given == null ? wide.toEpochDayInt() : wide.toEpochDayInt(given))
            .asLongStream().toArray(),
        i -> new long[] {Math.toIntExact(LocalDate.ofEpochDay(p[i]).toEpochDay())}, p);
    long[] y = longs(valid, () -> signed(Year.MAX_VALUE), () -> random.nextInt(4) == 0 ? junk()
        : (random.nextBoolean() ? 1 : -1) * (Year.MAX_VALUE + random.nextLong(-1, 2)));
    long[] m = longs(valid, () -> random.nextInt(1, 13), () -> random.nextInt(8) > 0
        ? random.nextInt(1, 13) : random.nextBoolean() ? random.nextInt(0, 14) : junk());
    long[] o = longs(valid, () -> random.nextInt(1, 29), () -> random.nextInt(8) > 0
        ? random.nextInt(28, 32) : random.nextBoolean() ? random.nextInt(0, 33) : junk());
    if (random.nextBoolean()) {
      // Dates alone, so that no row throws: every day of a month is then held to its value.
      for (int i = 0; i < length; i++) {
        if (Rows.isValid(valid, i)) {
          LocalDate one = LocalDate.ofEpochDay(signed(DAY_MAX));
          y[i] = one.getYear();
          m[i] = one.getMonthValue();
          o[i] = one.getDayOfMonth();
        }
      }
    }
    // A year is another word than a day, so the result shares no array with it.
    hold("LocalDateVector.of", valid, null, dateResult(new long[length]),
        to -> valid == null
            ? to == null ? LocalDateVector.of(y, m, o) : LocalDateVector.of(y, m, o, to)
            : to == null ? LocalDateVector.of(y, m, o, valid)
                : LocalDateVector.of(y, m, o, valid, to),
        i -> new long[] {LocalDateOfTest.date(y[i], m[i], o[i]).toEpochDay()}, y, m, o);
    long[] h = clock(23);
    long[] min = clock(59);
    long[] sec = clock(59);
    long[] nano = longs(valid, this::nano, this::badNano);
    hold("LocalDateTimeVector.of", valid, null,
        localResult(new long[length], new long[length]),
        to -> LocalDateTimeOfTest.of(new long[][] {y, m, o, h, min, sec, nano}, valid, to),
        i -> words(LocalDateTimeOfTest.local(y[i], m[i], o[i], h[i], min[i], sec[i], nano[i])),
        y, m, o, h, min, sec, nano);
    Lanes lanes = values(true);
    long[] s = lanes.first();
    long[] n = lanes.second();
    var locals = LocalDateTimeVector.wrap(s, n, valid);
    hold("LocalDateTimeVector.toLocalDate", valid, null, dateResult(new long[length]),
        to -> to == null ? locals.toLocalDate() : locals.toLocalDate(to),
        i -> new long[] {LocalDateTime.ofEpochSecond(s[i], (int) n[i], ZoneOffset.UTC)
            .toLocalDate().toEpochDay()}, s, n);
  }

  private void sums() {
    long[] s = longs(valid,
        () -> signed(INSTANT_MAX / 2), () -> nearEnd(INSTANT_MIN, INSTANT_MAX, false));
    long[] n = longs(valid, this::nano, this::nano);
    var in = InstantVector.wrap(s, n, valid);
    boolean nanos = random.nextBoolean();
    LongSupplier usual = nanos ? this::anyNanos : () -> signed(INSTANT_MAX / 2);
    String form = nanos ? "InstantVector.plusNanos" : "InstantVector.plusSeconds";
    long one = random.nextInt(8) == 0 ? junk() : usual.getAsLong();
    hold(form + " " + one, in.validArray(), null, instantResult(in, s, n),
        to -> nanos ? to == null ? in.plusNanos(one) : in.plusNanos(one, to)
            : to == null ? in.plusSeconds(one) : in.plusSeconds(one, to),
        i -> sum(s[i], n[i], one, nanos), s, n);
    // The receiver may now be the first sum.
    long[] b = bitmap();
    long[] d = longs(b, usual, this::junk);
    hold(form + " of an array", in.validArray(), b, instantResult(in, s, n),
        to -> {
          if (b == null) {
            return nanos ? to == null ? in.plusNanos(d) : in.plusNanos(d, to)
                : to == null ? in.plusSeconds(d) : in.plusSeconds(d, to);
          }
          return nanos ? to == null ? in.plusNanos(d, b) : in.plusNanos(d, b, to)
              : to == null ? in.plusSeconds(d, b) : in.plusSeconds(d, b, to);
        },
        i -> sum(s[i], n[i], d[i], nanos), s, n, d);
  }

  private void calendarSums() {
    CalendarSum sum = CalendarSum.values()[random.nextInt(CalendarSum.values().length)];
    long[] s = longs(valid,
        () -> signed(LOCAL_MAX / 2), () -> nearEnd(LOCAL_MIN, LOCAL_MAX, false));
    long[] n = longs(valid, this::nano, this::nano);
    var in = LocalDateTimeVector.wrap(s, n, valid);
    long most = LOCAL_MAX / 2 / sum.unit.getDuration().getSeconds() - 2;
    String form = "LocalDateTimeVector." + sum.method;
    long one = random.nextInt(8) == 0 ? junk() : signed(most);
    hold(form + " " + one, in.validArray(), null, localSumResult(in, s, n),
        to -> sum.run(in, one, null, to), i -> sum(sum, s[i], n[i], one), s, n);
    // The receiver may now be the first sum.
    long[] b = bitmap();
    long[] amount = longs(b, () -> signed(most), this::junk);
    hold(form + " of an array", in.validArray(), b, localSumResult(in, s, n),
        to -> sum.run(in, amount, b, to), i -> sum(sum, s[i], n[i], amount[i]), s, n, amount);
    dateSums(sum);
  }

  private void dateSums(CalendarSum sum) {
    String form = "LocalDateVector." + sum.method;
    long[] d = longs(valid, () -> signed(DAY_MAX / 2), () -> nearEnd(DAY_MIN, DAY_MAX, false));
    var in = LocalDateVector.wrap(d, valid);
    long most = DAY_MAX / 2 / sum.unit.getDuration().toDays() - 2;
    long one = random.nextInt(8) == 0 ? junk() : signed(most);
    hold(form + " " + one, in.validArray(), null, random.nextInt(4) == 0 ? in : dateResult(d),
        to -> sum.run(in, one, null, to), i -> dateSum(sum, d[i], one), d);
    // The receiver may now be the first sum.
    long[] b = bitmap();
    long[] amount = longs(b, () -> signed(most), this::junk);
    hold(form + " of an array", in.validArray(), b,
        random.nextInt(4) == 0 ? in : dateResult(d),
        to -> sum.run(in, amount, b, to), i -> dateSum(sum, d[i], amount[i]), d, amount);
  }

  private static long[] dateSum(CalendarSum sum, long day, long amount) {
    return new long[] {sum.of(LocalDate.ofEpochDay(day), amount).toEpochDay()};
  }

  private void until() {
    ChronoUnit unit = ChronoUnit.values()[random.nextInt(ChronoUnit.values().length)];
    long perSecond = CalendarUntil.perSecond(unit);
    long most = perSecond == 1 ? LOCAL_MAX : Long.MAX_VALUE / perSecond / 2 - 1;
    long[] b = bitmap();
    long[] s = longs(valid, () -> signed(most), () -> nearEnd(LOCAL_MIN, LOCAL_MAX, false));
    long[] e = longs(b, () -> signed(most), () -> nearEnd(LOCAL_MIN, LOCAL_MAX, false));
    long[] n = longs(valid, this::nano, this::nano);
    long[] m = longs(b, this::nano, this::nano);
    for (int i = 0; i < length; i++) {
      if (Rows.isValid(valid, i) && Rows.isValid(b, i) && random.nextBoolean()) {
        // Near the start, or the same but for the nanosecond.
        long near = s[i] + (random.nextInt(4) == 0 ? 0 : signed(100_000_000));
        e[i] = near < LOCAL_MIN || near > LOCAL_MAX ? s[i] : near;
      }
    }
    var in = LocalDateTimeVector.wrap(s, n, valid);
    var end = LocalDateTimeVector.wrap(e, m, b);
    long[][] results = {null, filled(new long[length]), s, n, e, m};
    hold("LocalDateTimeVector.until, " + unit, valid, b, results[random.nextInt(results.length)],
        to -> to == null ? in.until(end, unit) : in.until(end, unit, to),
        i -> new long[] {LocalDateTime.ofEpochSecond(s[i], (int) n[i], ZoneOffset.UTC)
            .until(LocalDateTime.ofEpochSecond(e[i], (int) m[i], ZoneOffset.UTC), unit)},
        s, n, e, m);
    dateUntil(unit, b);
  }

  private void dateUntil(ChronoUnit unit, long[] b) {
    long[] d = longs(valid, () -> signed(DAY_MAX), () -> nearEnd(DAY_MIN, DAY_MAX, false));
    long[] e = longs(b, () -> signed(DAY_MAX), () -> nearEnd(DAY_MIN, DAY_MAX, false));
    for (int i = 0; i < length; i++) {
      if (Rows.isValid(valid, i) && Rows.isValid(b, i) && random.nextBoolean()) {
        e[i] = Math.clamp(d[i] + signed(1000), DAY_MIN, DAY_MAX);
      }
    }
    var in = LocalDateVector.wrap(d, valid);
    var end = LocalDateVector.wrap(e, b);
    long[][] results = {null, filled(new long[length]), d, e};
    hold("LocalDateVector.until, " + unit, valid, b, results[random.nextInt(results.length)],
        to -> to == null ? in.until(end, unit) : in.until(end, unit, to),
        i -> new long[] {LocalDate.ofEpochDay(d[i]).until(LocalDate.ofEpochDay(e[i]), unit)},
        d, e);
  }

  private static long[] sum(CalendarSum sum, long second, long nano, long amount) {
    return words(sum.definition.of(
        LocalDateTime.ofEpochSecond(second, (int) nano, ZoneOffset.UTC), amount));
  }

  private LocalDateTimeVector localSumResult(LocalDateTimeVector receiver, long[] s, long[] n) {
    return random.nextInt(4) == 0 ? receiver : localResult(s, n);
  }

  private static long[] sum(long second, long nano, long delta, boolean nanos) {
    Instant instant = Instant.ofEpochSecond(second, nano);
    return words(nanos ? instant.plusNanos(delta) : instant.plusSeconds(delta));
  }

  /** Null for a call with an offset a row. */
  private ZoneOffset oneOffset() {
    return random.nextBoolean() ? null : Fuzz.offset(random);
  }

  /** The one offset for each row, or offsets of their own, some past 18 hours. */
  private long[] offsets(long[] valid, ZoneOffset one) {
    if (one != null) {
      return LongStream.generate(one::getTotalSeconds).limit(length).toArray();
    }
    return longs(valid, () -> Fuzz.offset(random).getTotalSeconds(),
        () -> random.nextBoolean() ? junk() : random.nextBoolean() ? 1L << 32
            : (MOST_OFFSET + 1L) * (random.nextBoolean() ? 1 : -1));
  }

  private void localOfEpochSecond() {
    long[] s = seconds(LOCAL_MIN, LOCAL_MAX);
    long[] n = longs(valid, this::nano, this::badNano);
    ZoneOffset one = oneOffset();
    long[] o = offsets(valid, one);
    hold("LocalDateTimeVector.ofEpochSecond at " + one, valid, null, localResult(s, n),
        to -> {
          if (one == null) {
            return valid == null
                ? to == null ? LocalDateTimeVector.ofEpochSecond(s, n, o)
                    : LocalDateTimeVector.ofEpochSecond(s, n, o, to)
                : to == null ? LocalDateTimeVector.ofEpochSecond(s, n, o, valid)
                    : LocalDateTimeVector.ofEpochSecond(s, n, o, valid, to);
          }
          return valid == null
              ? to == null ? LocalDateTimeVector.ofEpochSecond(s, n, one)
                  : LocalDateTimeVector.ofEpochSecond(s, n, one, to)
              : to == null ? LocalDateTimeVector.ofEpochSecond(s, n, one, valid)
                  : LocalDateTimeVector.ofEpochSecond(s, n, one, valid, to);
        },
        i -> words(LocalDateTime.ofEpochSecond(s[i], nanoOfSecond(n[i]), offset(o[i]))), s, n, o);
  }

  private void toEpochSecond() {
    Lanes lanes = values(true);
    long[] s = lanes.first();
    long[] n = lanes.second();
    var in = LocalDateTimeVector.wrap(s, n, valid);
    ZoneOffset one = oneOffset();
    long[] b = one == null ? bitmap() : null;
    long[] o = offsets(b, one);
    hold("LocalDateTimeVector.toEpochSecond at " + one, valid, b,
        random.nextBoolean() ? null : filled(new long[length]),
        to -> one != null ? to == null ? in.toEpochSecond(one) : in.toEpochSecond(one, to)
            : to == null && b == null ? in.toEpochSecond(o)
                : in.toEpochSecond(o, b, to == null ? new long[length] : to),
        i -> new long[] {LocalDateTime.ofEpochSecond(s[i], (int) n[i], ZoneOffset.UTC)
            .toEpochSecond(offset(o[i]))}, s, n, o);
  }

  private void truncated() {
    ChronoUnit unit = Truncated.UNITS[random.nextInt(Truncated.UNITS.length)];
    Lanes lanes = values(false);
    long[] s = lanes.first();
    long[] n = lanes.second();
    var in = InstantVector.wrap(s, n, valid);
    hold("InstantVector.truncatedTo " + unit, valid, null, instantResult(in, s, n),
        to -> to == null ? in.truncatedTo(unit) : in.truncatedTo(unit, to),
        i -> words(Instant.ofEpochSecond(s[i], n[i]).truncatedTo(unit)), s, n);
    Lanes times = values(true);
    long[] ls = times.first();
    long[] ln = times.second();
    var locals = LocalDateTimeVector.wrap(ls, ln, valid);
    hold("LocalDateTimeVector.truncatedTo " + unit, valid, null, localResult(ls, ln),
        to -> to == null ? locals.truncatedTo(unit) : locals.truncatedTo(unit, to),
        i -> words(LocalDateTime.ofEpochSecond(ls[i], (int) ln[i], ZoneOffset.UTC)
            .truncatedTo(unit)), ls, ln);
    zonedTruncated(unit);
  }

  private void zonedTruncated(ChronoUnit unit) {
    Lanes lanes = values(false);
    var instants = InstantVector.wrap(lanes.first(), lanes.second(), valid);
    ZonedDateTimeVector in;
    try {
      in = zone == null ? new ZonedDateTimeVector(length).set(instants, NO_ID, rules)
          : instants.atZone(zone);
    } catch (DateTimeException e) {
      return; // A local time past an end, which atZone's part holds to java.time's.
    }
    long[] s = in.secondArray();
    long[] n = in.nanoArray();
    long[] o = in.offsetArray();
    IntFunction<long[]> expected = i -> {
      Instant instant = Instant.ofEpochSecond(s[i], n[i]);
      return zone != null ? words(instant.atZone(zone).truncatedTo(unit))
          : ofLocal(local(instant).truncatedTo(unit), rules.getOffset(instant));
    };
    // A call that throws here, which only one at an end of the local times does, has written the
    // local seconds into its result by then, so such a call is given no result to look at.
    ZonedDateTimeVector to = throwsForARow(expected) ? null
        : random.nextInt(3) == 0 ? in : zonedResult();
    var got = hold("ZonedDateTimeVector.truncatedTo " + unit + ", " + name, in.validArray(), null,
        to,
        r -> {
          if (zone == null) {
            return in.truncatedTo(
                unit, rules, r == null ? new ZonedDateTimeVector(length) : r);
          }
          return r == null ? in.truncatedTo(unit) : in.truncatedTo(unit, r);
        },
        expected, s, n, o);
    if (got != null) {
      zoneOf(got);
    }
  }

  private boolean throwsForARow(IntFunction<long[]> expected) {
    for (int i = 0; i < length; i++) {
      if (Rows.isValid(valid, i)) {
        try {
          expected.apply(i);
        } catch (DateTimeException e) {
          return true;
        }
      }
    }
    return false;
  }

  private void ofInstant() {
    Lanes lanes = values(false);
    long[] s = lanes.first();
    long[] n = lanes.second();
    if (random.nextBoolean()) {
      nearWithFar(s);
    }
    var in = InstantVector.wrap(s, n, valid);
    var got = hold("LocalDateTimeVector.ofInstant, " + name, valid, null,
        localResult(s, n),
        to -> zone == null ? LocalDateTimeVector.ofInstant(
                in, rules, to == null ? new LocalDateTimeVector(length) : to)
            : to == null ? LocalDateTimeVector.ofInstant(in, zone)
                : LocalDateTimeVector.ofInstant(in, zone, to),
        i -> words(local(Instant.ofEpochSecond(s[i], n[i]))), s, n);
    if (got != null) {
      count("", Rows.workspace().offsets.form());
    }
  }

  /**
   * Makes the valid rows of {@code second} values of a range in the table's years, but for some
   * outside them, of any share of the rows, or at times all of them, so that a block has none
   * inside.
   */
  private void nearWithFar(long[] second) {
    long span = Fuzz.span(random, 1, Y2100 - Y1900);
    long least = Y1900 + random.nextLong(Y2100 - Y1900 - span + 1);
    int share = 1 << random.nextInt(4);
    boolean most = share > 1 && random.nextInt(4) == 0;
    boolean all = random.nextInt(8) == 0;
    for (int i = 0; i < length; i++) {
      if (!Rows.isValid(valid, i)) {
        continue;
      }
      boolean far = all || (random.nextInt(8 * share) == 0) != most;
      second[i] = far ? farSecond() : least + random.nextLong(span);
    }
  }

  /** A value outside the table's years, beside them or a long way off. */
  private long farSecond() {
    long beside = random.nextInt(-2, 3);
    return switch (random.nextInt(4)) {
      case 0 -> Y1900 - 1 - Math.abs(beside);
      case 1 -> Y2100 + Math.abs(beside);
      case 2 -> Y2100 + Fuzz.span(random, 1, 8000 * YEAR);
      default -> Y1900 - Fuzz.span(random, 1, 8000 * YEAR);
    };
  }

  /** Local times, at times of the table's years and outside them. */
  private Lanes localValues() {
    Lanes lanes = values(true);
    if (random.nextInt(4) == 0) {
      nearWithFar(lanes.first());
    }
    return lanes;
  }

  private void atZone(boolean local) {
    ZonedDateTimeVector to = zonedResult();
    long[][] from = input(local ? localValues() : values(false), to);
    long[] s = from[0];
    long[] n = from[1];
    var instants = local ? null : InstantVector.wrap(s, n, from[2]);
    var locals = local ? LocalDateTimeVector.wrap(s, n, from[2]) : null;
    var got = hold((local ? "LocalDateTimeVector" : "InstantVector") + ".atZone, " + name,
        from[2], null, to,
        r -> {
          if (zone == null) {
            var made = r == null ? new ZonedDateTimeVector(length) : r;
            return local ? made.set(locals, NO_ID, rules) : made.set(instants, NO_ID, rules);
          }
          return local ? r == null ? locals.atZone(zone) : locals.atZone(zone, r)
              : r == null ? instants.atZone(zone) : instants.atZone(zone, r);
        },
        i -> local ? atZone(LocalDateTime.ofEpochSecond(s[i], (int) n[i], ZoneOffset.UTC))
            : atZone(Instant.ofEpochSecond(s[i], n[i])), s, n);
    if (got != null) {
      var w = Rows.workspace();
      count("", local ? w.instants.form() : w.offsets.form());
      convert(got);
    }
  }

  private void ofLocal() {
    ZonedDateTimeVector to = zonedResult();
    long[][] from = input(localValues(), to);
    long[] s = from[0];
    long[] n = from[1];
    long[] p = preferred(s, n, to);
    var in = LocalDateTimeVector.wrap(s, n, from[2]);
    boolean none = p == null;
    var got = hold("ZonedDateTimeVector.ofLocal" + (none ? " with no offsets, " : ", ") + name,
        from[2], null, to,
        r -> zone == null
            ? (r == null ? new ZonedDateTimeVector(length) : r).set(in, NO_ID, rules, p)
            : r == null ? ZonedDateTimeVector.ofLocal(in, zone, p)
                : ZonedDateTimeVector.ofLocal(in, zone, p, r),
        i -> ofLocal(LocalDateTime.ofEpochSecond(s[i], (int) n[i], ZoneOffset.UTC),
            none ? null : offset(p[i])),
        none ? new long[][] {s, n} : new long[][] {s, n, p});
    if (got != null) {
      count("ofLocal ", Rows.workspace().instants.form());
      convert(got);
    }
  }

  /** Null, or offsets for local times, at times in the array of the result. */
  private long[] preferred(long[] s, long[] n, ZonedDateTimeVector to) {
    if (random.nextInt(8) == 0) {
      return null;
    }
    // In an overlap nearly all of these are neither of the two.
    long[] p = offsets(valid, null);
    for (int i = 0; i < length; i++) {
      if (Rows.isValid(valid, i) && random.nextInt(4) > 0) {
        LocalDateTime local = LocalDateTime.ofEpochSecond(s[i], (int) n[i], ZoneOffset.UTC);
        ZoneOffsetTransition change;
        try {
          change = rules.getTransition(local);
        } catch (DateTimeException e) {
          continue; // The call is to throw this too.
        }
        // One of the two offsets of a gap or an overlap, and at times a second from it.
        ZoneOffset side = change == null ? rules.getOffset(local)
            : random.nextBoolean() ? change.getOffsetBefore() : change.getOffsetAfter();
        p[i] = side.getTotalSeconds() + (random.nextInt(8) == 0 ? random.nextInt(-1, 2) : 0);
      }
    }
    if (to == null || random.nextBoolean()) {
      return p;
    }
    System.arraycopy(p, 0, to.offsetArray(), 0, length);
    return to.offsetArray();
  }

  private void count(String what, long n) {
    counts.computeIfAbsent(what, w -> new LongAdder()).add(n);
  }

  /** Counts the form of a call; one with no valid row took none. */
  private void count(String call, ZoneOffsets.Form form) {
    if (IntStream.range(0, length).anyMatch(i -> Rows.isValid(valid, i))) {
      count(call + form.name(), 1);
    }
  }

  private long[] atZone(Instant instant) {
    return zone != null ? words(instant.atZone(zone))
        : words(local(instant), rules.getOffset(instant));
  }

  private LocalDateTime local(Instant instant) {
    return zone != null ? LocalDateTime.ofInstant(instant, zone) : LocalDateTime.ofEpochSecond(
        instant.getEpochSecond(), instant.getNano(), rules.getOffset(instant));
  }

  private long[] atZone(LocalDateTime local) {
    if (zone != null) {
      return words(local.atZone(zone));
    }
    ZoneOffsetTransition change = rules.getTransition(local);
    return change != null && change.isGap()
        ? words(local.plusSeconds(change.getDuration().getSeconds()), change.getOffsetAfter())
        : words(local, rules.getOffset(local));
  }

  private long[] ofLocal(LocalDateTime local, ZoneOffset preferred) {
    if (zone != null) {
      return words(ZonedDateTime.ofLocal(local, zone, preferred));
    }
    // No offset is valid in a gap.
    return preferred != null && rules.isValidOffset(local, preferred)
        ? words(local, preferred) : atZone(local);
  }

  private long[] atOverlap(boolean later, long s, long n, ZoneOffset held) {
    if (zone != null) {
      ZonedDateTime at = Instant.ofEpochSecond(s, n).atZone(zone);
      return words(later ? at.withLaterOffsetAtOverlap() : at.withEarlierOffsetAtOverlap());
    }
    LocalDateTime local = LocalDateTime.ofEpochSecond(s, (int) n, held);
    ZoneOffsetTransition change = rules.getTransition(local);
    // A gap may have moved the local time into another gap. OffsetAtOverlapTest.asJavaTime shows
    // what java.time does there.
    return change == null || change.isGap() && !later ? words(local, held)
        : words(local, later ? change.getOffsetAfter() : change.getOffsetBefore());
  }

  /** What a result of the zone gives, once its rows are known to be right. */
  private void convert(ZonedDateTimeVector in) {
    zoneOf(in);
    long[] s = in.secondArray();
    long[] n = in.nanoArray();
    long[] o = in.offsetArray();
    // The rows as they are now, since the calls below may write into the arrays of the receiver.
    long[][] rows = copies(s, n, o);
    getter("ZonedDateTimeVector.toEpochSecond", s,
        in.toEpochSecond(), in.toEpochSecond(new long[length]));
    getter("ZonedDateTimeVector.getNano", n, in.getNano(), in.getNano(new long[length]));
    getter("ZonedDateTimeVector.getOffset", o, in.getOffset(), in.getOffset(new long[length]));
    hold("ZonedDateTimeVector.toInstant, " + name, in.validArray(), null,
        instantResult(null, s, n), to -> to == null ? in.toInstant() : in.toInstant(to),
        i -> words(Instant.ofEpochSecond(s[i], n[i])), s, n);
    // From one of the offsets to the other: the rows of atZone(local) all have the earlier.
    boolean later = random.nextBoolean();
    var first = atOverlap(in, later);
    if (first != null) {
      atOverlap(first, !later);
    }
    // The last, since the result may be in the arrays of the receiver.
    hold("ZonedDateTimeVector.toLocalDateTime, " + name, in.validArray(), null,
        localResult(s, n), to -> to == null ? in.toLocalDateTime() : in.toLocalDateTime(to),
        i -> words(LocalDateTime.ofEpochSecond(s[i], (int) n[i], offset(o[i]))), s, n, o);
    // The fields after toLocalDateTime, which shares their sum, so that a fault there names it.
    System.arraycopy(rows[0], 0, s, 0, length);
    System.arraycopy(rows[1], 0, n, 0, length);
    System.arraycopy(rows[2], 0, o, 0, length);
    zonedFields(in);
  }

  /** Into a new result, one used before, or the receiver, whose rows are right after it too. */
  private ZonedDateTimeVector atOverlap(ZonedDateTimeVector in, boolean later) {
    long[] s = in.secondArray();
    long[] n = in.nanoArray();
    long[] o = in.offsetArray();
    var got = hold("ZonedDateTimeVector.with" + (later ? "Later" : "Earlier")
            + "OffsetAtOverlap, " + name,
        in.validArray(), null, random.nextInt(3) == 0 ? in : zonedResult(),
        r -> {
          if (zone == null) {
            return in.atOverlap(later ? Resolve.LATER : Resolve.EARLIER, rules,
                r == null ? new ZonedDateTimeVector(length) : r);
          }
          return later
              ? r == null ? in.withLaterOffsetAtOverlap() : in.withLaterOffsetAtOverlap(r)
              : r == null ? in.withEarlierOffsetAtOverlap() : in.withEarlierOffsetAtOverlap(r);
        },
        i -> atOverlap(later, s[i], n[i], offset(o[i])), s, n, o);
    if (got != null) {
      zoneOf(got);
      count("atOverlap ", Rows.workspace().instants.form());
    }
    return got;
  }

  private void zoneOf(ZonedDateTimeVector got) {
    ZoneId want = zone == null ? NO_ID : zone;
    if (!want.equals(got.getZone())) {
      throw new Fuzz.Mismatch("ZonedDateTimeVector.getZone, " + name + ": expected " + want
          + " got " + got.getZone(), 0);
    }
  }

  private static long[] words(Instant instant) {
    return new long[] {instant.getEpochSecond(), instant.getNano()};
  }

  private static long[] words(LocalDateTime local) {
    return new long[] {local.toEpochSecond(ZoneOffset.UTC), local.getNano()};
  }

  private static long[] words(LocalDateTime local, ZoneOffset offset) {
    return new long[] {local.toEpochSecond(offset), local.getNano(), offset.getTotalSeconds()};
  }

  private static long[] words(ZonedDateTime zoned) {
    return words(zoned.toLocalDateTime(), zoned.getOffset());
  }

  private static int nanoOfSecond(long nano) {
    return ChronoField.NANO_OF_SECOND.checkValidIntValue(nano);
  }

  /** {@code java.time} takes an int. Any past the range is refused, as the long is to be. */
  private static ZoneOffset offset(long seconds) {
    return ZoneOffset.ofTotalSeconds(Math.clamp(seconds, -MOST_OFFSET - 1, MOST_OFFSET + 1));
  }

  /** The bitmap of an object, which a plain array has not, and the arrays of its words. */
  private static long[][] arrays(Object of) {
    return switch (of) {
      case InstantVector v -> new long[][] {v.validArray(), v.secondArray(), v.nanoArray()};
      case LocalDateTimeVector v -> new long[][] {v.validArray(), v.secondArray(), v.nanoArray()};
      case ZonedDateTimeVector v ->
          new long[][] {v.validArray(), v.secondArray(), v.nanoArray(), v.offsetArray()};
      case LocalDateVector v -> new long[][] {v.validArray(), v.epochDayArray()};
      case long[] word -> new long[][] {null, word};
      default -> throw new IllegalArgumentException(of.getClass().getName());
    };
  }

  private static long[][] copies(long[]... arrays) {
    return Arrays.stream(arrays).map(a -> a == null ? null : a.clone()).toArray(long[][]::new);
  }

  /** A field of each valid row, by both forms; a row that is not valid may hold anything. */
  private void field(String name, long[] second, long[] made, long[] given,
      ToIntFunction<LocalDateTime> definition) {
    for (int i = 0; i < second.length; i++) {
      if (Rows.isValid(valid, i)) {
        long want = definition.applyAsInt(
            LocalDateTime.ofEpochSecond(second[i], 0, ZoneOffset.UTC));
        if (made[i] != want || given[i] != want) {
          throw new Fuzz.Mismatch("LocalDateTimeVector." + name + ", row " + i + ": " + second[i]
              + " s expected " + want + " got " + made[i] + " and " + given[i], 0);
        }
      }
    }
  }

  /** As {@link #field}, of dates. */
  private void dateField(String name, long[] day, long[] made, long[] given,
      ToIntFunction<LocalDate> definition) {
    for (int i = 0; i < day.length; i++) {
      if (Rows.isValid(valid, i)) {
        long want = definition.applyAsInt(LocalDate.ofEpochDay(day[i]));
        if (made[i] != want || given[i] != want) {
          throw new Fuzz.Mismatch("LocalDateVector." + name + ", row " + i + ": epoch day "
              + day[i] + " expected " + want + " got " + made[i] + " and " + given[i], 0);
        }
      }
    }
  }

  /** Each field of each valid row is that of the local time, second plus offset. */
  private void zonedFields(ZonedDateTimeVector in) {
    zonedField("getYear", in, in.getYear(), in.getYear(new long[length]),
        LocalDateTime::getYear);
    zonedField("getMonthValue", in, in.getMonthValue(), in.getMonthValue(new long[length]),
        LocalDateTime::getMonthValue);
    zonedField("getDayOfMonth", in, in.getDayOfMonth(), in.getDayOfMonth(new long[length]),
        LocalDateTime::getDayOfMonth);
    zonedField("getDayOfYear", in, in.getDayOfYear(), in.getDayOfYear(new long[length]),
        LocalDateTime::getDayOfYear);
    zonedField("getHour", in, in.getHour(), in.getHour(new long[length]), LocalDateTime::getHour);
    zonedField("getMinute", in, in.getMinute(), in.getMinute(new long[length]),
        LocalDateTime::getMinute);
    zonedField("getSecond", in, in.getSecond(), in.getSecond(new long[length]),
        LocalDateTime::getSecond);
    for (TemporalField field : new TemporalField[] {ChronoField.DAY_OF_WEEK,
        IsoFields.QUARTER_OF_YEAR, IsoFields.WEEK_OF_WEEK_BASED_YEAR, IsoFields.WEEK_BASED_YEAR}) {
      zonedField("get(" + field + ")", in, in.get(field), in.get(field, new long[length]),
          at -> at.get(field));
    }
    // A field that is asked of java.time a row at a time, which needs a zone of the JDK.
    if (zone != null) {
      var field = ChronoField.ALIGNED_WEEK_OF_YEAR;
      zonedField("get(" + field + ")", in, in.get(field), in.get(field, new long[length]),
          at -> at.get(field));
    }
  }

  private void zonedField(String name, ZonedDateTimeVector in, long[] made, long[] given,
      ToIntFunction<LocalDateTime> definition) {
    long[] second = in.secondArray();
    long[] offset = in.offsetArray();
    for (int i = 0; i < length; i++) {
      if (Rows.isValid(in.validArray(), i)) {
        long local = second[i] + offset[i];
        long want = definition.applyAsInt(LocalDateTime.ofEpochSecond(local, 0, ZoneOffset.UTC));
        if (made[i] != want || given[i] != want) {
          throw new Fuzz.Mismatch("ZonedDateTimeVector." + name + ", " + this.name + ", row " + i
              + ": " + local + " s local, expected " + want + " got " + made[i] + " and "
              + given[i], 0);
        }
      }
    }
  }

  private static void getter(String form, long[] word, long[] made, long[] given) {
    if (made == word || !Arrays.equals(word, made) || !Arrays.equals(word, given)) {
      throw new Fuzz.Mismatch(form + ": not a copy of the word", 0);
    }
  }

  private <T> T hold(String form, long[] a, long[] b, T to, UnaryOperator<T> call,
      IntFunction<long[]> scalar, long[]... inputs) {
    return hold(false, form, a, b, to, call, scalar, inputs);
  }

  /**
   * Makes a call and holds it to {@code java.time}'s on each row that both bitmaps have: to the
   * exception of the first row that throws, with nothing written, or to the words of every row. The
   * inputs stay as they are, but for an array that {@code to} had before the call: a result takes
   * no other array of an input.
   *
   * @param wraps whether the result is to be over the inputs themselves, as {@code wrap}'s is
   * @param to the result to write into, or null
   * @param scalar the words that {@code java.time} gives a row
   * @param inputs the arrays that the call reads, without the bitmaps
   * @return the result, or null if the call was to throw and did
   */
  private <T> T hold(boolean wraps, String form, long[] a, long[] b, T to, UnaryOperator<T> call,
      IntFunction<long[]> scalar, long[]... inputs) {
    // All of java.time's answers first, since the call may write over its inputs.
    var want = new long[length][];
    RuntimeException refusal = null;
    int at = 0;
    for (int i = 0; i < length && refusal == null; i++) {
      if (Rows.isValid(a, i) && Rows.isValid(b, i)) {
        try {
          want[i] = scalar.apply(i);
        } catch (DateTimeException | ArithmeticException e) {
          refusal = e;
          at = i;
        }
      }
    }
    long[][] before = copies(inputs);
    long[][] bitmaps = copies(a, b);
    long[][] own = to == null ? new long[0][] : arrays(to);
    long[][] old = copies(own);
    T got = null;
    RuntimeException thrown = null;
    try {
      got = call.apply(to);
    } catch (RuntimeException e) {
      thrown = e;
    }
    form += ", " + length + " rows";
    if (refusal != null) {
      if (thrown == null || thrown.getClass() != refusal.getClass()
          || !String.valueOf(thrown.getMessage()).startsWith("row " + at + ", ")) {
        throw wrong(form, at, before, refusal, thrown == null ? "no exception" : thrown);
      }
      if (to != null && !Arrays.deepEquals(old, arrays(to))) {
        throw wrong(form, at, before, refusal, "it, but the result was written to");
      }
      unchanged(form, before, inputs);
      unchanged(form, bitmaps, new long[][] {a, b});
      count("calls that threw", 1);
      return null;
    }
    if (thrown != null) {
      throw new Fuzz.Mismatch(
          form + ": expected no exception got " + thrown + " at " + Fuzz.frames(thrown), 0);
    }
    if (to != null && got != to) {
      throw new Fuzz.Mismatch(form + ": the result is not the one that was given", 0);
    }
    long[][] words = arrays(got);
    if (wraps ? words[0] != a
            || IntStream.range(0, inputs.length).anyMatch(k -> words[k + 1] != inputs[k])
        : Arrays.stream(words).anyMatch(w -> w != null && !isIn(w, own)
            && (w == a || w == b || isIn(w, inputs)))) {
      throw new Fuzz.Mismatch(form + (wraps ? ": the result is not over the arrays"
          : ": the result has taken an array of an input"), 0);
    }
    // wrap keeps the caller's bitmap, and a plain array has none.
    rows(form, before, want, words, !wraps && !(got instanceof long[]));
    unchanged(form, before, inputs, own);
    unchanged(form, bitmaps, new long[][] {a, b}, own);
    return got;
  }

  /** Holds the words of each valid row, and the bitmap, with 0 past the last row, if it has one. */
  private void rows(
      String form, long[][] before, long[][] want, long[][] got, boolean bitmap) {
    int[] valid = IntStream.range(0, length).filter(i -> want[i] != null).toArray();
    long[] bits = new long[got[0] == null ? Rows.words(length) : got[0].length];
    for (int i : valid) {
      bits[i / 64] |= 1L << i;
    }
    if (bitmap && !(got[0] == null ? valid.length == length : Arrays.equals(bits, got[0]))) {
      throw new Fuzz.Mismatch(form + ": the bitmap is " + Arrays.toString(got[0]) + ", not "
          + Arrays.toString(bits), 0);
    }
    if (valid.length == 0) {
      return;
    }
    long[] firsts = Arrays.stream(valid).mapToLong(i -> got[1][i]).toArray();
    tamper.accept(firsts);
    for (int k = 0; k < valid.length; k++) {
      int i = valid[k];
      long[] row = IntStream.range(1, got.length).mapToLong(w -> got[w][i]).toArray();
      row[0] = firsts[k];
      if (!Arrays.equals(want[i], row)) {
        throw wrong(form, i, before, Arrays.toString(want[i]), Arrays.toString(row));
      }
    }
    count("rows of arrays", valid.length);
  }

  private static boolean isIn(long[] array, long[][] arrays) {
    return Arrays.stream(arrays).anyMatch(other -> other == array);
  }

  /** An input stays as it was, unless it was one of the arrays of the result to write into. */
  private static void unchanged(String form, long[][] was, long[][] is, long[]... result) {
    for (int k = 0; k < was.length; k++) {
      if (!Arrays.equals(was[k], is[k]) && !isIn(is[k], result)) {
        throw new Fuzz.Mismatch(form + ": the call wrote to an input", 0);
      }
    }
  }

  private static Fuzz.Mismatch wrong(
      String form, int row, long[][] before, Object expected, Object got) {
    long[] input = Arrays.stream(before).mapToLong(word -> word[row]).toArray();
    return new Fuzz.Mismatch(form + ", row " + row + ": input " + Arrays.toString(input)
        // The JVM leaves out the message once it throws this often enough, and a replay may not.
        + " expected " + (expected instanceof ArithmeticException ? "an overflow" : expected)
        + " got " + got, row);
  }
}

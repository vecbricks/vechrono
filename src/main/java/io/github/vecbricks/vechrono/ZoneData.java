/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneOffsetTransitionRule;
import java.time.zone.ZoneRules;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * One set of zone rules laid out for vector code: the instants of its offset changes in one
 * ascending array and the offset in force between them, in seconds.
 *
 * <p>{@link ZoneRules} answers one lookup at a time: a search of the changes it stores, and past
 * the last of them the yearly rules, worked out for the year asked. Here the rules are written out
 * once for the 400 years after the stored changes. The Gregorian calendar repeats after 400 years,
 * which are a whole number of weeks, so every later change is one of those moved by whole cycles.
 * A caller asks how many changes a range holds and takes the few numbers a loop over lanes needs.
 *
 * <p><b>Use it</b> to ask many offsets of one zone, or to make the steps and tables of {@link
 * VChrono}. {@link Zones#of} gives the kept entry of a zone of the JVM. <b>Do not use it</b> for a
 * few offsets, where {@code ZoneRules} needs no build, or with the array types, which take a {@code
 * ZoneId}.
 *
 * {@snippet :
 * ZoneRules rules = ZoneRules.of(ZoneOffset.ofHours(2));  // or rules that you made
 * ZoneData data = ZoneData.build(rules);
 * if (!data.served()) {
 *   throw new IllegalStateException(data.check().failure());
 * }
 * int offsetSeconds = data.offsetSecondsAt(1_700_000_000L);
 * }
 *
 * <p>An entry holds the running JVM's rules and is compared with them when it is built. One that
 * differs is not {@link #served()}, and only {@code served}, {@link #check()} and {@link #fixed()}
 * may be asked of it. An entry never changes, so threads share it freely.
 */
public final class ZoneData {

  private static final boolean CYCLE_DAY_SHORT = Faults.is("zone.cycleDayShort");
  private static final boolean RANK_LT_FOR_LE = Faults.is("zone.rankLtForLe");
  private static final boolean CHANGES_COUNTS_LEAST = Faults.is("zone.changesCountsLeast");
  private static final boolean NO_PADDING = Faults.is("zone.noPadding");
  private static final boolean DELTA_IS_AFTER = Faults.is("zone.deltaIsAfter");
  private static final boolean SKIP_C4 = Faults.is("zone.skipC4");
  private static final boolean SKIP_C6 = Faults.is("zone.skipC6");
  private static final boolean HI_MIN_FOR_MAX = Faults.is("zone.hiMinForMax");
  private static final boolean NO_CLAMP = Faults.is("zone.noClamp");
  private static final boolean GAP_END_LO_FOR_OVERLAP = Faults.is("zone.gapEndLoForOverlap");
  private static final boolean LATER_AS_EARLIER = Faults.is("zone.laterAsEarlier");
  private static final boolean KEPT_LO_FOR_GAP = Faults.is("zone.keptLoForGap");
  private static final boolean OFFSETS_START_AFTER = Faults.is("zone.offsetsStartAfter");
  private static final boolean FILL_ALLOCATES = Faults.is("zone.fillAllocates");

  /** Holds what the planted fault allocates, so that the JIT cannot remove it. */
  private static long[] sink;

  /** The years after which the calendar, and so the rules, repeat. */
  private static final int CYCLE_YEARS = 400;

  /** 400 years in seconds: 146,097 days, a whole number of weeks. */
  public static final long CYCLE_SECONDS = (CYCLE_DAY_SHORT ? 146_096L : 146_097L) * 86_400L;

  /** The most that an offset is from UTC, {@link ZoneOffset}'s bound. */
  private static final long MAX_OFFSET = 18 * 3600;

  /** The count that {@link #changes} gives for any range of so many changes or more. */
  public static final int MANY = 4096;

  /**
   * What the comparison with {@code java.time} at build time counted.
   *
   * <p><b>Use it</b> to see why an entry is not served, or what a zone holds. <b>Do not use it</b>
   * to convert anything.
   *
   * {@snippet :
   * ZoneData.Check check = Zones.of(ZoneId.of("Europe/Paris").getRules()).check();
   * String reason = check.failure();  // null: the entry is served
   * }
   *
   * @param stored the changes the rules store
   * @param ruleChanges the changes written out from the yearly rules
   * @param gaps the changes held that move the local time forward
   * @param overlaps the changes held that move it back
   * @param closestWindowsSeconds the least local time between the gaps and overlaps of two
   *     neighbouring changes, {@code Long.MAX_VALUE} for fewer than two changes
   * @param compared the lookups compared with {@code java.time}'s
   * @param failure why the entry is not served, or null when it is
   */
  public record Check(int stored, int ruleChanges, int gaps, int overlaps,
      long closestWindowsSeconds, int compared, String failure) {

    private static Check none(String failure) {
      return new Check(0, 0, 0, 0, Long.MAX_VALUE, 0, failure);
    }
  }

  private final boolean fixed;

  /** The instants of the changes, ascending: the stored ones, then the rules' written out. */
  private final long[] at;

  /** The offset in force after {@code i} changes; the first holds before every change. */
  private final int[] offsetSeconds;

  /** How many of the last changes are one cycle of the rules; 0 for a zone with no rules. */
  private final int block;

  /** The end of that cycle: from here on, a change is one of the cycle's, moved. */
  private final long blockEnd;

  private final Check check;

  private ZoneData(
      boolean fixed, long[] at, int[] offsetSeconds, int block, long blockEnd, Check check) {
    this.fixed = fixed;
    this.at = at;
    this.offsetSeconds = offsetSeconds;
    this.block = block;
    this.blockEnd = blockEnd;
    this.check = check;
  }

  /**
   * Lays out {@code rules} and compares the result with them. Never throws for rules that are not
   * null: an entry that cannot be right is returned not {@link #served()}, with the reason in its
   * {@link #check()}.
   */
  public static ZoneData build(ZoneRules rules) {
    Objects.requireNonNull(rules, "rules");
    if (rules.isFixedOffset()) {
      int offset = rules.getOffset(Instant.EPOCH).getTotalSeconds();
      return new ZoneData(true, new long[0], new int[] {offset}, 0, 0, Check.none(null));
    }
    try {
      return new Builder(rules).build();
    } catch (ArithmeticException e) {
      return refused("a change outside a long of seconds");
    } catch (DateTimeException e) {
      return refused("java.time threw " + e.getClass().getSimpleName());
    }
  }

  private static ZoneData refused(String failure) {
    return new ZoneData(false, new long[0], new int[1], 0, 0, Check.none(failure));
  }

  // ---------------------------------------------------------------------------------------------
  // What an entry is

  /** Whether the zone has one offset for ever, as {@link ZoneRules#isFixedOffset()} says. */
  public boolean fixed() {
    return fixed;
  }

  /** Whether the entry equals {@code java.time} and may be used. */
  public boolean served() {
    return check.failure() == null;
  }

  /** What the build compared, and why the entry is not served if it is not. */
  public Check check() {
    return check;
  }

  /** The number of changes held; the changes past them repeat the last cycle. */
  public int size() {
    return at.length;
  }

  /** The size of the entry's arrays in bytes, without the tables it keeps. */
  public long bytes() {
    return (long) at.length * Long.BYTES + (long) offsetSeconds.length * Integer.BYTES;
  }

  // ---------------------------------------------------------------------------------------------
  // The changes as one endless ascending sequence, numbered from 0

  int block() {
    return block;
  }

  /** The number of changes at or before {@code second}. */
  long rank(long second) {
    if (block == 0 || second < blockEnd) {
      return held(second);
    }
    // The difference is under 2^64, so the unsigned quotient is exact for every long.
    long cycles = 1 + Long.divideUnsigned(second - blockEnd, CYCLE_SECONDS);
    return cycles * block + held(second - cycles * CYCLE_SECONDS);
  }

  private int held(long second) {
    int i = Arrays.binarySearch(at, second);
    if (i >= 0) {
      return RANK_LT_FOR_LE ? i : i + 1;
    }
    return -i - 1;
  }

  /** The instant of change {@code r}, which must exist and be a long. */
  long atOf(long r) {
    if (r < at.length) {
      return at[(int) r];
    }
    int first = at.length - block;
    long past = r - first;
    return at[first + (int) (past % block)] + past / block * CYCLE_SECONDS;
  }

  /** The offset in force after {@code r} changes, in seconds. */
  int secondsOf(long r) {
    if (r <= at.length) {
      return offsetSeconds[(int) r];
    }
    int first = at.length - block;
    return offsetSeconds[first + (int) ((r - first) % block)];
  }

  /** Where the window of change {@code r} starts: the first local time in its gap or overlap. */
  long loOf(long r) {
    return atOf(r) + Math.min(secondsOf(r), secondsOf(r + 1));
  }

  /** Where the window of change {@code r} ends: the first local time after its gap or overlap. */
  long hiOf(long r) {
    int before = secondsOf(r);
    int after = secondsOf(r + 1);
    return atOf(r) + (HI_MIN_FOR_MAX ? Math.min(before, after) : Math.max(before, after));
  }

  // ---------------------------------------------------------------------------------------------
  // The instant line

  /**
   * The offset in force at an instant, in seconds. It is {@code java.time}'s wherever the local
   * time is a {@code LocalDateTime}. In the last year of {@code Instant}, past {@code
   * LocalDateTime.MAX}, {@code ZoneRules} stops applying the yearly rules, and this keeps applying
   * them.
   */
  public int offsetSecondsAt(long epochSecond) {
    return secondsOf(rank(epochSecond));
  }

  /**
   * How many changes a step form needs for the instants from {@code least} to {@code greatest}:
   * those after {@code least} and at or before {@code greatest}, at most {@link #MANY}.
   * {@code java.time} has no call that counts them; {@code ZoneRules.nextTransition} gives them one
   * by one.
   */
  public int changes(long least, long greatest) {
    return (int) Math.min(changesBetween(least, greatest), MANY);
  }

  private long changesBetween(long least, long greatest) {
    return greatest <= least
        ? 0 : rank(greatest) - rank(CHANGES_COUNTS_LEAST ? least - 1 : least);
  }

  /**
   * Writes the numbers that turn an instant from {@code least} to {@code greatest} into its local
   * time: the offset at {@code least}, then for each of {@code steps} changes its instant and the
   * difference it makes. For each lane {@code x} in the range,
   *
   * <pre>{@code local = x + args[first] + sum of (x >= args[first + 1 + 2 * i]
   *     ? args[first + 2 + 2 * i] : 0) for i from 0 to steps - 1}</pre>
   *
   * <p>A step with no change left is {@code Long.MAX_VALUE} and 0. Nothing is allocated.
   *
   * @throws IllegalArgumentException if the range holds more than {@code steps} changes
   */
  public void toLocalArgs(long least, long greatest, int steps, long[] args, int first) {
    long count = changesBetween(least, greatest);
    requireFits(count, steps);
    if (FILL_ALLOCATES) {
      sink = new long[steps + 1];
    }
    long r = rank(least);
    int offset = secondsOf(r);
    args[first] = offset;
    for (int i = 0; i < count; i++, r++) {
      int after = secondsOf(r + 1);
      args[first + 1 + 2 * i] = atOf(r);
      args[first + 2 + 2 * i] = DELTA_IS_AFTER ? after : after - offset;
      offset = after;
    }
    for (int i = (int) count; i < steps && !NO_PADDING; i++) {
      args[first + 1 + 2 * i] = Long.MAX_VALUE;
      args[first + 2 + 2 * i] = 0;
    }
  }

  private static void requireFits(long count, int steps) {
    if (count > steps) {
      throw new IllegalArgumentException(
          "a range of " + count + " changes does not fit " + steps + " steps");
    }
  }

  // ---------------------------------------------------------------------------------------------
  // The local line, whose values are local times as seconds from 1970-01-01T00:00. A change that
  // moves the clock takes one window of it: the local times that name no instant, or two. No local
  // time is in two windows, which the build checks.

  /** The number of windows that end at or before {@code local}. */
  long localRank(long local) {
    long r = rank(local - MAX_OFFSET);
    long end = rank(local + MAX_OFFSET);
    while (r < end && hiOf(r) <= local) {
      r++;
    }
    return r;
  }

  /** The number of windows that start at or before {@code local}. */
  long localStarted(long local) {
    long r = rank(local - MAX_OFFSET);
    long end = rank(local + MAX_OFFSET);
    while (r < end && loOf(r) <= local) {
      r++;
    }
    return r;
  }

  /** Whether no sum for a local time of the range leaves a long. */
  private static boolean insideClamp(long least, long greatest) {
    return NO_CLAMP || (least >= Long.MIN_VALUE + 2 * MAX_OFFSET
        && greatest <= Long.MAX_VALUE - 2 * MAX_OFFSET);
  }

  /**
   * How many changes a step form needs for the local times from {@code least} to {@code greatest}:
   * those whose gap or overlap ends after {@code least} and starts at or before {@code greatest},
   * at most {@link #MANY}. It is {@code MANY} for a range within 36 hours of an end of a long.
   */
  public int localChanges(long least, long greatest) {
    return insideClamp(least, greatest)
        ? (int) Math.min(localChangesBetween(least, greatest), MANY) : MANY;
  }

  private long localChangesBetween(long least, long greatest) {
    return greatest < least ? 0 : localStarted(greatest) - localRank(least);
  }

  /**
   * Writes the numbers that turn a local time from {@code least} to {@code greatest} into its
   * instant under {@code rule}: the offset before the first change, then for each of {@code steps}
   * changes the thresholds of its window and the difference {@code delta} it makes. For a lane
   * {@code x}, the instant is {@code x} less the offset and less the {@code delta} of each step
   * that fires.
   *
   * <table>
   * <caption>The numbers of one step, in order</caption>
   * <tr><th>rule</th><th>numbers</th><th>the step fires when</th></tr>
   * <tr><td>{@code EARLIER}</td><td>{@code hi, delta}</td><td>{@code x >= hi}</td></tr>
   * <tr><td>{@code LATER}</td><td>{@code from, delta}</td><td>{@code x >= from}</td></tr>
   * <tr><td>{@code GAP_END}</td><td>{@code hi, lo, delta}</td><td>{@code x >= hi}, after an
   *     {@code x} from {@code lo} to {@code hi} is made {@code hi}</td></tr>
   * <tr><td>{@code KEPT}</td><td>{@code hi, lo, after, delta}</td><td>{@code x >= hi}, or {@code
   *     x >= lo} and the kept offset is {@code after}</td></tr>
   * </table>
   *
   * <p>{@code GAP_END} has {@code lo = hi} for an overlap, and {@code KEPT} for a gap. The {@code
   * from} of {@code LATER} is {@code lo} for an overlap and {@code hi} for a gap. A step with no
   * change left has {@code Long.MAX_VALUE} for its thresholds and 0 for the rest. Nothing is
   * allocated.
   *
   * @throws IllegalArgumentException if the range holds more than {@code steps} changes, or is
   *     within 36 hours of an end of a long
   */
  public void toInstantArgs(
      Resolve rule, long least, long greatest, int steps, long[] args, int first) {
    if (!insideClamp(least, greatest)) {
      throw new IllegalArgumentException("a local range within 36 hours of an end of a long");
    }
    long count = localChangesBetween(least, greatest);
    requireFits(count, steps);
    long r = localRank(least);
    int before = secondsOf(r);
    int next = first;
    args[next++] = before;
    for (int i = 0; i < steps; i++, r++) {
      boolean real = i < count;
      long lo = real ? loOf(r) : Long.MAX_VALUE;
      long hi = real ? hiOf(r) : Long.MAX_VALUE;
      int after = real ? secondsOf(r + 1) : 0;
      int delta = real ? after - before : 0;
      args[next++] = rule == Resolve.LATER && delta < 0 && !LATER_AS_EARLIER ? lo : hi;
      switch (rule) {
        case EARLIER, LATER -> {}
        case GAP_END -> args[next++] = delta > 0 || GAP_END_LO_FOR_OVERLAP ? lo : hi;
        case KEPT -> {
          args[next++] = delta < 0 || KEPT_LO_FOR_GAP ? lo : hi;
          args[next++] = after;
        }
      }
      args[next++] = delta;
      before = after;
    }
  }

  /** Whether one local time is in a gap. */
  boolean insideGap(long local) {
    long r = localRank(local);
    return (block > 0 || r < at.length)
        && loOf(r) <= local && secondsOf(r + 1) > secondsOf(r);
  }

  /**
   * The offset after the change whose gap or overlap {@code local} is in, or the one in force if it
   * is in neither; {@code r} is its {@link #localRank}.
   */
  int secondsAfterWindow(long r, long local) {
    return secondsOf((block > 0 || r < at.length) && loOf(r) <= local ? r + 1 : r);
  }

  /**
   * The offset that {@code ZonedDateTime} has after {@code withEarlierOffsetAtOverlap}, for {@code
   * EARLIER}, or {@code withLaterOffsetAtOverlap}, for {@code LATER}, if it was {@code held}. A
   * local time in a gap, which only a longer gap just before can make, takes the later offset too.
   */
  long offsetAtOverlap(Resolve rule, long local, long held) {
    long r = localRank(local);
    if (block == 0 && r >= at.length || loOf(r) > local) {
      return held;
    }
    int before = secondsOf(r);
    int after = secondsOf(r + 1);
    return rule == Resolve.LATER ? after : after < before ? before : held;
  }

  /** The instant of one local time under {@code rule}; {@code kept} is read by {@code KEPT}. */
  long instantOf(Resolve rule, long local, long kept) {
    long r = localRank(local);
    int before = secondsOf(r);
    if ((block > 0 || r < at.length) && loOf(r) <= local) {
      int after = secondsOf(r + 1);
      if (rule == Resolve.GAP_END && after > before) {
        return atOf(r);
      }
      if (after < before && (rule == Resolve.LATER || rule == Resolve.KEPT && kept == after)) {
        return local - after;
      }
    }
    return local - before;
  }

  // ---------------------------------------------------------------------------------------------
  // The tables, and what they are packed from

  private final AtomicReferenceArray<ZoneTable> tables =
      new AtomicReferenceArray<>(ZoneSteps.Unit.values().length);

  /** This entry's table, which it keeps. Of two threads that both build it one wins. */
  ZoneTable table(ZoneSteps.Unit unit) {
    ZoneTable table = tables.get(unit.ordinal());
    if (table == null) {
      table = ZoneTable.build(this, unit);
      ZoneTable first = tables.compareAndExchange(unit.ordinal(), null, table);
      return first == null ? table : first;
    }
    return table;
  }

  private final AtomicReference<LocalTable> localTable = new AtomicReference<>();

  /** As {@link #table}, for local times in seconds. The zone must be {@link #served()}. */
  LocalTable localTable() {
    LocalTable table = localTable.get();
    if (table == null) {
      table = new LocalTable(this);
      LocalTable first = localTable.compareAndExchange(null, table);
      return first == null ? table : first;
    }
    return table;
  }

  /** The number of changes before {@code second}. */
  private long rankBefore(long second) {
    return second == Long.MIN_VALUE ? 0 : rank(second - 1);
  }

  private int countIn(long from, long until) {
    return Math.toIntExact(Math.max(0, rankBefore(until) - rankBefore(from)));
  }

  /**
   * The changes from {@code from} to before {@code until}, ascending, in a new array: the epoch
   * seconds of what {@code ZoneRules.nextTransition} gives. Past {@code
   * LocalDateTime.MAX} the two can differ, as for {@link #offsetSecondsAt}.
   */
  public long[] changesAt(long from, long until) {
    long first = rankBefore(from);
    var changes = new long[countIn(from, until)];
    Arrays.setAll(changes, i -> atOf(first + i));
    return changes;
  }

  /**
   * The offset before the first change of {@link #changesAt}, then the one after each, in seconds,
   * as {@code ZoneRules.getOffset} gives them at those instants.
   */
  public int[] changeOffsets(long from, long until) {
    long first = rankBefore(from);
    var offsets = new int[countIn(from, until) + 1];
    int wrong = OFFSETS_START_AFTER && offsets.length > 1 ? 1 : 0;
    Arrays.setAll(offsets, i -> secondsOf(first + Math.max(i, wrong)));
    return offsets;
  }

  // ---------------------------------------------------------------------------------------------
  // Building

  /** The arrays while they are written, and the comparison with the rules they came from. */
  private static final class Builder {

    private final ZoneRules rules;
    private final List<ZoneOffsetTransition> stored;
    private final List<ZoneOffsetTransitionRule> yearly;
    private final long[] at;
    private final int[] offsets;

    /** The offset each change starts from, as the change itself says. */
    private final int[] offsetsBefore;

    /** The year the first instant past the stored changes is read in, and the offset it uses. */
    private final int firstYear;
    private final ZoneOffset yearOffset;

    private final int block;
    private int size;

    Builder(ZoneRules rules) {
      this.rules = rules;
      this.stored = rules.getTransitions();
      // With no stored change java.time never reads the rules, so neither is one written here.
      this.yearly = stored.isEmpty() ? List.of() : rules.getTransitionRules();
      this.block = yearly.size() * CYCLE_YEARS;
      int most = stored.size() + yearly.size() + block;
      this.at = new long[most];
      this.offsets = new int[most + 1];
      this.offsetsBefore = new int[most];
      offsets[0] = stored.isEmpty()
          ? rules.getOffset(Instant.EPOCH).getTotalSeconds()
          : stored.getFirst().getOffsetBefore().getTotalSeconds();
      stored.forEach(this::add);
      if (yearly.isEmpty()) {
        this.firstYear = 0;
        this.yearOffset = null;
        return;
      }
      // Past the stored changes java.time takes the year at the offset after the last of them,
      // not at the offset in force, and scans that year's changes in the rules' order.
      long last = at[size - 1];
      this.yearOffset = stored.getLast().getOffsetAfter();
      this.firstYear = LocalDateTime.ofEpochSecond(last + 1, 0, yearOffset).getYear();
      for (ZoneOffsetTransitionRule rule : yearly) {
        ZoneOffsetTransition change = rule.createTransition(firstYear);
        if (change.toEpochSecond() > last) {
          add(change);
        }
      }
      for (int year = firstYear + 1; year <= firstYear + CYCLE_YEARS; year++) {
        for (ZoneOffsetTransitionRule rule : yearly) {
          add(rule.createTransition(year));
        }
      }
    }

    private void add(ZoneOffsetTransition change) {
      at[size] = change.toEpochSecond();
      offsetsBefore[size] = change.getOffsetBefore().getTotalSeconds();
      offsets[++size] = change.getOffsetAfter().getTotalSeconds();
    }

    private long startOf(int year) {
      return LocalDateTime.of(year, 1, 1, 0, 0).toEpochSecond(yearOffset);
    }

    private ZoneData data(Check check) {
      long end = block == 0 ? 0 : Math.addExact(startOf(firstYear + 1), CYCLE_SECONDS);
      return new ZoneData(false, Arrays.copyOf(at, size), Arrays.copyOf(offsets, size + 1),
          block, end, check);
    }

    ZoneData build() {
      int gaps = 0;
      int overlaps = 0;
      for (int i = 0; i < size; i++) {
        gaps += offsets[i + 1] > offsets[i] ? 1 : 0;
        overlaps += offsets[i + 1] < offsets[i] ? 1 : 0;
      }
      ZoneData unchecked = data(null);
      String failure = chainFailure();
      int compared = 0;
      if (failure == null) {
        long[] points = points(unchecked);
        compared = 2 * points.length;
        failure = instantFailure(unchecked, points);
      }
      if (failure == null) {
        failure = cycleFailure();
      }
      long closest = Long.MAX_VALUE;
      if (failure == null) {
        // With yearly rules the first change of the next cycle exists, and its window counts too.
        for (int r = 0; r + 1 < size + (block == 0 ? 0 : 1); r++) {
          long between = unchecked.loOf(r + 1) - unchecked.hiOf(r);
          closest = Math.min(closest, between);
          if (between < 0 && failure == null && !SKIP_C6) {
            failure = "two windows share a local time at " + Instant.ofEpochSecond(at[r]);
          }
        }
      }
      if (failure == null) {
        long[] points = localPoints(unchecked);
        compared += 2 * points.length;
        failure = localFailure(unchecked, points);
      }
      return data(new Check(
          stored.size(), size - stored.size(), gaps, overlaps, closest, compared, failure));
    }

    /** The changes must rise, and each must start from the offset the one before it left. */
    private String chainFailure() {
      for (int i = 1; i < size; i++) {
        if (at[i] <= at[i - 1]) {
          return "changes out of order at " + Instant.ofEpochSecond(at[i]);
        }
      }
      for (int i = 0; i < size; i++) {
        if (offsetsBefore[i] != offsets[i]) {
          return "a change's offset before is not the offset in force at "
              + Instant.ofEpochSecond(at[i]);
        }
      }
      return null;
    }

    /**
     * Where the entry's answer or {@code java.time}'s can step: at every change, the first of the
     * next cycle included, and at the start of each year the rules are read for. Between two
     * neighbours of these both are constant, so equality at each and one second before it is
     * equality everywhere to the end of the first cycle, and past it both repeat.
     */
    private long[] points(ZoneData data) {
      int years = block == 0 ? 0 : CYCLE_YEARS + 1;
      int changes = size + (block == 0 ? 0 : 1);
      long[] points = new long[changes + years];
      for (int r = 0; r < changes; r++) {
        points[r] = data.atOf(r);
      }
      for (int y = 0; y < years; y++) {
        points[changes + y] = startOf(firstYear + 1 + y);
      }
      return points;
    }

    private String instantFailure(ZoneData data, long[] points) {
      for (long point : points) {
        for (long second = point - 1; second <= point && !SKIP_C4; second++) {
          Instant instant = Instant.ofEpochSecond(second);
          if (rules.getOffset(instant).getTotalSeconds() != data.offsetSecondsAt(second)) {
            return "java.time differs at instant " + instant;
          }
        }
      }
      return null;
    }

    /**
     * As {@link #points}, on the local line: both ends of every window, and each year's start. A
     * rule's change that the entry leaves out, since it is not after the stored ones, counts too:
     * {@code java.time} still reads it for a local time.
     */
    private long[] localPoints(ZoneData data) {
      int years = block == 0 ? 0 : CYCLE_YEARS + 2;
      int changes = size + (block == 0 ? 0 : 1);
      long[] points = new long[2 * changes + years + 2 * yearly.size()];
      for (int r = 0; r < changes; r++) {
        points[2 * r] = data.loOf(r);
        points[2 * r + 1] = data.hiOf(r);
      }
      for (int y = 0; y < years; y++) {
        points[2 * changes + y] =
            LocalDateTime.of(firstYear + y, 1, 1, 0, 0).toEpochSecond(ZoneOffset.UTC);
      }
      int next = 2 * changes + years;
      for (ZoneOffsetTransitionRule rule : yearly) {
        ZoneOffsetTransition change = rule.createTransition(firstYear);
        points[next++] = change.getDateTimeBefore().toEpochSecond(ZoneOffset.UTC);
        points[next++] = change.getDateTimeAfter().toEpochSecond(ZoneOffset.UTC);
      }
      return points;
    }

    /**
     * Compares each point and the nanosecond before it. That one stands for all the time since the
     * point before: {@code java.time} reads the rules from a nanosecond after the last stored
     * change, so its answer can step inside a second, where an entry's cannot.
     */
    private String localFailure(ZoneData data, long[] points) {
      for (long point : points) {
        for (long second = point - 1; second <= point; second++) {
          int nano = second < point ? 999_999_999 : 0;
          LocalDateTime local = LocalDateTime.ofEpochSecond(second, nano, ZoneOffset.UTC);
          if (!sameLocal(data, second, local)) {
            return "java.time differs at local time " + local;
          }
        }
      }
      return null;
    }

    private boolean sameLocal(ZoneData data, long second, LocalDateTime local) {
      List<ZoneOffset> valid = rules.getValidOffsets(local);
      long r = data.localRank(second);
      int before = data.secondsOf(r);
      boolean inside = (block > 0 || r < size) && data.loOf(r) <= second;
      int after = inside ? data.secondsOf(r + 1) : before;
      if (after > before) {
        return valid.isEmpty() && rules.getTransition(local).toEpochSecond() == data.atOf(r);
      }
      return valid.size() == (after < before ? 2 : 1)
          && valid.getFirst().getTotalSeconds() == before
          && valid.getLast().getTotalSeconds() == after;
    }

    /** What reducing an instant by whole cycles rests on. */
    private String cycleFailure() {
      if (block == 0) {
        return null;
      }
      int first = size - block;
      long start = startOf(firstYear + 1);
      for (int i = stored.size(); i < size; i++) {
        boolean inCycle = at[i] >= start && at[i] < start + CYCLE_SECONDS;
        if (inCycle != (i >= first)) {
          return "a rule change outside its cycle at " + Instant.ofEpochSecond(at[i]);
        }
      }
      return offsets[size] == offsets[first] ? null : "a cycle that does not end as it starts";
    }
  }
}

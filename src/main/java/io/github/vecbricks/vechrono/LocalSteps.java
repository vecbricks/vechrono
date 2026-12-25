/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import io.github.vecbricks.vechrono.ZoneSteps.Unit;
import java.lang.invoke.VarHandle;
import java.util.Arrays;
import java.util.Objects;

/**
 * What a loop needs to turn the local times of one range into instants under one rule: the offset
 * at the start of the range, and for each change of the offset in it where its gap or overlap
 * starts and ends and the offset after it. {@link
 * VChrono#toInstant(jdk.incubator.vector.LongVector, LocalSteps)} takes it.
 *
 * <p>As {@link ZoneSteps}, it holds 0, 2 or 8 steps, and a range with more than 8 changes has none.
 */
public final class LocalSteps {

  private static final boolean GAP_LEFT_AT_END = Faults.is("localSteps.gapLeftAtEnd");

  /** The numbers held for a step: where its window ends and starts, and the offset after it. */
  private static final int WIDTH = 3;

  /** The longs that a fill needs: the numbers held, and those of the widest rule. */
  static final int NUMBERS = 1 + WIDTH * ZoneSteps.MOST;
  static final int WIDEST = 1 + 4 * ZoneSteps.MOST;

  private Resolve rule;
  private Unit unit;
  private int count;
  private long least;
  private long greatest;

  /**
   * Whether the difference of any local time of the range and any threshold is a long. A threshold
   * is in the range or within 36 hours of it, the widest window there can be.
   */
  boolean noMaskExact;

  // Fields and not an array, and not final, as in ZoneSteps.
  long base;
  long hi0, hi1, hi2, hi3, hi4, hi5, hi6, hi7;
  long lo0, lo1, lo2, lo3, lo4, lo5, lo6, lo7;
  long after0, after1, after2, after3, after4, after5, after6, after7;
  /** What each step adds to the offset. */
  long d0, d1, d2, d3, d4, d5, d6, d7;
  /** What each step adds to the end of the window, which is the least long before the first. */
  long h0, h1, h2, h3, h4, h5, h6, h7;

  /** Steps to {@link #fill}, for one thread. */
  LocalSteps() {}

  private LocalSteps(
      Resolve rule, Unit unit, int count, long least, long greatest, long[] args) {
    set(rule, unit, count, least, greatest, args);
    // Another thread that sees the object sees its fields, as it would if they were final.
    VarHandle.storeStoreFence();
  }

  /**
   * Makes these the steps of {@link #of(ZoneData, Resolve, long, long, int)} and allocates nothing.
   *
   * @param args {@link #NUMBERS} longs, whose contents are lost
   * @param widest {@link #WIDEST} longs, whose contents are lost
   */
  void fill(ZoneData zone, Resolve rule, long least, long greatest, int steps, long[] args,
      long[] widest) {
    set(rule, Unit.SECONDS, steps, least, greatest,
        args(zone, rule, least, greatest, steps, Unit.SECONDS, args, widest));
  }

  /**
   * Makes these the steps for the offset that {@code ZonedDateTime.ofLocal} gives, where {@code
   * kept} are those for its instant, and allocates nothing. The two differ in a gap alone: its
   * instant takes the offset before it and its offset is the one after it. So a step takes effect
   * at the start of its gap here, and at the end in {@code kept}.
   *
   * @param args the numbers that the fill of {@code kept} left, which are lost
   */
  void fillOffsets(LocalSteps kept, long[] args) {
    for (int step = 1; step < 1 + WIDTH * kept.count; step += WIDTH) {
      // The number before a step is the offset before it.
      long delta = args[step + 2] - args[step - 1];
      if (delta > 0 && !GAP_LEFT_AT_END) {
        args[step] -= delta;
        args[step + 1] = args[step];
      }
    }
    set(kept.rule, kept.unit, kept.count, kept.least, kept.greatest, args);
  }

  private void set(
      Resolve rule, Unit unit, int count, long least, long greatest, long[] args) {
    this.rule = rule;
    this.unit = unit;
    this.count = count;
    this.least = least;
    this.greatest = greatest;
    this.noMaskExact = least <= greatest
        && greatest - least >= 0
        && greatest - least <= Long.MAX_VALUE - 2 * 86_400 * unit.perSecond;
    this.base = args[0];
    this.hi0 = args[1];
    this.lo0 = args[2];
    this.after0 = args[3];
    this.hi1 = args[4];
    this.lo1 = args[5];
    this.after1 = args[6];
    this.hi2 = args[7];
    this.lo2 = args[8];
    this.after2 = args[9];
    this.hi3 = args[10];
    this.lo3 = args[11];
    this.after3 = args[12];
    this.hi4 = args[13];
    this.lo4 = args[14];
    this.after4 = args[15];
    this.hi5 = args[16];
    this.lo5 = args[17];
    this.after5 = args[18];
    this.hi6 = args[19];
    this.lo6 = args[20];
    this.after6 = args[21];
    this.hi7 = args[22];
    this.lo7 = args[23];
    this.after7 = args[24];
    this.d0 = after0 - base;
    this.d1 = after1 - after0;
    this.d2 = after2 - after1;
    this.d3 = after3 - after2;
    this.d4 = after4 - after3;
    this.d5 = after5 - after4;
    this.d6 = after6 - after5;
    this.d7 = after7 - after6;
    this.h0 = hi0 - Long.MIN_VALUE;
    this.h1 = hi1 - hi0;
    this.h2 = hi2 - hi1;
    this.h3 = hi3 - hi2;
    this.h4 = hi4 - hi3;
    this.h5 = hi5 - hi4;
    this.h6 = hi6 - hi5;
    this.h7 = hi7 - hi6;
  }

  /**
   * The steps for the local times from {@code least} to {@code greatest}, both included, in seconds
   * from 1970-01-01T00:00.
   *
   * @throws IllegalArgumentException if the range meets more than 8 changes or is within 36 hours
   *     of an end of a long, or the zone is not {@link ZoneData#served()}
   */
  public static LocalSteps of(ZoneData zone, Resolve rule, long least, long greatest) {
    ZoneSteps.requireServed(zone);
    return of(
        zone, rule, least, greatest, ZoneSteps.stepsFor(zone.localChanges(least, greatest)));
  }

  /**
   * As {@link #of(ZoneData, Resolve, long, long)}, with the number of steps given.
   *
   * @throws IllegalArgumentException also if {@code steps} is not 0, 2 or 8, or is too few
   */
  public static LocalSteps of(
      ZoneData zone, Resolve rule, long least, long greatest, int steps) {
    return make(zone, rule, least, greatest, steps, Unit.SECONDS);
  }

  /** As {@link #of(ZoneData, Resolve, long, long)}, for local times in microseconds. */
  public static LocalSteps ofMicros(ZoneData zone, Resolve rule, long least, long greatest) {
    ZoneSteps.requireServed(zone);
    int changes = zone.localChanges(
        ZoneSteps.second(least, Unit.MICROS), ZoneSteps.second(greatest, Unit.MICROS));
    return ofMicros(zone, rule, least, greatest, ZoneSteps.stepsFor(changes));
  }

  /** As {@link #ofMicros(ZoneData, Resolve, long, long)}, with the number of steps given. */
  public static LocalSteps ofMicros(
      ZoneData zone, Resolve rule, long least, long greatest, int steps) {
    return make(zone, rule, least, greatest, steps, Unit.MICROS);
  }

  /** As {@link #of(ZoneData, Resolve, long, long)}, for local times in nanoseconds. */
  public static LocalSteps ofNanos(ZoneData zone, Resolve rule, long least, long greatest) {
    ZoneSteps.requireServed(zone);
    int changes = zone.localChanges(
        ZoneSteps.second(least, Unit.NANOS), ZoneSteps.second(greatest, Unit.NANOS));
    return ofNanos(zone, rule, least, greatest, ZoneSteps.stepsFor(changes));
  }

  /** As {@link #ofNanos(ZoneData, Resolve, long, long)}, with the number of steps given. */
  public static LocalSteps ofNanos(
      ZoneData zone, Resolve rule, long least, long greatest, int steps) {
    return make(zone, rule, least, greatest, steps, Unit.NANOS);
  }

  private static LocalSteps make(
      ZoneData zone, Resolve rule, long least, long greatest, int steps, Unit unit) {
    return new LocalSteps(rule, unit, steps, least, greatest, args(zone, rule, least, greatest,
        steps, unit, new long[NUMBERS], new long[WIDEST]));
  }

  private static long[] args(ZoneData zone, Resolve rule, long least, long greatest, int steps,
      Unit unit, long[] args, long[] filled) {
    ZoneSteps.requireServed(zone);
    Objects.requireNonNull(rule, "rule");
    ZoneSteps.requireWritten(steps);
    ZoneSteps.requireRoom(least, greatest, unit);
    int width = switch (rule) {
      case EARLIER, LATER -> 2;
      case GAP_END -> 3;
      case KEPT -> 4;
    };
    zone.toInstantArgs(rule, ZoneSteps.second(least, unit), ZoneSteps.second(greatest, unit),
        steps, filled, 0);
    // A step that stands for no change has a threshold that no local time of the range reaches.
    Arrays.fill(args, greatest + 1);
    args[0] = filled[0] * unit.perSecond;
    for (int i = 0; i < steps; i++) {
      int from = 1 + width * i;
      int to = 1 + WIDTH * i;
      args[to] = scaled(filled[from], greatest, unit);
      args[to + 1] =
          width == 2 ? greatest + 1 : scaled(filled[from + 1], greatest, unit);
      args[to + 2] = (i == 0 ? args[0] : args[to - 1]) + filled[from + width - 1] * unit.perSecond;
    }
    return args;
  }

  private static long scaled(long seconds, long greatest, Unit unit) {
    return seconds == Long.MAX_VALUE
        ? greatest + 1 : Math.multiplyExact(seconds, unit.perSecond);
  }

  /** The rule for a local time in a gap or an overlap. */
  public Resolve rule() {
    return rule;
  }

  public Unit unit() {
    return unit;
  }

  /** The number of steps: 0, 2 or 8. */
  public int count() {
    return count;
  }

  /** The least local time the steps are for. */
  public long least() {
    return least;
  }

  /** The greatest local time the steps are for. */
  public long greatest() {
    return greatest;
  }
}

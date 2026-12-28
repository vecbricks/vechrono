/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.lang.invoke.VarHandle;
import java.util.Objects;

/**
 * What a loop needs to turn the instants of one range into local times: the offset at the start of
 * the range, and for each change of the offset in it the change's instant and the difference it
 * makes. {@link VChrono#toLocal(jdk.incubator.vector.LongVector, ZoneSteps)} takes it.
 *
 * <p><b>Use it</b> for a range of instants with at most 8 changes of the offset, made once for a
 * batch. <b>Do not use it</b> for more, which it refuses: take {@link ZoneTable}. The array types
 * make their own.
 *
 * {@snippet :
 * ZoneData zone = Zones.of(ZoneId.of("Europe/Paris").getRules());
 * ZoneSteps steps = ZoneSteps.of(zone, 1_700_000_000L, 1_720_000_000L);
 * VectorSpecies<Long> species = LongVector.SPECIES_PREFERRED;
 * LongVector local = VChrono.toLocal(LongVector.broadcast(species, 1_710_000_000L), steps);
 * }
 *
 * <p>It holds 0, 2 or 8 steps, for each of which the vector code is written out. The steps past the
 * changes of the range make no difference. A range with more than 8 changes has no steps. The
 * numbers are in the unit of the range that was given.
 */
public final class ZoneSteps {

  /**
   * What the first word of a value counts since the epoch.
   *
   * <p><b>Use it</b> to see what steps or a table were made for. <b>Do not use it</b> with the
   * array types, which take seconds and nanoseconds.
   *
   * {@snippet :
   * ZoneData zone = Zones.of(ZoneId.of("Europe/Paris").getRules());
   * ZoneSteps steps = ZoneSteps.ofMicros(zone, 0L, 1_000_000L);
   * boolean micros = steps.unit() == ZoneSteps.Unit.MICROS;
   * }
   */
  public enum Unit {
    /** Seconds, as {@code java.time} counts. */
    SECONDS(1),
    /** Microseconds, as Apache Spark counts. */
    MICROS(1_000_000),
    /** Nanoseconds in one long, which holds the years 1677 to 2262. The value has one word. */
    NANOS(1_000_000_000);

    final long perSecond;

    Unit(long perSecond) {
      this.perSecond = perSecond;
    }
  }

  private static final boolean DELTA_SIGN = Faults.is("toLocal.deltaSign");

  /** A gap this wide at both ends of a long keeps every sum of the finer units inside it. */
  private static final long MARGIN_SECONDS = 36 * 3600;

  /** The base, and the instant and the difference of each of the most steps there are. */
  static final int MOST = 8;
  static final int NUMBERS = 1 + 2 * MOST;

  private Unit unit;
  private int count;
  private long least;
  private long greatest;

  // Fields and not an array: a caller's store into its own array cannot change a field, so the JIT
  // may load each once before the loop. They are not final, since a thread's own steps are filled
  // again for each call; the steps that a caller gets are not.
  long base;
  long at0, at1, at2, at3, at4, at5, at6, at7;
  long d0, d1, d2, d3, d4, d5, d6, d7;

  /** The offset once a step's change is reached: the base and every difference up to it. */
  long after0, after1, after2, after3, after4, after5, after6, after7;

  /** Steps to {@link #fill}, for one thread. */
  ZoneSteps() {}

  private ZoneSteps(Unit unit, int count, long least, long greatest, long[] args) {
    set(unit, count, least, greatest, args);
    // Another thread that sees the object sees its fields, as it would if they were final.
    VarHandle.storeStoreFence();
  }

  /**
   * Makes these the steps of {@link #of(ZoneData, long, long, int)} and allocates nothing.
   *
   * @param args {@link #NUMBERS} longs, whose contents are lost
   */
  void fill(ZoneData zone, long least, long greatest, int steps, long[] args) {
    set(Unit.SECONDS, steps, least, greatest,
        args(zone, least, greatest, steps, Unit.SECONDS, args));
  }

  private void set(Unit unit, int count, long least, long greatest, long[] args) {
    this.unit = unit;
    this.count = count;
    this.least = least;
    this.greatest = greatest;
    this.base = args[0];
    this.at0 = args[1];
    this.d0 = DELTA_SIGN ? -args[2] : args[2];
    this.at1 = args[3];
    this.d1 = args[4];
    this.at2 = args[5];
    this.d2 = args[6];
    this.at3 = args[7];
    this.d3 = args[8];
    this.at4 = args[9];
    this.d4 = args[10];
    this.at5 = args[11];
    this.d5 = args[12];
    this.at6 = args[13];
    this.d6 = args[14];
    this.at7 = args[15];
    this.d7 = args[16];
    this.after0 = base + d0;
    this.after1 = after0 + d1;
    this.after2 = after1 + d2;
    this.after3 = after2 + d3;
    this.after4 = after3 + d4;
    this.after5 = after4 + d5;
    this.after6 = after5 + d6;
    this.after7 = after6 + d7;
  }

  /**
   * The steps for the instants from {@code least} to {@code greatest}, in seconds, both included.
   *
   * @throws IllegalArgumentException if the range holds more than 8 changes, or the zone is not
   *     {@link ZoneData#served()}
   */
  public static ZoneSteps of(ZoneData zone, long least, long greatest) {
    return of(zone, least, greatest, stepsFor(zone, least, greatest));
  }

  /**
   * As {@link #of(ZoneData, long, long)}, with the number of steps given.
   *
   * @throws IllegalArgumentException also if {@code steps} is not 0, 2 or 8, or is too few
   */
  public static ZoneSteps of(ZoneData zone, long least, long greatest, int steps) {
    return new ZoneSteps(
        Unit.SECONDS, steps, least, greatest, args(zone, least, greatest, steps, Unit.SECONDS));
  }

  /**
   * The steps for the instants from {@code least} to {@code greatest} in microseconds.
   *
   * @throws IllegalArgumentException as {@link #of(ZoneData, long, long)}, and if the range is
   *     within 36 hours of an end of a long
   */
  public static ZoneSteps ofMicros(ZoneData zone, long least, long greatest) {
    return ofMicros(zone, least, greatest,
        stepsFor(zone, second(least, Unit.MICROS), second(greatest, Unit.MICROS)));
  }

  /** As {@link #ofMicros(ZoneData, long, long)}, with the number of steps given: 0, 2 or 8. */
  public static ZoneSteps ofMicros(ZoneData zone, long least, long greatest, int steps) {
    requireRoom(least, greatest, Unit.MICROS);
    return new ZoneSteps(Unit.MICROS, steps, least, greatest, args(zone,
        second(least, Unit.MICROS), second(greatest, Unit.MICROS), steps, Unit.MICROS));
  }

  /** As {@link #ofMicros(ZoneData, long, long)}, for instants of one long of nanoseconds. */
  public static ZoneSteps ofNanos(ZoneData zone, long least, long greatest) {
    return ofNanos(zone, least, greatest,
        stepsFor(zone, second(least, Unit.NANOS), second(greatest, Unit.NANOS)));
  }

  /** As {@link #ofNanos(ZoneData, long, long)}, with the number of steps given: 0, 2 or 8. */
  public static ZoneSteps ofNanos(ZoneData zone, long least, long greatest, int steps) {
    requireRoom(least, greatest, Unit.NANOS);
    return new ZoneSteps(Unit.NANOS, steps, least, greatest, args(zone,
        second(least, Unit.NANOS), second(greatest, Unit.NANOS), steps, Unit.NANOS));
  }

  static void requireRoom(long least, long greatest, Unit unit) {
    long margin = MARGIN_SECONDS * unit.perSecond;
    if (least < Long.MIN_VALUE + margin || greatest > Long.MAX_VALUE - margin) {
      throw new IllegalArgumentException("a range within 36 hours of an end of a long");
    }
  }

  /** A change is on a whole second, so a value has reached it when its second has. */
  static long second(long value, Unit unit) {
    return Math.floorDiv(value, unit.perSecond);
  }

  private static int stepsFor(ZoneData zone, long least, long greatest) {
    requireServed(zone);
    return stepsFor(zone.changes(least, greatest));
  }

  /** The least number of steps that holds so many changes, or 8, which the fill then refuses. */
  static int stepsFor(int changes) {
    return changes == 0 ? 0 : changes <= 2 ? 2 : 8;
  }

  static void requireServed(ZoneData zone) {
    Objects.requireNonNull(zone, "zone");
    if (!zone.served()) {
      throw new IllegalArgumentException("the zone is not served: " + zone.check().failure());
    }
  }

  static void requireWritten(int steps) {
    if (steps != 0 && steps != 2 && steps != 8) {
      throw new IllegalArgumentException("steps must be 0, 2 or 8, not " + steps);
    }
  }

  /** The numbers of 8 steps in {@code unit}, those past {@code steps} making no difference. */
  private static long[] args(ZoneData zone, long least, long greatest, int steps, Unit unit) {
    return args(zone, least, greatest, steps, unit, new long[NUMBERS]);
  }

  private static long[] args(
      ZoneData zone, long least, long greatest, int steps, Unit unit, long[] args) {
    requireServed(zone);
    requireWritten(steps);
    zone.toLocalArgs(least, greatest, steps, args, 0);
    for (int i = 0; i < args.length; i++) {
      boolean none = i % 2 == 1 && (i > 2 * steps || args[i] == Long.MAX_VALUE);
      args[i] = none ? Long.MAX_VALUE : Math.multiplyExact(args[i], unit.perSecond);
    }
    return args;
  }

  /** The number of steps: 0, 2 or 8. */
  public int count() {
    return count;
  }

  /** The unit of the values these are for. */
  public Unit unit() {
    return unit;
  }

  /** The least instant the steps are for. */
  public long least() {
    return least;
  }

  /** The greatest instant the steps are for. */
  public long greatest() {
    return greatest;
  }

  /** Whether the difference of any two instants of the range is a long. */
  boolean noMaskExact() {
    return greatest >= least && greatest - least >= 0;
  }
}

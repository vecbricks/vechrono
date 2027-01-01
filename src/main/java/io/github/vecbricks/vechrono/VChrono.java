/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.temporal.ChronoUnit;
import java.util.Objects;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;

/**
 * The conversions of {@code java.time} over the lanes of a vector, for a caller that knows the
 * range its values are in. Each live lane equals {@code java.time}'s answer for that lane.
 *
 * <p>A value is two words, the seconds since 1970-01-01T00:00 and the nanosecond of the second. An
 * offset is a whole number of seconds, so a conversion changes the first word alone: its methods
 * take that word, and the caller keeps the second as it is. {@code plusNanos} changes both words,
 * and has a method for each. A method with {@code Micros} in its name is for values of microseconds
 * and the nanoseconds within the microsecond. {@code splitMillis}, {@code splitMicros}, their
 * {@code Nano} forms, {@code joinMillis} and {@code joinMicros} are apart: they convert between a
 * count since the epoch and the two words.
 *
 * <p>A clock field, such as {@code getHour}, and a calendar field, such as {@code getYear}, are of
 * a local time, and read the first word alone. So they take no steps: an instant goes through
 * {@code toLocal} first.
 *
 * <p>{@code truncatedTo} changes both words, and has a method for each. It takes no steps either:
 * {@code Instant.truncatedTo} is of the seconds since the epoch and {@code
 * LocalDateTime.truncatedTo} of the local ones, by the same forms. {@code
 * ZonedDateTime.truncatedTo} is {@code toLocal}, then these, then {@code toInstantKept} with the
 * offset the value had.
 *
 * <p>A sum of calendar units, such as {@code plusDays}, is of a local time and moves whole days, so
 * it changes the first word alone. {@code ZonedDateTime}'s is {@code toLocal}, then the sum, then
 * {@code toInstantKept} with the offset the value had. To add weeks, give {@code plusDays} 7 times
 * the amount; to subtract, give a sum the negated amount. {@code Long.MIN_VALUE} is its own
 * negation, so its lane is wrong, but no local time less that many days is one {@code java.time}
 * holds. These sums have no overload for live lanes: they check nothing, so a lane that means
 * nothing does no harm, and a caller who wants it kept blends the result.
 *
 * <p>{@code until} of two local times has a form for the units that need the calendar or both
 * words. {@code daysUntil} and {@code monthsUntil} read the first words alone. For values with
 * nanoseconds of a second, give them {@code localSecond.add(secondsUntil(...))} as the end, which
 * is the end brought toward the start by what is not a whole second; {@code microsUntil} does it
 * for microseconds, where a long holds the difference of the two. A longer unit is a quotient,
 * toward zero, of one of these counts by a constant: an hour of the seconds by 3,600, a week of the
 * days by 7, a year of the months by 12. A shorter one has no form, and nor has {@code ERAS}.
 * x86 has no instruction that divides longs in a vector, but in a plain loop over the counts C2
 * makes such a division a multiplication.
 *
 * <p>A method whose name ends in {@code Nanos}, {@code plusNanos} and {@code splitNanos} aside, is
 * for values of one long of nanoseconds, which holds the years 1677 to 2262 and has no second word.
 *
 * <p>A vector of any species of 128 bits or more is taken, and one of the same species returned.
 * A lane outside the range that its steps were made for has an unspecified value; nothing is
 * checked. A lane that is not set in {@code live} keeps its input.
 *
 * <p>A method for one value throws {@code IllegalArgumentException} for a zone that is not {@link
 * ZoneData#served}, as making its steps or its table does.
 *
 * <p><b>Use it</b> in a vector loop of your own, such as a kernel of a query engine, where you know
 * the least and the greatest value of the lanes. <b>Do not use it</b> for arrays: {@link
 * InstantVector}, {@link LocalDateTimeVector} and {@link ZonedDateTimeVector} find the range,
 * choose between {@link ZoneSteps}, {@link ZoneTable} and a row at a time, check the values and
 * throw as {@code java.time} does, and {@link LocalDateVector} checks its days. Nothing here checks
 * the value of a lane.
 *
 * <p><b>Speed.</b> Over a few changes steps are faster than a table; with 128-bit vectors a table
 * can be faster than 8 steps. At 128 bits some forms from local time to instant allocate, the
 * masked ones among them. What a loop needs, such as steps, is made before it, and the measurements
 * of this class on the <a
 * href="https://github.com/vecbricks/vechrono/blob/main/bench/results/README.md">results page</a>
 * leave that out.
 *
 * {@snippet :
 * VectorSpecies<Long> species = LongVector.SPECIES_PREFERRED;
 * ZoneData zone = Zones.of(ZoneId.of("America/New_York").getRules());
 * long[] epochSecond = {1_700_000_000L, 1_710_000_000L, 1_720_000_000L};
 * long[] local = new long[epochSecond.length];
 * // The least and the greatest value of the array: at most 8 offset changes lie between them.
 * ZoneSteps steps = ZoneSteps.of(zone, 1_700_000_000L, 1_720_000_000L);
 * int i = 0;
 * for (; i < species.loopBound(local.length); i += species.length()) {
 *   LongVector second = LongVector.fromArray(species, epochSecond, i);
 *   VChrono.toLocal(second, steps).intoArray(local, i);
 * }
 * for (; i < local.length; i++) {
 *   local[i] = VChrono.toLocal(epochSecond[i], zone);
 * }
 * }
 */
public final class VChrono {

  private static final boolean MASKED_LANE_TOUCHED = Faults.is("toLocal.maskedLaneTouched");

  private static final boolean SUM_IN_EVERY_LANE = Faults.is("plusNanos.maskedLaneTouched");

  private static final boolean EPOCH_LANE_TOUCHED =
      Faults.is("epochUnits.maskedLaneTouched");
  private static final boolean FIELD_IN_EVERY_LANE = Faults.is("clock.maskedLaneTouched");

  private static final boolean DATE_IN_EVERY_LANE = Faults.is("calendar.maskedLaneTouched");

  private static final boolean DAY_SHORT = Faults.is("calendarSums.dayShort");

  private static final boolean TRUNCATED_IN_EVERY_LANE =
      Faults.is("truncatedTo.maskedLaneTouched");

  private static final long NANOS_PER_SECOND = 1_000_000_000;
  private static final long NANOS_PER_MICRO = 1000;

  private static final long SECONDS_PER_DAY = DAY_SHORT ? 86_399 : 86_400;
  private static final long MICROS_PER_DAY = 1_000_000 * SECONDS_PER_DAY;
  private static final long NANOS_PER_DAY = NANOS_PER_SECOND * SECONDS_PER_DAY;

  private VChrono() {}

  /**
   * The local time of each instant, as {@code LocalDateTime.ofInstant(instant, zone)} gives it.
   *
   * @throws IllegalArgumentException if {@code steps} is not in seconds
   */
  public static LongVector toLocal(LongVector epochSecond, ZoneSteps steps) {
    Objects.requireNonNull(epochSecond, "epochSecond");
    requireUnit(steps, ZoneSteps.Unit.SECONDS);
    return epochSecond.add(ToLocal.offset(epochSecond, steps));
  }

  /** As {@link #toLocal(LongVector, ZoneSteps)}, for the lanes set in {@code live}. */
  public static LongVector toLocal(
      LongVector epochSecond, ZoneSteps steps, VectorMask<Long> live) {
    Objects.requireNonNull(epochSecond, "epochSecond");
    requireUnit(steps, ZoneSteps.Unit.SECONDS);
    return addWhere(epochSecond, ToLocal.offset(epochSecond, steps), live);
  }

  /** As {@link #toLocal(LongVector, ZoneSteps)}, for instants and steps in microseconds. */
  public static LongVector toLocalMicros(LongVector epochMicro, ZoneSteps steps) {
    Objects.requireNonNull(epochMicro, "epochMicro");
    requireUnit(steps, ZoneSteps.Unit.MICROS);
    return epochMicro.add(ToLocal.offset(epochMicro, steps));
  }

  /** As {@link #toLocalMicros(LongVector, ZoneSteps)}, for the lanes set in {@code live}. */
  public static LongVector toLocalMicros(
      LongVector epochMicro, ZoneSteps steps, VectorMask<Long> live) {
    Objects.requireNonNull(epochMicro, "epochMicro");
    requireUnit(steps, ZoneSteps.Unit.MICROS);
    return addWhere(epochMicro, ToLocal.offset(epochMicro, steps), live);
  }

  /** As {@link #toLocal(LongVector, ZoneSteps)}, for instants and steps in nanoseconds. */
  public static LongVector toLocalNanos(LongVector epochNano, ZoneSteps steps) {
    Objects.requireNonNull(epochNano, "epochNano");
    requireUnit(steps, ZoneSteps.Unit.NANOS);
    return epochNano.add(ToLocal.offset(epochNano, steps));
  }

  /** As {@link #toLocalNanos(LongVector, ZoneSteps)}, for the lanes set in {@code live}. */
  public static LongVector toLocalNanos(
      LongVector epochNano, ZoneSteps steps, VectorMask<Long> live) {
    Objects.requireNonNull(epochNano, "epochNano");
    requireUnit(steps, ZoneSteps.Unit.NANOS);
    return addWhere(epochNano, ToLocal.offset(epochNano, steps), live);
  }

  /**
   * As {@link #toLocal(LongVector, ZoneSteps)}, by the zone's table, for instants that {@link
   * ZoneTable#covers}.
   *
   * @param scratch an array of the caller's, at least twice as long as the vector: its contents are
   *     lost
   * @throws IllegalArgumentException if {@code table} is not in seconds, or {@code scratch} is too
   *     short
   */
  public static LongVector toLocal(LongVector epochSecond, ZoneTable table, int[] scratch) {
    Objects.requireNonNull(epochSecond, "epochSecond");
    return epochSecond.add(offset(epochSecond, table, scratch, ZoneSteps.Unit.SECONDS));
  }

  /** As {@link #toLocal(LongVector, ZoneTable, int[])}, for the lanes set in {@code live}. */
  public static LongVector toLocal(
      LongVector epochSecond, ZoneTable table, int[] scratch, VectorMask<Long> live) {
    Objects.requireNonNull(epochSecond, "epochSecond");
    return addWhere(
        epochSecond, offset(epochSecond, table, scratch, ZoneSteps.Unit.SECONDS), live);
  }

  /** As {@link #toLocal(LongVector, ZoneTable, int[])}, in microseconds. */
  public static LongVector toLocalMicros(LongVector epochMicro, ZoneTable table, int[] scratch) {
    Objects.requireNonNull(epochMicro, "epochMicro");
    return epochMicro.add(offset(epochMicro, table, scratch, ZoneSteps.Unit.MICROS));
  }

  /** As {@link #toLocalMicros(LongVector, ZoneTable, int[])}, for the lanes set in {@code live}. */
  public static LongVector toLocalMicros(
      LongVector epochMicro, ZoneTable table, int[] scratch, VectorMask<Long> live) {
    Objects.requireNonNull(epochMicro, "epochMicro");
    return addWhere(epochMicro, offset(epochMicro, table, scratch, ZoneSteps.Unit.MICROS), live);
  }

  /** As {@link #toLocal(LongVector, ZoneTable, int[])}, for instants of one long of nanoseconds. */
  public static LongVector toLocalNanos(LongVector epochNano, ZoneTable table, int[] scratch) {
    Objects.requireNonNull(epochNano, "epochNano");
    return epochNano.add(offset(epochNano, table, scratch, ZoneSteps.Unit.NANOS));
  }

  /** As {@link #toLocalNanos(LongVector, ZoneTable, int[])}, for the lanes set in {@code live}. */
  public static LongVector toLocalNanos(
      LongVector epochNano, ZoneTable table, int[] scratch, VectorMask<Long> live) {
    Objects.requireNonNull(epochNano, "epochNano");
    return addWhere(epochNano, offset(epochNano, table, scratch, ZoneSteps.Unit.NANOS), live);
  }

  private static LongVector offset(
      LongVector x, ZoneTable table, int[] scratch, ZoneSteps.Unit unit) {
    Objects.requireNonNull(table, "table");
    Objects.requireNonNull(scratch, "scratch");
    if (table.unit() != unit) {
      throw new IllegalArgumentException("the table is in " + table.unit() + ", not " + unit);
    }
    return TableLookup.offset(x, table, scratch);
  }

  /** The local time of one instant in seconds, for the values left after a loop over vectors. */
  public static long toLocal(long epochSecond, ZoneData zone) {
    ZoneSteps.requireServed(zone);
    return epochSecond + zone.offsetSecondsAt(epochSecond);
  }

  /** The local time of one instant in microseconds. */
  public static long toLocalMicros(long epochMicro, ZoneData zone) {
    return toLocal(epochMicro, zone, ZoneSteps.Unit.MICROS);
  }

  /** The local time of one instant in nanoseconds. */
  public static long toLocalNanos(long epochNano, ZoneData zone) {
    return toLocal(epochNano, zone, ZoneSteps.Unit.NANOS);
  }

  private static long toLocal(long instant, ZoneData zone, ZoneSteps.Unit unit) {
    ZoneSteps.requireServed(zone);
    return instant + zone.offsetSecondsAt(ZoneSteps.second(instant, unit)) * unit.perSecond;
  }

  // ---------------------------------------------------------------------------------------------
  // A local time to its instant

  /**
   * The instant of each local time under the rule of {@code steps}: for {@link Resolve#EARLIER} as
   * {@code local.atZone(zone).toInstant()} gives it, for {@link Resolve#LATER} as {@code
   * local.atZone(zone).withLaterOffsetAtOverlap().toInstant()} does. The other rules have methods
   * of their own, {@link #toInstantGapEnd} and {@link #toInstantKept}, since a loop that chose
   * between two rules would allocate its vectors.
   *
   * @throws IllegalArgumentException if {@code steps} is for another rule, or not in seconds
   */
  public static LongVector toInstant(LongVector localSecond, LocalSteps steps) {
    Objects.requireNonNull(localSecond, "localSecond");
    requireUnit(steps, ZoneSteps.Unit.SECONDS);
    return resolve(localSecond, steps);
  }

  /** As {@link #toInstant(LongVector, LocalSteps)}, for the lanes set in {@code live}. */
  public static LongVector toInstant(
      LongVector localSecond, LocalSteps steps, VectorMask<Long> live) {
    Objects.requireNonNull(live, "live");
    return keepOthers(localSecond, toInstant(localSecond, steps), live);
  }

  /** As {@link #toInstant(LongVector, LocalSteps)}, for local times and steps in microseconds. */
  public static LongVector toInstantMicros(LongVector localMicro, LocalSteps steps) {
    Objects.requireNonNull(localMicro, "localMicro");
    requireUnit(steps, ZoneSteps.Unit.MICROS);
    return resolve(localMicro, steps);
  }

  /** As {@link #toInstantMicros(LongVector, LocalSteps)}, for the lanes set in {@code live}. */
  public static LongVector toInstantMicros(
      LongVector localMicro, LocalSteps steps, VectorMask<Long> live) {
    Objects.requireNonNull(live, "live");
    return keepOthers(localMicro, toInstantMicros(localMicro, steps), live);
  }

  /** As {@link #toInstant(LongVector, LocalSteps)}, for local times and steps in nanoseconds. */
  public static LongVector toInstantNanos(LongVector localNano, LocalSteps steps) {
    Objects.requireNonNull(localNano, "localNano");
    requireUnit(steps, ZoneSteps.Unit.NANOS);
    return resolve(localNano, steps);
  }

  /** As {@link #toInstantNanos(LongVector, LocalSteps)}, for the lanes set in {@code live}. */
  public static LongVector toInstantNanos(
      LongVector localNano, LocalSteps steps, VectorMask<Long> live) {
    Objects.requireNonNull(live, "live");
    return keepOthers(localNano, toInstantNanos(localNano, steps), live);
  }

  private static LongVector resolve(LongVector local, LocalSteps steps) {
    // The steps of LATER differ in a threshold alone.
    if (steps.rule() == Resolve.GAP_END || steps.rule() == Resolve.KEPT) {
      throw new IllegalArgumentException("toInstant does not take " + steps.rule() + ": use "
          + (steps.rule() == Resolve.KEPT ? "toInstantKept" : "toInstantGapEnd"));
    }
    return ToInstant.earlier(local, steps);
  }

  /**
   * The instant of each local time under {@link Resolve#GAP_END}: a local time in a gap is the
   * instant the gap ends, and any other is as in {@link #toInstant(LongVector, LocalSteps)} for
   * {@link Resolve#EARLIER}. The instant a gap ends is a whole second, so the caller sets the
   * second word to 0 in the lanes of {@link #insideGap}. {@code java.time} has no method of this
   * name: in a gap it is {@code rules.getTransition(local).getInstant()}, which for a midnight is
   * {@code date.atStartOfDay(zone)}.
   *
   * @throws IllegalArgumentException if {@code steps} is for another rule, or not in seconds
   */
  public static LongVector toInstantGapEnd(LongVector localSecond, LocalSteps steps) {
    Objects.requireNonNull(localSecond, "localSecond");
    requireUnit(steps, ZoneSteps.Unit.SECONDS);
    requireGapEnd("toInstantGapEnd", steps);
    return ToInstant.gapEnd(localSecond, steps);
  }

  /** As {@link #toInstantGapEnd(LongVector, LocalSteps)}, for the lanes set in {@code live}. */
  public static LongVector toInstantGapEnd(
      LongVector localSecond, LocalSteps steps, VectorMask<Long> live) {
    Objects.requireNonNull(live, "live");
    return keepOthers(localSecond, toInstantGapEnd(localSecond, steps), live);
  }

  /** As {@link #toInstantGapEnd(LongVector, LocalSteps)}, in microseconds. */
  public static LongVector toInstantGapEndMicros(LongVector localMicro, LocalSteps steps) {
    Objects.requireNonNull(localMicro, "localMicro");
    requireUnit(steps, ZoneSteps.Unit.MICROS);
    requireGapEnd("toInstantGapEnd", steps);
    return ToInstant.gapEnd(localMicro, steps);
  }

  /** The same as {@link #toInstantGapEndMicros(LongVector, LocalSteps)} for the live lanes. */
  public static LongVector toInstantGapEndMicros(
      LongVector localMicro, LocalSteps steps, VectorMask<Long> live) {
    Objects.requireNonNull(live, "live");
    return keepOthers(localMicro, toInstantGapEndMicros(localMicro, steps), live);
  }

  /** As {@link #toInstantGapEnd(LongVector, LocalSteps)}, in nanoseconds. */
  public static LongVector toInstantGapEndNanos(LongVector localNano, LocalSteps steps) {
    Objects.requireNonNull(localNano, "localNano");
    requireUnit(steps, ZoneSteps.Unit.NANOS);
    requireGapEnd("toInstantGapEnd", steps);
    return ToInstant.gapEnd(localNano, steps);
  }

  /** The same as {@link #toInstantGapEndNanos(LongVector, LocalSteps)} for the live lanes. */
  public static LongVector toInstantGapEndNanos(
      LongVector localNano, LocalSteps steps, VectorMask<Long> live) {
    Objects.requireNonNull(live, "live");
    return keepOthers(localNano, toInstantGapEndNanos(localNano, steps), live);
  }

  private static void requireGapEnd(String form, LocalSteps steps) {
    if (steps.rule() != Resolve.GAP_END) {
      throw new IllegalArgumentException(form + " takes GAP_END steps, not " + steps.rule());
    }
  }

  /**
   * The lanes whose local time is in a gap, by steps for {@link Resolve#GAP_END} in the unit of
   * {@code local}: those for which {@code rules.getTransition(local)} is a change that {@code
   * isGap()}.
   *
   * @throws IllegalArgumentException if {@code steps} is for another rule
   */
  public static VectorMask<Long> insideGap(LongVector local, LocalSteps steps) {
    Objects.requireNonNull(local, "local");
    Objects.requireNonNull(steps, "steps");
    requireGapEnd("insideGap", steps);
    return ToInstant.insideGap(local, steps);
  }

  /** The instant of one local time in seconds, under any rule but {@code KEPT}. */
  public static long toInstant(long localSecond, ZoneData zone, Resolve rule) {
    if (rule == Resolve.KEPT) {
      throw new IllegalArgumentException("toInstant does not take KEPT: use toInstantKept");
    }
    ZoneSteps.requireServed(zone);
    return zone.instantOf(rule, localSecond, 0);
  }

  /** The instant of one local time in microseconds, under any rule but {@code KEPT}. */
  public static long toInstantMicros(long localMicro, ZoneData zone, Resolve rule) {
    return toInstant(localMicro, zone, rule, ZoneSteps.Unit.MICROS);
  }

  /** The instant of one local time in nanoseconds, under any rule but {@code KEPT}. */
  public static long toInstantNanos(long localNano, ZoneData zone, Resolve rule) {
    return toInstant(localNano, zone, rule, ZoneSteps.Unit.NANOS);
  }

  private static long toInstant(long local, ZoneData zone, Resolve rule, ZoneSteps.Unit unit) {
    ZoneSteps.requireServed(zone);
    long second = ZoneSteps.second(local, unit);
    boolean toEnd = rule == Resolve.GAP_END && zone.insideGap(second);
    return inUnit(toInstant(second, zone, rule), toEnd ? 0 : local, unit);
  }

  /** The value whose second is {@code second} and whose part of a second is that of {@code of}. */
  private static long inUnit(long second, long of, ZoneSteps.Unit unit) {
    return second * unit.perSecond + Math.floorMod(of, unit.perSecond);
  }

  /**
   * The instant of each local time, as {@code ZonedDateTime.ofLocal(local, zone, kept)} gives it:
   * in an overlap, an offset that is one of its two is kept, and any other value is no preference.
   * The local time changes by an offset alone, so the caller's second word stays as it is.
   *
   * @param keptOffset the offset each lane had, in seconds: its local time less its instant
   * @throws IllegalArgumentException if {@code steps} is not for {@link Resolve#KEPT}, or not in
   *     seconds
   */
  public static LongVector toInstantKept(
      LongVector localSecond, LongVector keptOffset, LocalSteps steps) {
    Objects.requireNonNull(localSecond, "localSecond");
    requireUnit(steps, ZoneSteps.Unit.SECONDS);
    return resolveKept(localSecond, keptOffset, steps);
  }

  /** As the form with no mask, for the lanes set in {@code live}. */
  public static LongVector toInstantKept(
      LongVector localSecond, LongVector keptOffset, LocalSteps steps, VectorMask<Long> live) {
    Objects.requireNonNull(live, "live");
    return keepOthers(localSecond, toInstantKept(localSecond, keptOffset, steps), live);
  }

  /** As {@code toInstantKept}, with local times, offsets and steps in microseconds. */
  public static LongVector toInstantKeptMicros(
      LongVector localMicro, LongVector keptOffset, LocalSteps steps) {
    Objects.requireNonNull(localMicro, "localMicro");
    requireUnit(steps, ZoneSteps.Unit.MICROS);
    return resolveKept(localMicro, keptOffset, steps);
  }

  /** As the form with no mask, for the lanes set in {@code live}. */
  public static LongVector toInstantKeptMicros(
      LongVector localMicro, LongVector keptOffset, LocalSteps steps, VectorMask<Long> live) {
    Objects.requireNonNull(live, "live");
    return keepOthers(localMicro, toInstantKeptMicros(localMicro, keptOffset, steps), live);
  }

  /** As {@code toInstantKept}, with local times, offsets and steps in nanoseconds. */
  public static LongVector toInstantKeptNanos(
      LongVector localNano, LongVector keptOffset, LocalSteps steps) {
    Objects.requireNonNull(localNano, "localNano");
    requireUnit(steps, ZoneSteps.Unit.NANOS);
    return resolveKept(localNano, keptOffset, steps);
  }

  /** As the form with no mask, for the lanes set in {@code live}. */
  public static LongVector toInstantKeptNanos(
      LongVector localNano, LongVector keptOffset, LocalSteps steps, VectorMask<Long> live) {
    Objects.requireNonNull(live, "live");
    return keepOthers(localNano, toInstantKeptNanos(localNano, keptOffset, steps), live);
  }

  private static LongVector resolveKept(
      LongVector local, LongVector keptOffset, LocalSteps steps) {
    Objects.requireNonNull(keptOffset, "keptOffset");
    if (steps.rule() != Resolve.KEPT) {
      throw new IllegalArgumentException("toInstantKept takes KEPT, not " + steps.rule());
    }
    return ToInstant.kept(local, keptOffset, steps);
  }

  /** The instant of one local time in seconds that had the offset {@code keptOffset}. */
  public static long toInstantKept(long localSecond, long keptOffset, ZoneData zone) {
    ZoneSteps.requireServed(zone);
    return zone.instantOf(Resolve.KEPT, localSecond, keptOffset);
  }

  /** As {@link #toInstantKept(long, long, ZoneData)}, with both values in microseconds. */
  public static long toInstantKeptMicros(long localMicro, long keptOffset, ZoneData zone) {
    return toInstantKept(localMicro, keptOffset, zone, ZoneSteps.Unit.MICROS);
  }

  /** As {@link #toInstantKept(long, long, ZoneData)}, with both values in nanoseconds. */
  public static long toInstantKeptNanos(long localNano, long keptOffset, ZoneData zone) {
    return toInstantKept(localNano, keptOffset, zone, ZoneSteps.Unit.NANOS);
  }

  private static long toInstantKept(
      long local, long keptOffset, ZoneData zone, ZoneSteps.Unit unit) {
    ZoneSteps.requireServed(zone);
    Resolve rule = keptOffset % unit.perSecond == 0 ? Resolve.KEPT : Resolve.EARLIER;
    long second =
        zone.instantOf(rule, ZoneSteps.second(local, unit), keptOffset / unit.perSecond);
    return inUnit(second, local, unit);
  }

  // ---------------------------------------------------------------------------------------------
  // Adding a delta

  /**
   * The seconds of {@code instant.plusNanos(delta)}, or of a local time's. {@link #plusNanosNano}
   * gives the other word of the sum. The delta is two words as the value is, so -1 nanosecond is
   * {@code (-1, 999_999_999)}: {@code Math.floorDiv} and {@code Math.floorMod} by 10^9 split a
   * count.
   *
   * <p>Both nanosecond words must be from 0 to 999,999,999. A sum outside the range of {@code long}
   * is unspecified.
   */
  public static LongVector plusNanos(LongVector epochSecond, LongVector nano,
      LongVector deltaSeconds, LongVector deltaNano) {
    Objects.requireNonNull(epochSecond, "epochSecond");
    return firstOfSum(epochSecond, nano, deltaSeconds, deltaNano, NANOS_PER_SECOND);
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector plusNanos(LongVector epochSecond, LongVector nano,
      LongVector deltaSeconds, LongVector deltaNano, VectorMask<Long> live) {
    return whereLive(epochSecond, plusNanos(epochSecond, nano, deltaSeconds, deltaNano), live);
  }

  /** The nanosecond of the second of the sum that {@link #plusNanos} gives the seconds of. */
  public static LongVector plusNanosNano(LongVector nano, LongVector deltaNano) {
    return secondOfSum(nano, deltaNano, NANOS_PER_SECOND);
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector plusNanosNano(
      LongVector nano, LongVector deltaNano, VectorMask<Long> live) {
    return whereLive(nano, plusNanosNano(nano, deltaNano), live);
  }

  /**
   * As {@link #plusNanos}, for words of microseconds. The second words are the nanoseconds within
   * the microsecond, from 0 to 999, and a count of nanoseconds is split by 1000.
   */
  public static LongVector plusNanosMicros(LongVector epochMicro, LongVector nano,
      LongVector deltaMicros, LongVector deltaNano) {
    Objects.requireNonNull(epochMicro, "epochMicro");
    return firstOfSum(epochMicro, nano, deltaMicros, deltaNano, NANOS_PER_MICRO);
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector plusNanosMicros(LongVector epochMicro, LongVector nano,
      LongVector deltaMicros, LongVector deltaNano, VectorMask<Long> live) {
    return whereLive(
        epochMicro, plusNanosMicros(epochMicro, nano, deltaMicros, deltaNano), live);
  }

  /** The nanoseconds within the microsecond of the sum of {@link #plusNanosMicros}. */
  public static LongVector plusNanosMicrosNano(LongVector nano, LongVector deltaNano) {
    return secondOfSum(nano, deltaNano, NANOS_PER_MICRO);
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector plusNanosMicrosNano(
      LongVector nano, LongVector deltaNano, VectorMask<Long> live) {
    return whereLive(nano, plusNanosMicrosNano(nano, deltaNano), live);
  }

  /**
   * The sum of values and deltas of one long of nanoseconds each, as {@code
   * instant.plusNanos(delta)} gives it. A sum outside the range of {@code
   * long} is unspecified.
   */
  public static LongVector plusNanosOneLong(LongVector epochNano, LongVector deltaNanos) {
    Objects.requireNonNull(epochNano, "epochNano");
    Objects.requireNonNull(deltaNanos, "deltaNanos");
    return epochNano.add(deltaNanos);
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector plusNanosOneLong(
      LongVector epochNano, LongVector deltaNanos, VectorMask<Long> live) {
    return whereLive(epochNano, plusNanosOneLong(epochNano, deltaNanos), live);
  }

  /**
   * The whole seconds of a count of nanoseconds, {@code Math.floorDiv(nanos, 1_000_000_000L)}, over
   * every long. With {@link #splitNanosNano} it makes the two words of a delta, or of a value, from
   * a count.
   */
  public static LongVector splitNanos(LongVector nanos) {
    Objects.requireNonNull(nanos, "nanos");
    return SplitNanos.second(nanos);
  }

  /**
   * The nanosecond of the second, {@code Math.floorMod(nanos, 1_000_000_000L)}, given the seconds
   * that {@link #splitNanos} makes of the same count.
   */
  public static LongVector splitNanosNano(LongVector nanos, LongVector second) {
    Objects.requireNonNull(nanos, "nanos");
    Objects.requireNonNull(second, "second");
    return SplitNanos.nano(nanos, second);
  }

  // ---------------------------------------------------------------------------------------------
  // Milliseconds and microseconds since the epoch

  /**
   * The seconds of each count of milliseconds, any long: {@code
   * Instant.ofEpochMilli(millis).getEpochSecond()}.
   */
  public static LongVector splitMillis(LongVector millis) {
    Objects.requireNonNull(millis, "millis");
    return EpochUnits.secondOfMillis(millis);
  }

  /** As {@link #splitMillis(LongVector)}, for the lanes set in {@code live}. */
  public static LongVector splitMillis(LongVector millis, VectorMask<Long> live) {
    return epochWhere(millis, splitMillis(millis), live);
  }

  /**
   * The nanosecond of the second of each count of milliseconds, {@code second} being what {@link
   * #splitMillis} gives of it.
   */
  public static LongVector splitMillisNano(LongVector millis, LongVector second) {
    Objects.requireNonNull(millis, "millis");
    Objects.requireNonNull(second, "second");
    return EpochUnits.nanoOfMillis(millis, second);
  }

  /** As {@link #splitMillisNano(LongVector, LongVector)}, for the lanes set in {@code live}. */
  public static LongVector splitMillisNano(
      LongVector millis, LongVector second, VectorMask<Long> live) {
    return epochWhere(millis, splitMillisNano(millis, second), live);
  }

  /** As {@link #splitMillis(LongVector)}, for a count of microseconds. */
  public static LongVector splitMicros(LongVector micros) {
    Objects.requireNonNull(micros, "micros");
    return EpochUnits.secondOfMicros(micros);
  }

  /** As {@link #splitMicros(LongVector)}, for the lanes set in {@code live}. */
  public static LongVector splitMicros(LongVector micros, VectorMask<Long> live) {
    return epochWhere(micros, splitMicros(micros), live);
  }

  /** As {@link #splitMillisNano(LongVector, LongVector)}, for a count of microseconds. */
  public static LongVector splitMicrosNano(LongVector micros, LongVector second) {
    Objects.requireNonNull(micros, "micros");
    Objects.requireNonNull(second, "second");
    return EpochUnits.nanoOfMicros(micros, second);
  }

  /** As {@link #splitMicrosNano(LongVector, LongVector)}, for the lanes set in {@code live}. */
  public static LongVector splitMicrosNano(
      LongVector micros, LongVector second, VectorMask<Long> live) {
    return epochWhere(micros, splitMicrosNano(micros, second), live);
  }

  /**
   * The milliseconds since the epoch of each instant, rounded down, as {@code
   * Instant.toEpochMilli} gives them, with {@code nano} from 0 to 999,999,999. A lane is the count
   * modulo 2^64, so it is the count wherever that is a long. Nothing is thrown where it is not.
   */
  public static LongVector joinMillis(LongVector epochSecond, LongVector nano) {
    Objects.requireNonNull(epochSecond, "epochSecond");
    Objects.requireNonNull(nano, "nano");
    return EpochUnits.millis(epochSecond, nano);
  }

  /** As {@link #joinMillis(LongVector, LongVector)}, for the lanes set in {@code live}. */
  public static LongVector joinMillis(
      LongVector epochSecond, LongVector nano, VectorMask<Long> live) {
    return epochWhere(epochSecond, joinMillis(epochSecond, nano), live);
  }

  /**
   * As {@link #joinMillis(LongVector, LongVector)}, in microseconds, as {@link
   * InstantVector#toEpochMicros()} gives them.
   */
  public static LongVector joinMicros(LongVector epochSecond, LongVector nano) {
    Objects.requireNonNull(epochSecond, "epochSecond");
    Objects.requireNonNull(nano, "nano");
    return EpochUnits.micros(epochSecond, nano);
  }

  /** As {@link #joinMicros(LongVector, LongVector)}, for the lanes set in {@code live}. */
  public static LongVector joinMicros(
      LongVector epochSecond, LongVector nano, VectorMask<Long> live) {
    return epochWhere(epochSecond, joinMicros(epochSecond, nano), live);
  }

  private static LongVector firstOfSum(LongVector first, LongVector nano, LongVector delta,
      LongVector deltaNano, long unit) {
    Objects.requireNonNull(nano, "nano");
    Objects.requireNonNull(delta, unit == NANOS_PER_SECOND ? "deltaSeconds" : "deltaMicros");
    Objects.requireNonNull(deltaNano, "deltaNano");
    return PlusNanos.first(first, nano, delta, deltaNano, unit);
  }

  private static LongVector secondOfSum(LongVector nano, LongVector deltaNano, long unit) {
    Objects.requireNonNull(nano, "nano");
    Objects.requireNonNull(deltaNano, "deltaNano");
    return PlusNanos.second(nano, deltaNano, unit);
  }

  private static LongVector whereLive(
      LongVector input, LongVector result, VectorMask<Long> live) {
    Objects.requireNonNull(live, "live");
    return SUM_IN_EVERY_LANE ? result : keepOthers(input, result, live);
  }

  // ---------------------------------------------------------------------------------------------
  // The clock fields

  /**
   * The hour of the day, 0 to 23, of each local time, as {@code LocalDateTime.getHour()}
   * gives it for the seconds since 1970-01-01T00:00 of the local time. Every second that {@code
   * LocalDateTime} holds is taken; a lane past them has an unspecified value.
   */
  public static LongVector getHour(LongVector localSecond) {
    Objects.requireNonNull(localSecond, "localSecond");
    return ClockFields.hour(ClockFields.secondOfDay(localSecond));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getHour(LongVector localSecond, VectorMask<Long> live) {
    return whereLiveField(localSecond, getHour(localSecond), live);
  }

  /** As {@link #getHour(LongVector)}, for microseconds. Every long is taken. */
  public static LongVector getHourMicros(LongVector localMicro) {
    Objects.requireNonNull(localMicro, "localMicro");
    return ClockFields.hourMicros(localMicro);
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getHourMicros(LongVector localMicro, VectorMask<Long> live) {
    return whereLiveField(localMicro, getHourMicros(localMicro), live);
  }

  /** As {@link #getHour(LongVector)}, for one long of nanoseconds. Every long is taken. */
  public static LongVector getHourNanos(LongVector localNano) {
    Objects.requireNonNull(localNano, "localNano");
    return ClockFields.hourNanoOfDay(ClockFields.nanoOfDay(localNano));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getHourNanos(LongVector localNano, VectorMask<Long> live) {
    return whereLiveField(localNano, getHourNanos(localNano), live);
  }

  /**
   * The minute of the hour, 0 to 59, of each local time, as {@code LocalDateTime.getMinute()}
   * gives it for the seconds since 1970-01-01T00:00 of the local time. Every second that {@code
   * LocalDateTime} holds is taken; a lane past them has an unspecified value.
   */
  public static LongVector getMinute(LongVector localSecond) {
    Objects.requireNonNull(localSecond, "localSecond");
    return ClockFields.minute(ClockFields.secondOfDay(localSecond));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getMinute(LongVector localSecond, VectorMask<Long> live) {
    return whereLiveField(localSecond, getMinute(localSecond), live);
  }

  /** As {@link #getMinute(LongVector)}, for microseconds. Every long is taken. */
  public static LongVector getMinuteMicros(LongVector localMicro) {
    Objects.requireNonNull(localMicro, "localMicro");
    return ClockFields.minuteMicros(localMicro);
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getMinuteMicros(LongVector localMicro, VectorMask<Long> live) {
    return whereLiveField(localMicro, getMinuteMicros(localMicro), live);
  }

  /** As {@link #getMinute(LongVector)}, for one long of nanoseconds. Every long is taken. */
  public static LongVector getMinuteNanos(LongVector localNano) {
    Objects.requireNonNull(localNano, "localNano");
    return ClockFields.minuteNanoOfDay(ClockFields.nanoOfDay(localNano));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getMinuteNanos(LongVector localNano, VectorMask<Long> live) {
    return whereLiveField(localNano, getMinuteNanos(localNano), live);
  }

  /**
   * The second of the minute, 0 to 59, of each local time, as {@code LocalDateTime.getSecond()}
   * gives it for the seconds since 1970-01-01T00:00 of the local time. Every second that {@code
   * LocalDateTime} holds is taken; a lane past them has an unspecified value.
   */
  public static LongVector getSecond(LongVector localSecond) {
    Objects.requireNonNull(localSecond, "localSecond");
    return ClockFields.second(ClockFields.secondOfDay(localSecond));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getSecond(LongVector localSecond, VectorMask<Long> live) {
    return whereLiveField(localSecond, getSecond(localSecond), live);
  }

  /** As {@link #getSecond(LongVector)}, for microseconds. Every long is taken. */
  public static LongVector getSecondMicros(LongVector localMicro) {
    Objects.requireNonNull(localMicro, "localMicro");
    return ClockFields.secondMicros(localMicro);
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getSecondMicros(LongVector localMicro, VectorMask<Long> live) {
    return whereLiveField(localMicro, getSecondMicros(localMicro), live);
  }

  /** As {@link #getSecond(LongVector)}, for one long of nanoseconds. Every long is taken. */
  public static LongVector getSecondNanos(LongVector localNano) {
    Objects.requireNonNull(localNano, "localNano");
    return ClockFields.secondNanoOfDay(ClockFields.nanoOfDay(localNano));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getSecondNanos(LongVector localNano, VectorMask<Long> live) {
    return whereLiveField(localNano, getSecondNanos(localNano), live);
  }

  private static LongVector whereLiveField(
      LongVector input, LongVector result, VectorMask<Long> live) {
    Objects.requireNonNull(live, "live");
    return FIELD_IN_EVERY_LANE ? result : keepOthers(input, result, live);
  }

  // ---------------------------------------------------------------------------------------------
  // The calendar fields

  /**
   * The days since 1970-01-01 of each local time, as {@code
   * LocalDateTime.toLocalDate().toEpochDay()} gives them, for the seconds since 1970-01-01T00:00 of
   * the local time. Every second that {@code LocalDateTime} holds is taken; a lane past them has an
   * unspecified value.
   */
  public static LongVector epochDay(LongVector localSecond) {
    Objects.requireNonNull(localSecond, "localSecond");
    return ClockFields.day(localSecond);
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector epochDay(LongVector localSecond, VectorMask<Long> live) {
    return whereLiveDate(localSecond, epochDay(localSecond), live);
  }

  /** As {@link #epochDay(LongVector)}, for microseconds. Every long is taken. */
  public static LongVector epochDayMicros(LongVector localMicro) {
    Objects.requireNonNull(localMicro, "localMicro");
    return ClockFields.dayMicros(localMicro);
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector epochDayMicros(LongVector localMicro, VectorMask<Long> live) {
    return whereLiveDate(localMicro, epochDayMicros(localMicro), live);
  }

  /** As {@link #epochDay(LongVector)}, for one long of nanoseconds. Every long is taken. */
  public static LongVector epochDayNanos(LongVector localNano) {
    Objects.requireNonNull(localNano, "localNano");
    return ClockFields.dayNanos(localNano);
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector epochDayNanos(LongVector localNano, VectorMask<Long> live) {
    return whereLiveDate(localNano, epochDayNanos(localNano), live);
  }

  /**
   * The year of each local time, as {@code LocalDateTime.getYear()} gives it, for the seconds since
   * 1970-01-01T00:00 of the local time. Every second that {@code LocalDateTime} holds is taken; a
   * lane past them has an unspecified value.
   */
  public static LongVector getYear(LongVector localSecond) {
    Objects.requireNonNull(localSecond, "localSecond");
    return CalendarFields.year(ClockFields.day(localSecond));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getYear(LongVector localSecond, VectorMask<Long> live) {
    return whereLiveDate(localSecond, getYear(localSecond), live);
  }

  /** As {@link #getYear(LongVector)}, for microseconds. Every long is taken. */
  public static LongVector getYearMicros(LongVector localMicro) {
    Objects.requireNonNull(localMicro, "localMicro");
    return CalendarFields.year(ClockFields.dayMicros(localMicro));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getYearMicros(LongVector localMicro, VectorMask<Long> live) {
    return whereLiveDate(localMicro, getYearMicros(localMicro), live);
  }

  /** As {@link #getYear(LongVector)}, for one long of nanoseconds. Every long is taken. */
  public static LongVector getYearNanos(LongVector localNano) {
    Objects.requireNonNull(localNano, "localNano");
    return CalendarFields.year(ClockFields.dayNanos(localNano));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getYearNanos(LongVector localNano, VectorMask<Long> live) {
    return whereLiveDate(localNano, getYearNanos(localNano), live);
  }

  /**
   * The month of the year, 1 to 12, as {@code LocalDateTime.getMonthValue()} gives it, of each
   * local time, for the seconds since 1970-01-01T00:00 of the local time. Every second that {@code
   * LocalDateTime} holds is taken; a lane past them has an unspecified value.
   */
  public static LongVector getMonthValue(LongVector localSecond) {
    Objects.requireNonNull(localSecond, "localSecond");
    return CalendarFields.month(ClockFields.day(localSecond));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getMonthValue(LongVector localSecond, VectorMask<Long> live) {
    return whereLiveDate(localSecond, getMonthValue(localSecond), live);
  }

  /** As {@link #getMonthValue(LongVector)}, for microseconds. Every long is taken. */
  public static LongVector getMonthValueMicros(LongVector localMicro) {
    Objects.requireNonNull(localMicro, "localMicro");
    return CalendarFields.month(ClockFields.dayMicros(localMicro));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getMonthValueMicros(LongVector localMicro, VectorMask<Long> live) {
    return whereLiveDate(localMicro, getMonthValueMicros(localMicro), live);
  }

  /** As {@link #getMonthValue(LongVector)}, for one long of nanoseconds. Every long is taken. */
  public static LongVector getMonthValueNanos(LongVector localNano) {
    Objects.requireNonNull(localNano, "localNano");
    return CalendarFields.month(ClockFields.dayNanos(localNano));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getMonthValueNanos(LongVector localNano, VectorMask<Long> live) {
    return whereLiveDate(localNano, getMonthValueNanos(localNano), live);
  }

  /**
   * The day of the month, 1 to 31, as {@code LocalDateTime.getDayOfMonth()} gives it, of each local
   * time, for the seconds since 1970-01-01T00:00 of the local time. Every second that {@code
   * LocalDateTime} holds is taken; a lane past them has an unspecified value.
   */
  public static LongVector getDayOfMonth(LongVector localSecond) {
    Objects.requireNonNull(localSecond, "localSecond");
    return CalendarFields.dayOfMonth(ClockFields.day(localSecond));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getDayOfMonth(LongVector localSecond, VectorMask<Long> live) {
    return whereLiveDate(localSecond, getDayOfMonth(localSecond), live);
  }

  /** As {@link #getDayOfMonth(LongVector)}, for microseconds. Every long is taken. */
  public static LongVector getDayOfMonthMicros(LongVector localMicro) {
    Objects.requireNonNull(localMicro, "localMicro");
    return CalendarFields.dayOfMonth(ClockFields.dayMicros(localMicro));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getDayOfMonthMicros(LongVector localMicro, VectorMask<Long> live) {
    return whereLiveDate(localMicro, getDayOfMonthMicros(localMicro), live);
  }

  /** As {@link #getDayOfMonth(LongVector)}, for one long of nanoseconds. Every long is taken. */
  public static LongVector getDayOfMonthNanos(LongVector localNano) {
    Objects.requireNonNull(localNano, "localNano");
    return CalendarFields.dayOfMonth(ClockFields.dayNanos(localNano));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getDayOfMonthNanos(LongVector localNano, VectorMask<Long> live) {
    return whereLiveDate(localNano, getDayOfMonthNanos(localNano), live);
  }

  /**
   * The day of the year, 1 to 366, of each local time, as {@code LocalDateTime.getDayOfYear()}
   * gives it, for the seconds since 1970-01-01T00:00 of the local time. Every second that {@code
   * LocalDateTime} holds is taken; a lane past them has an unspecified value.
   */
  public static LongVector getDayOfYear(LongVector localSecond) {
    Objects.requireNonNull(localSecond, "localSecond");
    return CalendarFields.dayOfYear(ClockFields.day(localSecond));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getDayOfYear(LongVector localSecond, VectorMask<Long> live) {
    return whereLiveDate(localSecond, getDayOfYear(localSecond), live);
  }

  /** As {@link #getDayOfYear(LongVector)}, for microseconds. Every long is taken. */
  public static LongVector getDayOfYearMicros(LongVector localMicro) {
    Objects.requireNonNull(localMicro, "localMicro");
    return CalendarFields.dayOfYear(ClockFields.dayMicros(localMicro));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getDayOfYearMicros(LongVector localMicro, VectorMask<Long> live) {
    return whereLiveDate(localMicro, getDayOfYearMicros(localMicro), live);
  }

  /** As {@link #getDayOfYear(LongVector)}, for one long of nanoseconds. Every long is taken. */
  public static LongVector getDayOfYearNanos(LongVector localNano) {
    Objects.requireNonNull(localNano, "localNano");
    return CalendarFields.dayOfYear(ClockFields.dayNanos(localNano));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector getDayOfYearNanos(LongVector localNano, VectorMask<Long> live) {
    return whereLiveDate(localNano, getDayOfYearNanos(localNano), live);
  }

  /**
   * The day of the week, 1 for Monday to 7 for Sunday, as {@code
   * LocalDateTime.getDayOfWeek().getValue()} gives it, of each local time, for the seconds since
   * 1970-01-01T00:00 of the local time. Every second that {@code LocalDateTime} holds is taken; a
   * lane past them has an unspecified value.
   */
  public static LongVector dayOfWeek(LongVector localSecond) {
    Objects.requireNonNull(localSecond, "localSecond");
    return CalendarFields.dayOfWeek(ClockFields.day(localSecond));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector dayOfWeek(LongVector localSecond, VectorMask<Long> live) {
    return whereLiveDate(localSecond, dayOfWeek(localSecond), live);
  }

  /** As {@link #dayOfWeek(LongVector)}, for microseconds. Every long is taken. */
  public static LongVector dayOfWeekMicros(LongVector localMicro) {
    Objects.requireNonNull(localMicro, "localMicro");
    return CalendarFields.dayOfWeek(ClockFields.dayMicros(localMicro));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector dayOfWeekMicros(LongVector localMicro, VectorMask<Long> live) {
    return whereLiveDate(localMicro, dayOfWeekMicros(localMicro), live);
  }

  /** As {@link #dayOfWeek(LongVector)}, for one long of nanoseconds. Every long is taken. */
  public static LongVector dayOfWeekNanos(LongVector localNano) {
    Objects.requireNonNull(localNano, "localNano");
    return CalendarFields.dayOfWeek(ClockFields.dayNanos(localNano));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector dayOfWeekNanos(LongVector localNano, VectorMask<Long> live) {
    return whereLiveDate(localNano, dayOfWeekNanos(localNano), live);
  }

  /**
   * The quarter of the year, 1 to 4, as {@code LocalDateTime.get(IsoFields.QUARTER_OF_YEAR)}
   * gives it, of each local time, for the seconds since 1970-01-01T00:00 of the local time. Every
   * second that {@code LocalDateTime} holds is taken; a lane past them has an unspecified value.
   */
  public static LongVector quarterOfYear(LongVector localSecond) {
    Objects.requireNonNull(localSecond, "localSecond");
    return CalendarFields.quarterOfYear(ClockFields.day(localSecond));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector quarterOfYear(LongVector localSecond, VectorMask<Long> live) {
    return whereLiveDate(localSecond, quarterOfYear(localSecond), live);
  }

  /** As {@link #quarterOfYear(LongVector)}, for microseconds. Every long is taken. */
  public static LongVector quarterOfYearMicros(LongVector localMicro) {
    Objects.requireNonNull(localMicro, "localMicro");
    return CalendarFields.quarterOfYear(ClockFields.dayMicros(localMicro));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector quarterOfYearMicros(LongVector localMicro, VectorMask<Long> live) {
    return whereLiveDate(localMicro, quarterOfYearMicros(localMicro), live);
  }

  /** As {@link #quarterOfYear(LongVector)}, for one long of nanoseconds. Every long is taken. */
  public static LongVector quarterOfYearNanos(LongVector localNano) {
    Objects.requireNonNull(localNano, "localNano");
    return CalendarFields.quarterOfYear(ClockFields.dayNanos(localNano));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector quarterOfYearNanos(LongVector localNano, VectorMask<Long> live) {
    return whereLiveDate(localNano, quarterOfYearNanos(localNano), live);
  }

  /**
   * The week of the ISO week-based year, 1 to 53, as {@code
   * LocalDateTime.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)} gives it, of each local time, for the
   * seconds since 1970-01-01T00:00 of the local time. Every second that {@code LocalDateTime}
   * holds is taken; a lane past them has an unspecified value.
   */
  public static LongVector weekOfWeekBasedYear(LongVector localSecond) {
    Objects.requireNonNull(localSecond, "localSecond");
    return CalendarFields.weekOfWeekBasedYear(ClockFields.day(localSecond));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector weekOfWeekBasedYear(LongVector localSecond, VectorMask<Long> live) {
    return whereLiveDate(localSecond, weekOfWeekBasedYear(localSecond), live);
  }

  /** As {@link #weekOfWeekBasedYear(LongVector)}, for microseconds. Every long is taken. */
  public static LongVector weekOfWeekBasedYearMicros(LongVector localMicro) {
    Objects.requireNonNull(localMicro, "localMicro");
    return CalendarFields.weekOfWeekBasedYear(ClockFields.dayMicros(localMicro));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector weekOfWeekBasedYearMicros(LongVector localMicro, VectorMask<Long> live) {
    return whereLiveDate(localMicro, weekOfWeekBasedYearMicros(localMicro), live);
  }

  /**
   * As {@link #weekOfWeekBasedYear(LongVector)}, for one long of nanoseconds. Every long is
   * taken.
   */
  public static LongVector weekOfWeekBasedYearNanos(LongVector localNano) {
    Objects.requireNonNull(localNano, "localNano");
    return CalendarFields.weekOfWeekBasedYear(ClockFields.dayNanos(localNano));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector weekOfWeekBasedYearNanos(LongVector localNano, VectorMask<Long> live) {
    return whereLiveDate(localNano, weekOfWeekBasedYearNanos(localNano), live);
  }

  /**
   * The ISO week-based year, as {@code LocalDateTime.get(IsoFields.WEEK_BASED_YEAR)} gives it, of
   * each local time, for the seconds since 1970-01-01T00:00 of the local time. Every second that
   * {@code LocalDateTime} holds is taken; a lane past them has an unspecified value.
   */
  public static LongVector weekBasedYear(LongVector localSecond) {
    Objects.requireNonNull(localSecond, "localSecond");
    return CalendarFields.weekBasedYear(ClockFields.day(localSecond));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector weekBasedYear(LongVector localSecond, VectorMask<Long> live) {
    return whereLiveDate(localSecond, weekBasedYear(localSecond), live);
  }

  /** As {@link #weekBasedYear(LongVector)}, for microseconds. Every long is taken. */
  public static LongVector weekBasedYearMicros(LongVector localMicro) {
    Objects.requireNonNull(localMicro, "localMicro");
    return CalendarFields.weekBasedYear(ClockFields.dayMicros(localMicro));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector weekBasedYearMicros(LongVector localMicro, VectorMask<Long> live) {
    return whereLiveDate(localMicro, weekBasedYearMicros(localMicro), live);
  }

  /** As {@link #weekBasedYear(LongVector)}, for one long of nanoseconds. Every long is taken. */
  public static LongVector weekBasedYearNanos(LongVector localNano) {
    Objects.requireNonNull(localNano, "localNano");
    return CalendarFields.weekBasedYear(ClockFields.dayNanos(localNano));
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector weekBasedYearNanos(LongVector localNano, VectorMask<Long> live) {
    return whereLiveDate(localNano, weekBasedYearNanos(localNano), live);
  }

  private static LongVector whereLiveDate(
      LongVector input, LongVector result, VectorMask<Long> live) {
    Objects.requireNonNull(live, "live");
    return DATE_IN_EVERY_LANE ? result : keepOthers(input, result, live);
  }

  // ---------------------------------------------------------------------------------------------
  // The calendar sums

  /**
   * The seconds of {@code LocalDateTime.plusDays(days)} of each local time, for the seconds since
   * 1970-01-01T00:00 of the local time. The nanosecond of the second stays as it is, so it has no
   * form. Nothing is checked: a lane whose result {@code LocalDateTime} cannot hold is
   * unspecified. The notes on calendar sums at {@link VChrono} say how to add weeks and subtract.
   */
  public static LongVector plusDays(LongVector localSecond, long days) {
    Objects.requireNonNull(localSecond, "localSecond");
    return localSecond.add(days * SECONDS_PER_DAY);
  }

  /** As {@link #plusDays(LongVector, long)}, with an amount for each lane. */
  public static LongVector plusDays(LongVector localSecond, LongVector days) {
    Objects.requireNonNull(localSecond, "localSecond");
    Objects.requireNonNull(days, "days");
    return localSecond.add(days.mul(SECONDS_PER_DAY));
  }

  /**
   * As {@link #plusDays(LongVector, long)}, for microseconds. A lane is unspecified where no long
   * holds the result.
   */
  public static LongVector plusDaysMicros(LongVector localMicro, long days) {
    Objects.requireNonNull(localMicro, "localMicro");
    return localMicro.add(days * MICROS_PER_DAY);
  }

  /** As {@link #plusDaysMicros(LongVector, long)}, with an amount for each lane. */
  public static LongVector plusDaysMicros(LongVector localMicro, LongVector days) {
    Objects.requireNonNull(localMicro, "localMicro");
    Objects.requireNonNull(days, "days");
    return localMicro.add(days.mul(MICROS_PER_DAY));
  }

  /** As {@link #plusDaysMicros(LongVector, long)}, for one long of nanoseconds. */
  public static LongVector plusDaysNanos(LongVector localNano, long days) {
    Objects.requireNonNull(localNano, "localNano");
    return localNano.add(days * NANOS_PER_DAY);
  }

  /** As {@link #plusDaysNanos(LongVector, long)}, with an amount for each lane. */
  public static LongVector plusDaysNanos(LongVector localNano, LongVector days) {
    Objects.requireNonNull(localNano, "localNano");
    Objects.requireNonNull(days, "days");
    return localNano.add(days.mul(NANOS_PER_DAY));
  }

  /**
   * As {@link #plusDays(LongVector, long)}, for {@code LocalDateTime.plusMonths(months)}. A day
   * past the end of the month it comes to becomes that month's last, as {@code java.time} has it.
   */
  public static LongVector plusMonths(LongVector localSecond, long months) {
    Objects.requireNonNull(localSecond, "localSecond");
    return plusMonths(localSecond, localSecond.broadcast(months));
  }

  /** As {@link #plusMonths(LongVector, long)}, with an amount for each lane. */
  public static LongVector plusMonths(LongVector localSecond, LongVector months) {
    Objects.requireNonNull(localSecond, "localSecond");
    Objects.requireNonNull(months, "months");
    LongVector moved = CalendarSums.months(ClockFields.day(localSecond), months);
    return localSecond.add(moved.mul(SECONDS_PER_DAY));
  }

  /**
   * As {@link #plusMonths(LongVector, long)}, for microseconds. A lane is unspecified where no long
   * holds the result.
   */
  public static LongVector plusMonthsMicros(LongVector localMicro, long months) {
    Objects.requireNonNull(localMicro, "localMicro");
    return plusMonthsMicros(localMicro, localMicro.broadcast(months));
  }

  /** As {@link #plusMonthsMicros(LongVector, long)}, with an amount for each lane. */
  public static LongVector plusMonthsMicros(LongVector localMicro, LongVector months) {
    Objects.requireNonNull(localMicro, "localMicro");
    Objects.requireNonNull(months, "months");
    LongVector moved = CalendarSums.months(ClockFields.dayMicros(localMicro), months);
    return localMicro.add(moved.mul(MICROS_PER_DAY));
  }

  /** As {@link #plusMonthsMicros(LongVector, long)}, for one long of nanoseconds. */
  public static LongVector plusMonthsNanos(LongVector localNano, long months) {
    Objects.requireNonNull(localNano, "localNano");
    return plusMonthsNanos(localNano, localNano.broadcast(months));
  }

  /** As {@link #plusMonthsNanos(LongVector, long)}, with an amount for each lane. */
  public static LongVector plusMonthsNanos(LongVector localNano, LongVector months) {
    Objects.requireNonNull(localNano, "localNano");
    Objects.requireNonNull(months, "months");
    LongVector moved = CalendarSums.months(ClockFields.dayNanos(localNano), months);
    return localNano.add(moved.mul(NANOS_PER_DAY));
  }

  /**
   * As {@link #plusDays(LongVector, long)}, for {@code LocalDateTime.plusYears(years)}. 29 February
   * becomes 28 February in a year without it, as {@code java.time} has it.
   */
  public static LongVector plusYears(LongVector localSecond, long years) {
    Objects.requireNonNull(localSecond, "localSecond");
    return plusYears(localSecond, localSecond.broadcast(years));
  }

  /** As {@link #plusYears(LongVector, long)}, with an amount for each lane. */
  public static LongVector plusYears(LongVector localSecond, LongVector years) {
    Objects.requireNonNull(localSecond, "localSecond");
    Objects.requireNonNull(years, "years");
    LongVector moved = CalendarSums.years(ClockFields.day(localSecond), years);
    return localSecond.add(moved.mul(SECONDS_PER_DAY));
  }

  /**
   * As {@link #plusYears(LongVector, long)}, for microseconds. A lane is unspecified where no long
   * holds the result.
   */
  public static LongVector plusYearsMicros(LongVector localMicro, long years) {
    Objects.requireNonNull(localMicro, "localMicro");
    return plusYearsMicros(localMicro, localMicro.broadcast(years));
  }

  /** As {@link #plusYearsMicros(LongVector, long)}, with an amount for each lane. */
  public static LongVector plusYearsMicros(LongVector localMicro, LongVector years) {
    Objects.requireNonNull(localMicro, "localMicro");
    Objects.requireNonNull(years, "years");
    LongVector moved = CalendarSums.years(ClockFields.dayMicros(localMicro), years);
    return localMicro.add(moved.mul(MICROS_PER_DAY));
  }

  /** As {@link #plusYearsMicros(LongVector, long)}, for one long of nanoseconds. */
  public static LongVector plusYearsNanos(LongVector localNano, long years) {
    Objects.requireNonNull(localNano, "localNano");
    return plusYearsNanos(localNano, localNano.broadcast(years));
  }

  /** As {@link #plusYearsNanos(LongVector, long)}, with an amount for each lane. */
  public static LongVector plusYearsNanos(LongVector localNano, LongVector years) {
    Objects.requireNonNull(localNano, "localNano");
    Objects.requireNonNull(years, "years");
    LongVector moved = CalendarSums.years(ClockFields.dayNanos(localNano), years);
    return localNano.add(moved.mul(NANOS_PER_DAY));
  }

  // ---------------------------------------------------------------------------------------------
  // The whole units between two local times

  /**
   * {@code start.until(end, SECONDS)} of local times in seconds since 1970-01-01T00:00 and
   * nanoseconds of the second, from 0 to 999,999,999: the whole seconds, toward zero. The notes on
   * {@code until} at {@link VChrono} say how the other units follow. Nothing is checked.
   */
  public static LongVector secondsUntil(
      LongVector localSecond, LongVector nano, LongVector endSecond, LongVector endNano) {
    return firstsUntil(localSecond, nano, endSecond, endNano, "localSecond", "endSecond");
  }

  /**
   * {@code start.until(end, MICROS)} of local times in microseconds and nanoseconds of the
   * microsecond, from 0 to 999. A lane is unspecified where no long holds the difference of the
   * microseconds.
   */
  public static LongVector microsUntil(
      LongVector localMicro, LongVector nano, LongVector endMicro, LongVector endNano) {
    return firstsUntil(localMicro, nano, endMicro, endNano, "localMicro", "endMicro");
  }

  private static LongVector firstsUntil(LongVector first, LongVector nano, LongVector end,
      LongVector endNano, String firstName, String endName) {
    Objects.requireNonNull(first, firstName);
    Objects.requireNonNull(nano, "nano");
    Objects.requireNonNull(end, endName);
    Objects.requireNonNull(endNano, "endNano");
    return CalendarUntil.whole(end.sub(first), endNano.sub(nano));
  }

  /**
   * {@code start.until(end, DAYS)} of local times in whole seconds since 1970-01-01T00:00: the
   * whole days, toward zero. The notes on {@code until} at {@link VChrono} say what to give for
   * values with nanoseconds. Nothing is checked: a lane with a second outside {@code
   * LocalDateTime}'s is unspecified.
   */
  public static LongVector daysUntil(LongVector localSecond, LongVector endSecond) {
    Objects.requireNonNull(localSecond, "localSecond");
    Objects.requireNonNull(endSecond, "endSecond");
    LongVector day = ClockFields.day(localSecond);
    LongVector days = ClockFields.day(endSecond).sub(day);
    LongVector rest = endSecond.sub(localSecond).sub(days.mul(SECONDS_PER_DAY));
    return CalendarUntil.whole(days, rest);
  }

  /** As {@link #daysUntil}, for whole microseconds, of any two longs. */
  public static LongVector daysUntilMicros(LongVector localMicro, LongVector endMicro) {
    Objects.requireNonNull(localMicro, "localMicro");
    Objects.requireNonNull(endMicro, "endMicro");
    LongVector day = ClockFields.dayMicros(localMicro);
    LongVector days = ClockFields.dayMicros(endMicro).sub(day);
    // The difference may pass the ends of a long; less its days it is under a day again.
    LongVector rest = endMicro.sub(localMicro).sub(days.mul(MICROS_PER_DAY));
    return CalendarUntil.whole(days, rest);
  }

  /** As {@link #daysUntil}, for one long of nanoseconds, of any two longs. */
  public static LongVector daysUntilNanos(LongVector localNano, LongVector endNano) {
    Objects.requireNonNull(localNano, "localNano");
    Objects.requireNonNull(endNano, "endNano");
    LongVector day = ClockFields.dayNanos(localNano);
    LongVector days = ClockFields.dayNanos(endNano).sub(day);
    LongVector rest = endNano.sub(localNano).sub(days.mul(NANOS_PER_DAY));
    return CalendarUntil.whole(days, rest);
  }

  /**
   * As {@link #daysUntil}, for {@code start.until(end, MONTHS)}. As in {@code java.time}, a month
   * is whole by the day of the month, after the day of the end is moved toward the start where its
   * time of the day falls short.
   */
  public static LongVector monthsUntil(LongVector localSecond, LongVector endSecond) {
    Objects.requireNonNull(localSecond, "localSecond");
    Objects.requireNonNull(endSecond, "endSecond");
    LongVector day = ClockFields.day(localSecond);
    LongVector days = ClockFields.day(endSecond).sub(day);
    LongVector rest = endSecond.sub(localSecond).sub(days.mul(SECONDS_PER_DAY));
    return CalendarUntil.months(day, day.add(CalendarUntil.whole(days, rest)));
  }

  /** As {@link #monthsUntil}, for whole microseconds, of any two longs. */
  public static LongVector monthsUntilMicros(LongVector localMicro, LongVector endMicro) {
    Objects.requireNonNull(localMicro, "localMicro");
    Objects.requireNonNull(endMicro, "endMicro");
    LongVector day = ClockFields.dayMicros(localMicro);
    LongVector days = ClockFields.dayMicros(endMicro).sub(day);
    LongVector rest = endMicro.sub(localMicro).sub(days.mul(MICROS_PER_DAY));
    return CalendarUntil.months(day, day.add(CalendarUntil.whole(days, rest)));
  }

  /** As {@link #monthsUntil}, for one long of nanoseconds, of any two longs. */
  public static LongVector monthsUntilNanos(LongVector localNano, LongVector endNano) {
    Objects.requireNonNull(localNano, "localNano");
    Objects.requireNonNull(endNano, "endNano");
    LongVector day = ClockFields.dayNanos(localNano);
    LongVector days = ClockFields.dayNanos(endNano).sub(day);
    LongVector rest = endNano.sub(localNano).sub(days.mul(NANOS_PER_DAY));
    return CalendarUntil.months(day, day.add(CalendarUntil.whole(days, rest)));
  }

  // ---------------------------------------------------------------------------------------------
  // Truncating

  /**
   * The seconds of {@code instant.truncatedTo(unit)}, or of a local time's, for a unit from {@code
   * NANOS} to {@code DAYS}. {@link #truncatedToNano} gives the other word of the result. Every
   * second that {@code Instant} and {@code LocalDateTime} hold is taken; a lane past them has an
   * unspecified value.
   *
   * @throws java.time.temporal.UnsupportedTemporalTypeException for a unit above {@code DAYS}
   */
  public static LongVector truncatedTo(LongVector epochSecond, ChronoUnit unit) {
    Objects.requireNonNull(epochSecond, "epochSecond");
    return TruncatedTo.second(epochSecond, unit);
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector truncatedTo(
      LongVector epochSecond, ChronoUnit unit, VectorMask<Long> live) {
    return whereLiveTruncated(epochSecond, truncatedTo(epochSecond, unit), live);
  }

  /**
   * The nanosecond of the second of what {@link #truncatedTo} gives the seconds of. The input is
   * the value's nanosecond word, from 0 to 999,999,999, and not its seconds: both are a {@code
   * LongVector}, so neither the compiler nor this method tells one from the other, and seconds
   * give a wrong lane without an error. A unit of a second or more gives 0.
   */
  public static LongVector truncatedToNano(LongVector nano, ChronoUnit unit) {
    Objects.requireNonNull(nano, "nano");
    return TruncatedTo.nanoOfSecond(nano, unit);
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector truncatedToNano(
      LongVector nano, ChronoUnit unit, VectorMask<Long> live) {
    return whereLiveTruncated(nano, truncatedToNano(nano, unit), live);
  }

  /**
   * As {@link #truncatedTo}, for words of microseconds; {@link #truncatedToMicrosNano} gives the
   * other word. Every long is taken, but that a lane whose result is below {@code Long.MIN_VALUE},
   * which only one in the first day of the longs has, is unspecified.
   */
  public static LongVector truncatedToMicros(LongVector epochMicro, ChronoUnit unit) {
    Objects.requireNonNull(epochMicro, "epochMicro");
    return TruncatedTo.micro(epochMicro, unit);
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector truncatedToMicros(
      LongVector epochMicro, ChronoUnit unit, VectorMask<Long> live) {
    return whereLiveTruncated(epochMicro, truncatedToMicros(epochMicro, unit), live);
  }

  /**
   * The nanoseconds within the microsecond, 0 to 999, of what {@link #truncatedToMicros} gives the
   * microseconds of. The input is that word of the value, and not its microseconds, as in {@link
   * #truncatedToNano}. A unit of a microsecond or more gives 0.
   */
  public static LongVector truncatedToMicrosNano(LongVector nano, ChronoUnit unit) {
    Objects.requireNonNull(nano, "nano");
    return TruncatedTo.nanoOfMicro(nano, unit);
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector truncatedToMicrosNano(
      LongVector nano, ChronoUnit unit, VectorMask<Long> live) {
    return whereLiveTruncated(nano, truncatedToMicrosNano(nano, unit), live);
  }

  /**
   * As {@link #truncatedTo}, for one long of nanoseconds, which has no second word. A lane whose
   * result is below {@code Long.MIN_VALUE} is unspecified, as in {@link #truncatedToMicros}.
   */
  public static LongVector truncatedToNanos(LongVector epochNano, ChronoUnit unit) {
    Objects.requireNonNull(epochNano, "epochNano");
    return TruncatedTo.oneLong(epochNano, unit);
  }

  /** As the form for every lane, for the lanes set in {@code live}. */
  public static LongVector truncatedToNanos(
      LongVector epochNano, ChronoUnit unit, VectorMask<Long> live) {
    return whereLiveTruncated(epochNano, truncatedToNanos(epochNano, unit), live);
  }

  private static LongVector whereLiveTruncated(
      LongVector input, LongVector result, VectorMask<Long> live) {
    Objects.requireNonNull(live, "live");
    return TRUNCATED_IN_EVERY_LANE ? result : keepOthers(input, result, live);
  }

  // ---------------------------------------------------------------------------------------------

  private static void requireUnit(ZoneSteps steps, ZoneSteps.Unit unit) {
    Objects.requireNonNull(steps, "steps");
    requireUnit(steps.unit(), unit);
  }

  private static void requireUnit(LocalSteps steps, ZoneSteps.Unit unit) {
    Objects.requireNonNull(steps, "steps");
    requireUnit(steps.unit(), unit);
  }

  private static void requireUnit(ZoneSteps.Unit got, ZoneSteps.Unit unit) {
    if (got != unit) {
      throw new IllegalArgumentException("the steps are in " + got + ", not " + unit);
    }
  }

  private static LongVector addWhere(LongVector input, LongVector offset, VectorMask<Long> live) {
    Objects.requireNonNull(live, "live");
    return MASKED_LANE_TOUCHED ? input.add(offset) : input.add(offset, live);
  }

  private static LongVector epochWhere(
      LongVector input, LongVector result, VectorMask<Long> live) {
    Objects.requireNonNull(live, "live");
    return EPOCH_LANE_TOUCHED ? result : keepOthers(input, result, live);
  }

  private static LongVector keepOthers(
      LongVector input, LongVector result, VectorMask<Long> live) {
    return input.blend(result, live);
  }
}

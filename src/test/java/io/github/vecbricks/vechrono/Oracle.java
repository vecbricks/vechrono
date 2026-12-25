/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.zone.ZoneOffsetTransition;
import java.util.function.Function;
import org.opentest4j.AssertionFailedError;

/**
 * {@code java.time} as the oracle: each form's definition (PLAN.md, "The contract"), computed one
 * value at a time by {@code java.time} on the running JVM, and the check that holds a form's
 * result to it, lane by lane and in both words.
 */
final class Oracle {

  private Oracle() {}

  static Pair toLocal(ZoneId zone, Pair instant) {
    return Pair.of(LocalDateTime.ofInstant(instant.instant(), zone));
  }

  /** The instant of a local time under any rule but {@code KEPT}. */
  static Pair toInstant(ZoneId zone, Pair local, Resolve rule) {
    if (rule == Resolve.KEPT) {
      throw new IllegalArgumentException("KEPT takes an offset: call toInstantKept");
    }
    ZoneOffsetTransition change = zone.getRules().getTransition(local.local());
    if (rule == Resolve.GAP_END && change != null && change.isGap()) {
      return Pair.of(change.getInstant());
    }
    ZonedDateTime zoned = local.local().atZone(zone);
    return Pair.of((rule == Resolve.LATER ? zoned.withLaterOffsetAtOverlap() : zoned).toInstant());
  }

  /** The instant of a local time, keeping {@code kept} where it is valid; null is no preference. */
  static Pair toInstantKept(ZoneId zone, Pair local, ZoneOffset kept) {
    return Pair.of(ZonedDateTime.ofLocal(local.local(), zone, kept).toInstant());
  }

  static Pair plusNanos(Pair value, Pair delta) {
    return Pair.of(value.instant().plusSeconds(delta.seconds()).plusNanos(delta.nanos()));
  }

  /**
   * What one lane of a call was given.
   *
   * @param kept the offset to keep, or null: none was given, or it names no offset
   * @param delta the delta to add, or null when the form takes none
   */
  record Lane(Pair value, ZoneOffset kept, Pair delta) {}

  /**
   * One call of a form and its arguments, a lane an array element.
   *
   * @param kept the kept offsets in the shape's unit, or null
   * @param delta the deltas, or null
   * @param live the live lanes, or null when all are
   */
  record Call(String form, ZoneId zone, Lanes in, long[] kept, Lanes delta, boolean[] live) {

    Call(String form, ZoneId zone, Lanes in) {
      this(form, zone, in, null, null, null);
    }

    Call withKept(long[] offsets) {
      return new Call(form, zone, in, offsets, delta, live);
    }

    Call withDelta(Lanes deltas) {
      return new Call(form, zone, in, kept, deltas, live);
    }

    Call withLive(boolean[] lanes) {
      return new Call(form, zone, in, kept, delta, lanes);
    }

    /**
     * Holds {@code got} to {@code expected}, which is asked once for each live lane, and each lane
     * that is not live to the input's words. Fails at the first lane that differs in either word.
     */
    void check(Lanes got, Function<Lane, Pair> expected) {
      Shape shape = in.shape();
      if (got.shape() != shape || got.length() != in.length()
          || kept != null && kept.length != in.length()
          || delta != null && (delta.shape() != shape || delta.length() != in.length())
          || live != null && live.length != in.length()) {
        throw new IllegalArgumentException(form + ": the arguments and the result do not match");
      }
      for (int i = 0; i < in.length(); i++) {
        boolean isLive = live == null || live[i];
        long first = in.first()[i];
        long second = in.second()[i];
        if (isLive) {
          Pair p = expected.apply(new Lane(in.pair(i), kept == null ? null : shape.offset(kept[i]),
              delta == null ? null : delta.pair(i)));
          first = shape.first(p);
          second = shape.second(p);
        }
        boolean secondDiffers = shape.hasSecondWord() && got.second()[i] != second;
        if (got.first()[i] != first || secondDiffers) {
          throw new AssertionFailedError(form + " " + shape + " " + zone + " lane " + i
              + (isLive ? "" : " (not live)") + ": input " + words(in, i)
              + (kept == null ? "" : " kept " + kept[i])
              + (delta == null ? "" : " delta " + words(delta, i))
              + " expected " + first + (shape.hasSecondWord() ? " " + second : "")
              + " got " + words(got, i) + " (tzdb " + Inputs.tzdb() + ")");
        }
      }
    }

    private static String words(Lanes lanes, int i) {
      return lanes.first()[i] + (lanes.shape().hasSecondWord() ? " " + lanes.second()[i] : "");
    }
  }
}

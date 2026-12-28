/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

/**
 * How a form of the base level resolves a local time that a zone's rules skip (a gap) or give twice
 * (an overlap). Every other local time has one offset, and the rules agree on it.
 *
 * <p><b>Use it</b> with {@link LocalSteps} and {@link VChrono#toInstant(long, ZoneData, Resolve)}.
 * <b>Do not use it</b> with the array types, which take no rule: {@code atZone} is
 * {@link #EARLIER}, {@link ZonedDateTimeVector#ofLocal} is {@link #KEPT} and
 * {@link ZonedDateTimeVector#withLaterOffsetAtOverlap} gives {@link #LATER}.
 *
 * {@snippet :
 * ZoneData zone = Zones.of(ZoneId.of("America/New_York").getRules());
 * long local = 1_699_147_800L;  // 01:30 on 2023-11-05, which the zone has twice
 * long earlier = VChrono.toInstant(local, zone, Resolve.EARLIER);
 * long later = VChrono.toInstant(local, zone, Resolve.LATER);
 * }
 */
public enum Resolve {

  /**
   * The offset before the change, for a gap and for an overlap, as {@code
   * LocalDateTime.atZone(zone)} takes it: a local time in a gap moves later by the gap's length.
   */
  EARLIER,

  /**
   * In an overlap, the offset after the change, as {@code
   * local.atZone(zone).withLaterOffsetAtOverlap()} takes it. A gap is resolved as {@link #EARLIER}
   * resolves it.
   */
  LATER,

  /**
   * A local time in a gap becomes the instant the gap ends, as {@code
   * LocalDate.atStartOfDay(zone)} does for a midnight in a gap. An overlap is resolved as {@link
   * #EARLIER} resolves it.
   */
  GAP_END,

  /**
   * In an overlap, the offset the caller gives where it is one of the two valid ones, as {@code
   * ZonedDateTime.ofLocal(local, zone, preferredOffset)} takes it. Otherwise as {@link #EARLIER}.
   */
  KEPT
}

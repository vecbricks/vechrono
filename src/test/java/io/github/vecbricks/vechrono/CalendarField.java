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
import java.time.temporal.IsoFields;
import java.util.function.ToLongFunction;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;

/** The calendar fields, each with its {@code java.time} definition and its forms in the shapes. */
enum CalendarField implements LocalField {
  EPOCH_DAY(local -> local.toLocalDate().toEpochDay()),
  YEAR(LocalDateTime::getYear),
  MONTH(LocalDateTime::getMonthValue),
  DAY_OF_MONTH(LocalDateTime::getDayOfMonth),
  DAY_OF_YEAR(LocalDateTime::getDayOfYear),
  DAY_OF_WEEK(local -> local.getDayOfWeek().getValue()),
  QUARTER_OF_YEAR(local -> local.get(IsoFields.QUARTER_OF_YEAR)),
  WEEK_OF_WEEK_BASED_YEAR(local -> local.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)),
  WEEK_BASED_YEAR(local -> local.get(IsoFields.WEEK_BASED_YEAR));

  private final ToLongFunction<LocalDateTime> definition;

  CalendarField(ToLongFunction<LocalDateTime> definition) {
    this.definition = definition;
  }

  @Override
  public long of(Shape shape, long first) {
    return definition.applyAsLong(shape.pair(first, 0).local());
  }

  @Override
  public LongVector run(Shape shape, LongVector x, VectorMask<Long> live) {
    return switch (this) {
      case EPOCH_DAY -> switch (shape) {
        case SECONDS -> live == null ? VChrono.epochDay(x) : VChrono.epochDay(x, live);
        case MICROS -> live == null ? VChrono.epochDayMicros(x) : VChrono.epochDayMicros(x, live);
        case NANOS -> live == null ? VChrono.epochDayNanos(x) : VChrono.epochDayNanos(x, live);
      };
      case YEAR -> switch (shape) {
        case SECONDS -> live == null ? VChrono.getYear(x) : VChrono.getYear(x, live);
        case MICROS -> live == null ? VChrono.getYearMicros(x) : VChrono.getYearMicros(x, live);
        case NANOS -> live == null ? VChrono.getYearNanos(x) : VChrono.getYearNanos(x, live);
      };
      case MONTH -> switch (shape) {
        case SECONDS -> live == null ? VChrono.getMonthValue(x) : VChrono.getMonthValue(x, live);
        case MICROS -> live == null
            ? VChrono.getMonthValueMicros(x) : VChrono.getMonthValueMicros(x, live);
        case NANOS -> live == null
            ? VChrono.getMonthValueNanos(x) : VChrono.getMonthValueNanos(x, live);
      };
      case DAY_OF_MONTH -> switch (shape) {
        case SECONDS -> live == null ? VChrono.getDayOfMonth(x) : VChrono.getDayOfMonth(x, live);
        case MICROS -> live == null
            ? VChrono.getDayOfMonthMicros(x) : VChrono.getDayOfMonthMicros(x, live);
        case NANOS -> live == null
            ? VChrono.getDayOfMonthNanos(x) : VChrono.getDayOfMonthNanos(x, live);
      };
      case DAY_OF_YEAR -> switch (shape) {
        case SECONDS -> live == null ? VChrono.getDayOfYear(x) : VChrono.getDayOfYear(x, live);
        case MICROS -> live == null
            ? VChrono.getDayOfYearMicros(x) : VChrono.getDayOfYearMicros(x, live);
        case NANOS -> live == null
            ? VChrono.getDayOfYearNanos(x) : VChrono.getDayOfYearNanos(x, live);
      };
      case DAY_OF_WEEK -> switch (shape) {
        case SECONDS -> live == null ? VChrono.dayOfWeek(x) : VChrono.dayOfWeek(x, live);
        case MICROS -> live == null
            ? VChrono.dayOfWeekMicros(x) : VChrono.dayOfWeekMicros(x, live);
        case NANOS -> live == null
            ? VChrono.dayOfWeekNanos(x) : VChrono.dayOfWeekNanos(x, live);
      };
      case QUARTER_OF_YEAR -> switch (shape) {
        case SECONDS -> live == null ? VChrono.quarterOfYear(x) : VChrono.quarterOfYear(x, live);
        case MICROS -> live == null
            ? VChrono.quarterOfYearMicros(x) : VChrono.quarterOfYearMicros(x, live);
        case NANOS -> live == null
            ? VChrono.quarterOfYearNanos(x) : VChrono.quarterOfYearNanos(x, live);
      };
      case WEEK_OF_WEEK_BASED_YEAR -> switch (shape) {
        case SECONDS -> live == null
            ? VChrono.weekOfWeekBasedYear(x) : VChrono.weekOfWeekBasedYear(x, live);
        case MICROS -> live == null
            ? VChrono.weekOfWeekBasedYearMicros(x) : VChrono.weekOfWeekBasedYearMicros(x, live);
        case NANOS -> live == null
            ? VChrono.weekOfWeekBasedYearNanos(x) : VChrono.weekOfWeekBasedYearNanos(x, live);
      };
      case WEEK_BASED_YEAR -> switch (shape) {
        case SECONDS -> live == null ? VChrono.weekBasedYear(x) : VChrono.weekBasedYear(x, live);
        case MICROS -> live == null
            ? VChrono.weekBasedYearMicros(x) : VChrono.weekBasedYearMicros(x, live);
        case NANOS -> live == null
            ? VChrono.weekBasedYearNanos(x) : VChrono.weekBasedYearNanos(x, live);
      };
    };
  }
}

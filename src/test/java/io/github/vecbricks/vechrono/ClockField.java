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
import java.util.function.ToIntFunction;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;

/** The clock fields, each with its {@code java.time} definition and its forms in the shapes. */
enum ClockField {
  HOUR(LocalDateTime::getHour),
  MINUTE(LocalDateTime::getMinute),
  SECOND(LocalDateTime::getSecond);

  private final ToIntFunction<LocalDateTime> definition;

  ClockField(ToIntFunction<LocalDateTime> definition) {
    this.definition = definition;
  }

  /** {@code java.time}'s answer for a first word of {@code shape}; no form reads the second. */
  long of(Shape shape, long first) {
    return definition.applyAsInt(shape.pair(first, 0).local());
  }

  /** The form of {@code shape} for every lane, or for the lanes set in {@code live}. */
  LongVector run(Shape shape, LongVector x, VectorMask<Long> live) {
    return switch (this) {
      case HOUR -> switch (shape) {
        case SECONDS -> live == null ? VChrono.getHour(x) : VChrono.getHour(x, live);
        case MICROS -> live == null ? VChrono.getHourMicros(x) : VChrono.getHourMicros(x, live);
        case NANOS -> live == null ? VChrono.getHourNanos(x) : VChrono.getHourNanos(x, live);
      };
      case MINUTE -> switch (shape) {
        case SECONDS -> live == null ? VChrono.getMinute(x) : VChrono.getMinute(x, live);
        case MICROS -> live == null ? VChrono.getMinuteMicros(x) : VChrono.getMinuteMicros(x, live);
        case NANOS -> live == null ? VChrono.getMinuteNanos(x) : VChrono.getMinuteNanos(x, live);
      };
      case SECOND -> switch (shape) {
        case SECONDS -> live == null ? VChrono.getSecond(x) : VChrono.getSecond(x, live);
        case MICROS -> live == null ? VChrono.getSecondMicros(x) : VChrono.getSecondMicros(x, live);
        case NANOS -> live == null ? VChrono.getSecondNanos(x) : VChrono.getSecondNanos(x, live);
      };
    };
  }
}

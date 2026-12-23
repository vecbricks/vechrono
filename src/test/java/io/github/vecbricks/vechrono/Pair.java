/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * A value as {@code java.time} holds it: the seconds since the epoch and the nanosecond of the
 * second, from 0 to 999,999,999. It is an {@code Instant}, or a {@code LocalDateTime} read at UTC,
 * or a delta of so many seconds and nanoseconds.
 */
record Pair(long seconds, long nanos) {

  Pair {
    if (nanos < 0 || nanos > 999_999_999) {
      throw new IllegalArgumentException("nanosecond of the second out of range: " + nanos);
    }
  }

  static Pair of(Instant instant) {
    return new Pair(instant.getEpochSecond(), instant.getNano());
  }

  static Pair of(LocalDateTime local) {
    return new Pair(local.toEpochSecond(ZoneOffset.UTC), local.getNano());
  }

  Instant instant() {
    return Instant.ofEpochSecond(seconds, nanos);
  }

  LocalDateTime local() {
    return LocalDateTime.ofEpochSecond(seconds, (int) nanos, ZoneOffset.UTC);
  }

  @Override
  public String toString() {
    return seconds + " " + nanos;
  }
}

/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.function.Executable;

/**
 * Brings the cases of a ported test to every lane of the types over arrays: over the calls that it
 * makes, each case is in each lane of a whole vector, and in each row after the last whole vector.
 *
 * <p>A call looks at the range of its rows, and takes no step where that holds no change. So a case
 * in a zone comes with rows on both sides of the changes next to it, in {@link #aroundInstants} and
 * {@link #aroundLocals}. What those rows give is not in the source: it is {@code java.time}'s.
 */
final class PortedRows {

  /** One whole vector, and as many rows after it as there can be. */
  private static final int LENGTH = 2 * Rows.LANES - 1;

  private PortedRows() {}

  /**
   * Makes a call for each case, with that case first, the ones after it next, and so on around.
   * Each call has every case. One alone would leave a lane that takes another's value unseen.
   */
  static <T> void everyRow(List<T> cases, Consumer<List<T>> call) {
    int size = cases.size();
    assertTrue(size > 1, "every row of the call would be the same");
    int length = LENGTH;
    while (length < size) {
      length += Rows.LANES;
    }
    for (int k = 0; k < size; k++) {
      int first = k;
      call.accept(IntStream.range(0, length)
          .mapToObj(row -> cases.get((first + row) % size)).toList());
    }
  }

  /**
   * As {@link #everyRow}, with the last nanosecond before each change next to a case and the
   * change itself, or in a zone of one offset with the case a day earlier and later.
   */
  static void aroundInstants(
      ZoneId zone, List<Instant> cases, Consumer<List<Instant>> call) {
    var rows = new LinkedHashSet<>(cases);
    for (Instant one : cases) {
      if (zone.getRules().isFixedOffset()) {
        for (LocalDateTime day : daysAround(LocalDateTime.ofInstant(one, zone))) {
          rows.add(day.atZone(zone).toInstant());
        }
      }
      for (ZoneOffsetTransition change : changesAround(zone, one)) {
        rows.add(change.getInstant().minusNanos(1));
        rows.add(change.getInstant());
      }
    }
    everyRow(List.copyOf(rows), call);
  }

  /** As {@link #aroundInstants}, with both sides of both ends of each gap and overlap. */
  static void aroundLocals(
      ZoneId zone, List<LocalDateTime> cases, Consumer<List<LocalDateTime>> call) {
    var rows = new LinkedHashSet<>(cases);
    for (LocalDateTime one : cases) {
      if (zone.getRules().isFixedOffset()) {
        rows.addAll(daysAround(one));
      }
      for (ZoneOffsetTransition change : changesAround(zone, one.atZone(zone).toInstant())) {
        for (LocalDateTime end : List.of(change.getDateTimeBefore(), change.getDateTimeAfter())) {
          rows.add(end.minusNanos(1));
          rows.add(end);
        }
      }
    }
    everyRow(List.copyOf(rows), call);
  }

  /** The last change that an instant has reached and the next one; none for a fixed offset. */
  private static List<ZoneOffsetTransition> changesAround(ZoneId zone, Instant at) {
    ZoneRules rules = zone.getRules();
    return rules.isFixedOffset() ? List.of()
        : List.of(rules.previousTransition(at.plusNanos(1)), rules.nextTransition(at));
  }

  /** The day before and the day after, but for one that no {@code LocalDateTime} holds. */
  private static List<LocalDateTime> daysAround(LocalDateTime at) {
    var days = new ArrayList<LocalDateTime>();
    if (at.isAfter(LocalDateTime.MIN.plusDays(1))) {
      days.add(at.minusDays(1));
    }
    if (at.isBefore(LocalDateTime.MAX.minusDays(1))) {
      days.add(at.plusDays(1));
    }
    return days;
  }

  /**
   * Holds a call to refusing one bad row, whichever row it is, among rows of zeros. {@code call}
   * makes the input, which may not throw, and gives back what is to throw.
   */
  static void refused(long second, long nano, BiFunction<long[], long[], Executable> call) {
    for (int row = 0; row < LENGTH; row++) {
      long[] seconds = new long[LENGTH];
      long[] nanos = new long[LENGTH];
      seconds[row] = second;
      nanos[row] = nano;
      String message =
          assertThrows(DateTimeException.class, call.apply(seconds, nanos)).getMessage();
      assertTrue(message.startsWith("row " + row + ", "), message);
    }
  }

  static InstantVector instants(List<Instant> rows) {
    return InstantVector.wrap(rows.stream().mapToLong(Instant::getEpochSecond).toArray(),
        rows.stream().mapToLong(Instant::getNano).toArray());
  }

  static LocalDateTimeVector locals(List<LocalDateTime> rows) {
    return LocalDateTimeVector.wrap(
        rows.stream().mapToLong(row -> row.toEpochSecond(ZoneOffset.UTC)).toArray(),
        rows.stream().mapToLong(LocalDateTime::getNano).toArray());
  }
}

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
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.function.Executable;

/**
 * Brings the cases of a ported test to every lane of the types over arrays: each case is once in
 * each lane of a whole vector, and once in each row after the last whole vector.
 */
final class PortedRows {

  /** One whole vector, and as many rows after it as there can be. */
  static final int LENGTH = 2 * Rows.LANES - 1;

  private PortedRows() {}

  /** Makes a call for each case, with that case first, the ones after it next, and so on around. */
  static <T> void everyRow(List<T> cases, Consumer<List<T>> call) {
    for (int k = 0; k < cases.size(); k++) {
      int first = k;
      call.accept(IntStream.range(0, LENGTH)
          .mapToObj(row -> cases.get((first + row) % cases.size())).toList());
    }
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

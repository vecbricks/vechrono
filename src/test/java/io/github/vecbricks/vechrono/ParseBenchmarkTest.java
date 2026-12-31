/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openjdk.jmh.annotations.Benchmark;

/** Each of the {@link ParseForms} parses what {@code java.time} does, or reports the row. */
class ParseBenchmarkTest {

  private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
  private static final Pattern DATE_TIME =
      Pattern.compile(DATE + "[ T][0-9]{2}:[0-9]{2}:[0-9]{2}");

  /** A text and its value, or null if a form is to report it. */
  private record Row(String text, Long value) {}

  @FunctionalInterface
  private interface FormOf {
    int parse(ParseForms.Texts texts, boolean time);
  }

  private enum FormName {
    PLAIN(ParseForms::plain), MASK(ParseForms::mask), WORDS(ParseForms::words),
    LANES(ParseForms::lanes);

    final FormOf form;

    FormName(FormOf form) {
      this.form = form;
    }
  }

  // ---------------------------------------------------------------------------------------------
  // What java.time says

  private static Row row(String text, boolean time) {
    if (!(time ? DATE_TIME : DATE).matcher(text).matches()) {
      return new Row(text, null);
    }
    // java.time has no layout with a space, which is Spark's: its value is made of the parts.
    Long value = null;
    try {
      value = !time ? LocalDate.parse(text).toEpochDay()
          : text.charAt(10) == 'T' ? second(LocalDateTime.parse(text))
          : second(LocalDateTime.of(number(text, 0, 4), number(text, 5, 7), number(text, 8, 10),
              number(text, 11, 13), number(text, 14, 16), number(text, 17, 19)));
    } catch (DateTimeException e) {
      // No such day or time.
    }
    return new Row(text, value);
  }

  private static long second(LocalDateTime time) {
    return time.toEpochSecond(ZoneOffset.UTC);
  }

  private static int number(String text, int from, int to) {
    return Integer.parseInt(text.substring(from, to));
  }

  /** Whether {@code java.time} parses a text. */
  private static boolean javaTimeTakes(String text, boolean time) {
    try {
      Object unused = time ? LocalDateTime.parse(text) : LocalDate.parse(text);
      return true;
    } catch (DateTimeException e) {
      return false;
    }
  }

  private static List<Row> rows(boolean time, String... texts) {
    return Arrays.stream(texts).map(text -> row(text, time)).toList();
  }

  // ---------------------------------------------------------------------------------------------
  // The check

  /**
   * Runs every form on the rows. {@code before} bytes stand before the first text and {@code after}
   * behind the last one, all of them digits, and the array ends there.
   */
  private static void check(List<Row> rows, boolean time, int before, int after) {
    var bytes = new ByteArrayOutputStream();
    bytes.writeBytes("1".repeat(before).getBytes(StandardCharsets.ISO_8859_1));
    int[] offsets = new int[rows.size() + 1];
    offsets[0] = before;
    long[] values = new long[rows.size()];
    long[] parsed = new long[(rows.size() + 63) / 64];
    int reported = 0;
    for (int i = 0; i < values.length; i++) {
      bytes.writeBytes(rows.get(i).text.getBytes(StandardCharsets.ISO_8859_1));
      offsets[i + 1] = bytes.size();
      if (rows.get(i).value == null) {
        reported++;
      } else {
        values[i] = rows.get(i).value;
        parsed[i / 64] |= 1L << i % 64;
      }
    }
    bytes.writeBytes("1".repeat(after).getBytes(StandardCharsets.ISO_8859_1));
    var texts = new ParseForms.Texts(bytes.toByteArray(), offsets);
    for (FormName name : FormName.values()) {
      Arrays.fill(texts.values, -1);
      Arrays.fill(texts.parsed, -1);
      int count = name.form.parse(texts, time);
      for (int i = 0; i < values.length; i++) {
        if (values[i] != texts.values[i]
            || (parsed[i / 64] ^ texts.parsed[i / 64]) >>> i % 64 << 63 != 0) {
          assertEquals(rows.get(i), new Row(rows.get(i).text,
              (texts.parsed[i / 64] >>> i % 64 & 1) == 0 ? null : (Long) texts.values[i]),
              name + " row " + i + " of " + values.length + ", " + before + " bytes before and "
                  + after + " after, value " + texts.values[i]);
        }
      }
      assertArrayEquals(values, texts.values, name + ": the value of a reported row is 0");
      assertArrayEquals(parsed, texts.parsed, name + ": the bits past the last row are 0");
      assertEquals(reported, count, name + ": the count of reported rows");
    }
  }

  private static void check(List<Row> rows, boolean time) {
    check(rows, time, 0, 0);
  }

  // ---------------------------------------------------------------------------------------------
  // The tests

  @Test
  @DisplayName("every day of the years 0 to 9999 is parsed, alone and with a time")
  void everyDay() {
    var random = new SplittableRandom(124);
    LocalDate end = LocalDate.of(10_000, 1, 1);
    List<Row> dates = new ArrayList<>();
    List<Row> times = new ArrayList<>();
    int days = 0;
    for (LocalDate day = LocalDate.of(0, 1, 1); day.isBefore(end); day = day.plusDays(1)) {
      days++;
      String date = day.toString();
      dates.add(new Row(date, LocalDate.parse(date).toEpochDay()));
      String clock = String.valueOf(1_000_000 + random.nextInt(24) * 10_000
          + random.nextInt(60) * 100 + random.nextInt(60));
      String rest = clock.substring(1, 3) + ':' + clock.substring(3, 5) + ':' + clock.substring(5);
      long second = second(LocalDateTime.parse(date + 'T' + rest));
      times.add(new Row(date + (random.nextBoolean() ? 'T' : ' ') + rest, second));
      if (dates.size() == 9973) {
        check(dates, false);
        check(times, true);
        dates.clear();
        times.clear();
      }
    }
    check(dates, false);
    check(times, true);
    assertEquals(3_652_425, days);
  }

  @Test
  @DisplayName("every pair of month and day, and of hour, minute and second, is parsed or reported")
  void everyNumber() {
    for (String year : new String[] {"0000", "0001", "0004", "0100", "1900", "2000", "2023",
        "2024", "9900", "9999"}) {
      List<Row> dates = new ArrayList<>();
      List<Row> times = new ArrayList<>();
      for (int i = 0; i < 10_000; i++) {
        String pairs = String.valueOf(10_000 + i);
        String a = pairs.substring(1, 3);
        String b = pairs.substring(3);
        dates.add(row(year + '-' + a + '-' + b, false));
        times.add(row(year + '-' + a + '-' + b + "T23:59:59", true));
        times.add(row(year + "-02-28 " + a + ':' + b + ":59", true));
        times.add(row(year + "-12-31T23:" + a + ':' + b, true));
      }
      check(dates, false);
      check(times, true);
    }
  }

  @Test
  @DisplayName("a valid text with any one byte changed to any other is parsed or reported")
  void everyByte() {
    for (boolean time : new boolean[] {false, true}) {
      String clock = time ? "T19:09:10" : "";
      for (String text : new String[] {"2024-02-29" + clock, "1999-10-31" + clock,
          "0101-01-01" + clock.replace('T', ' ')}) {
        assertNotNull(row(text, time).value);
        List<Row> rows = new ArrayList<>();
        for (int at = 0; at < text.length(); at++) {
          for (int c = 0; c < 256; c++) {
            Row row = row(text.substring(0, at) + (char) c + text.substring(at + 1), time);
            // Of the texts of this length, a small t is all that java.time takes and we report.
            if (row.value == null && javaTimeTakes(row.text, time)) {
              assertTrue(at == 10 && c == 't', row.text);
            }
            rows.add(row);
          }
        }
        check(rows, time);
      }
    }
  }

  @Test
  @DisplayName("random bytes, and valid texts with a few bytes changed, are parsed or reported")
  void randomBytes() {
    var random = new SplittableRandom(125);
    String near = "0123456789-: T/;.+";
    for (boolean time : new boolean[] {false, true}) {
      int length = time ? 19 : 10;
      List<Row> rows = new ArrayList<>();
      for (int i = 0; i < 200_000; i++) {
        int kind = random.nextInt(4);
        var text = new StringBuilder(kind == 0 ? "\0".repeat(random.nextInt(3 * length))
            : LocalDateTime.of(random.nextInt(10_000), 1, 1, 0, 0, 1)
                .plusSeconds(random.nextInt(31_000_000)).toString().concat(":00")
                .substring(0, length));
        int changes = kind == 0 ? text.length() : kind == 1 ? 0 : random.nextInt(4);
        for (int c = 0; c < changes; c++) {
          text.setCharAt(kind == 0 ? c : random.nextInt(length), kind < 3
              ? (char) random.nextInt(256) : near.charAt(random.nextInt(near.length())));
        }
        rows.add(row(text.toString(), time));
      }
      long parsed = rows.stream().filter(row -> row.value != null).count();
      assertTrue(parsed > 70_000 && parsed < 150_000, parsed + " parsed");
      check(rows, time);
    }
  }

  @Test
  @DisplayName("each layout of issue 124 that is not in lanes yet is reported")
  void otherLayouts() {
    String[] texts = {"", "2026", "2026-12", "2026-1-5", "2026-1-05", "2026-01-5", "+2026-12-29",
        "-2026-12-29", "12026-12-29", "2026-02-30", "2026-13-01", "abc", " 2026-12-29",
        "2026-12-29 ", "2026-12-29T", "2026-12-29 abc", "10:15:30", "T10:15:30", "2026/12/29",
        "29-12-2026", "20261229", "2026-12-29 10:15", "2026-12-29 1:15:30", "2026-12-29 10:15:3",
        "2026-12-29t10:15:30", "2026-12-29  10:15:30", "2026-12-29 10:15:30 ",
        "2026-12-29 10:15:30.1", "2026-12-29 10:15:30.123456789", "2026-12-29T10:15:30Z",
        "2026-12-29T10:15:30+02:00", "2026-12-29 10:15:30 Europe/Paris", "2026-12-29 24:00:00",
        "2026-12-29 23:59:60", "+123456-12-29T10:15", "-123456-12-29T10:15"};
    for (boolean time : new boolean[] {false, true}) {
      List<Row> rows = new ArrayList<>();
      for (String text : texts) {
        assertNull(row(text, time).value, text);
        rows.add(row(text, time));
        rows.add(row(time ? "2026-12-29 10:15:30" : "2026-12-29", time));
      }
      check(rows, time);
    }
  }

  @Test
  @DisplayName("a short text is not completed by the bytes beside it")
  void neighbours() {
    check(rows(false, "2026-1", "2-29", "2026-12-2", "9", "", "2026-12-29", "2026-12-292",
        "026-12-29"), false);
    check(rows(true, "2026-12-29 10:15:3", "0", "2026-12-29", " 10:15:30", "2",
        "026-12-29 10:15:30", "2026-12-29 10:15:30"), true);
  }

  @Test
  @DisplayName("the last text may end at the end of the array, or any bytes before it")
  void everyEnd() {
    for (boolean time : new boolean[] {false, true}) {
      String good = time ? "2026-12-29 10:15:30" : "2026-12-29";
      List<Row> some = rows(time, good, "2026-1-5", good.replace("29", "30"), "", "2026-02-30");
      List<Row> last = rows(time, good, "2026-1-5", "", good + "1");
      List<Row> rows = new ArrayList<>();
      check(rows, time);
      for (int count = 1; count <= 130; count++) {
        for (Row end : last) {
          rows.add(end);
          for (int after = 0; after < 20; after++) {
            check(rows, time, count % 3, after);
          }
          rows.removeLast();
        }
        rows.add(some.get(count % some.size()));
      }
    }
  }

  @Test
  @DisplayName("each benchmark row parses the data, which has the share of odd rows it names")
  void everyBenchmarkRow() throws Exception {
    List<Method> methods = Arrays.stream(ParseBenchmark.class.getDeclaredMethods())
        .filter(method -> method.isAnnotationPresent(Benchmark.class)).toList();
    assertEquals(12, methods.size());
    for (int odd : new int[] {0, 1, 10}) {
      var b = new ParseBenchmark();
      b.odd = odd;
      b.setUp();
      for (Method method : methods) {
        boolean time = method.getName().contains("DateTime");
        var texts = time ? b.dateTimes : b.dates;
        String at = method.getName() + ", " + odd + " of a hundred";
        if (method.getName().startsWith("loads")) {
          assertEquals(allWords(texts, time), method.invoke(b), at);
          continue;
        }
        Arrays.fill(texts.values, -1);
        Arrays.fill(texts.parsed, 0);
        int reported = (int) method.invoke(b);
        assertEquals(odd, 100.0 * reported / ParseBenchmark.SIZE, 0.7, at);
        for (int i = 0; i < ParseBenchmark.SIZE; i++) {
          Row want = row(new String(texts.bytes, texts.offsets[i],
              texts.offsets[i + 1] - texts.offsets[i], StandardCharsets.ISO_8859_1), time);
          assertEquals(want.value != null, (texts.parsed[i / 64] >>> i % 64 & 1) == 1, at);
          assertEquals(want.value == null ? 0 : want.value, texts.values[i], at);
        }
      }
    }
  }

  /** The exclusive or of every word that {@code lanes} reads, a byte at a time. */
  private static long allWords(ParseForms.Texts t, boolean time) {
    long all = 0;
    int length = time ? 19 : 10;
    for (int i = 0; i < t.rows; i++) {
      int at = Math.min(t.offsets[i], t.bytes.length - length);
      for (int k = 0; k < 8; k++) {
        int bytes = t.bytes[at + k] ^ t.bytes[at + (time ? 3 : 2) + k]
            ^ (time ? t.bytes[at + 11 + k] : 0);
        all ^= (long) bytes << 8 * k;
      }
      all ^= t.offsets[i + 1] - t.offsets[i] == length ? 0 : Long.MIN_VALUE;
    }
    return all;
  }
}

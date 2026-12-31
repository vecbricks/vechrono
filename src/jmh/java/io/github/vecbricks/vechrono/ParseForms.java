/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.vecbricks.vechrono;

import static jdk.incubator.vector.VectorOperators.ASHR;
import static jdk.incubator.vector.VectorOperators.LSHL;
import static jdk.incubator.vector.VectorOperators.LSHR;
import static jdk.incubator.vector.VectorOperators.XOR;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import jdk.incubator.vector.ByteVector;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

/**
 * Ways to parse {@code yyyy-MM-dd} to an epoch day, and {@code yyyy-MM-dd HH:mm:ss}, with a space
 * or a {@code T}, to the second of a local time: the experiment of issue 124, and no part of the
 * library. A text in any other layout, or of no such day or time, is reported by a zero bit. The
 * space is Apache Spark's; {@code java.time} takes the {@code T}.
 *
 * <ul>
 *   <li>{@code plain}: one text at a time, a byte at a time.
 *   <li>{@code mask}: one text at a time. One comparison of a vector of bytes finds the digits, and
 *       ordinary arithmetic follows.
 *   <li>{@code words}: one text at a time, by the arithmetic of {@code lanes} in plain longs. It
 *       tells what the lanes give from what the arithmetic gives.
 *   <li>{@code lanes}: as many texts at once as a vector has longs.
 * </ul>
 *
 * <p><b>The words.</b> {@code lanes} reads a text as longs of 8 bytes, the first character in the
 * lowest byte. They overlap, so that none leaves the text: characters 0 to 7 and 2 to 9 of a date,
 * and 0 to 7, 3 to 10 and 11 to 18 of a date with a time. The last two words of a date with a time
 * become {@code 0y-MM-dd} and {@code HH:mm:ss}, which have their digits in the same places.
 *
 * <p><b>The digits.</b> The exclusive or with {@code '0'} makes a digit 0 to 9 and any other byte
 * 10 or more, and with a separator it makes the separator alone 0. A byte {@code x} of at most
 * {@code most} is one where neither {@code x} nor {@code x + 127 - most} has its high bit. A sum
 * carries into the next byte only from an {@code x} whose own high bit is set, and then the row is
 * reported anyway. Each later check too sets the high bit of some byte, so one test ends them all.
 *
 * <p><b>The numbers.</b> {@code 10 x + (x >>> 8)} has the number of two digits in the byte of the
 * first, at most 99, and no byte carries. A year is {@code 100 h + l}. Before it, from year 0, are
 * {@code 365 (100 h + l) + ceil(y / 4) - ceil(y / 100) + ceil(y / 400)} days, where {@code
 * ceil(y / 4) = 25 h + ceil(l / 4)} and {@code ceil(y / 100)} is {@code h}, or {@code h + 1} if
 * {@code l} is not 0. Before month {@code m} of a year whose February has 30 days are {@code
 * (489 m - 480) >> 4} days, which the test holds for each month.
 */
final class ParseForms {

  /** What a parser of one text returns for a row that it reports. */
  static final long REPORTED = Long.MIN_VALUE;

  /** The rows of one word of the bitmap. */
  static final int BLOCK = 64;

  private static final int DATE = 10;
  private static final int DATE_TIME = 19;

  private static final VectorSpecies<Long> LONGS = LongVector.SPECIES_PREFERRED;
  private static final int LANES = LONGS.length();

  /** C2 has no instructions for a mask of two long lanes on x86. */
  private static final boolean NO_MASK = ToLocal.X86 && LANES == 2;

  private static final LongVector BIT_OF_LANE =
      LongVector.fromArray(LONGS, new long[] {1, 2, 4, 8, 16, 32, 64, 128}, 0);

  private static final VarHandle WORD =
      MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);

  /** The days from 0000-01-01 to 1970-01-01. */
  private static final int EPOCH = 719_528;
  private static final long SECONDS_PER_DAY = 86_400;

  private static final long HEAD = word("0000-00-");
  private static final long TAIL = word("00-00-00");
  private static final long CLOCK = word("00:00:00");

  /** 127 less the greatest value of each byte: 9 for a digit and 0 for a separator. */
  private static final long HEAD_ROOM = 0x7F76_767F_7676_7676L;
  private static final long TAIL_ROOM = 0x7676_7F76_767F_7676L;

  private static final long HIGH_BITS = 0x8080_8080_8080_8080L;
  private static final long LOW32 = 0xFFFF_FFFFL;

  /** The bytes that hold a number of {@code TAIL} and {@code CLOCK}: 0, 3 and 6. */
  private static final long NUMBERS = 0x00FF_0000_FF00_00FFL;

  /** Less the numbers, a month or a day of 0 leaves a high bit. */
  private static final long NOT_ZERO = 0x0080_0000_8000_007FL;
  private static final long MONTH_ROOM = 127L - 12 << 24;
  private static final long CLOCK_ROOM = 127L - 59 << 48 | 127L - 59 << 24 | 127 - 23;

  /**
   * Four bits a month, from bit 4 on: its days above 28, 4 for February and 8 for a month after it.
   */
  private static final long MONTHS = 0xB_ABAB_BABA_B430L;

  private ParseForms() {}

  private static long word(String text) {
    return (long) WORD.get(text.getBytes(StandardCharsets.ISO_8859_1), 0);
  }

  /** Texts one after another in one array, as Apache Arrow keeps them, and what they parse to. */
  static final class Texts {

    final byte[] bytes;

    /** Where each text starts, and where the last one ends. */
    final int[] offsets;
    final int rows;

    /** The epoch day or the second of a row, and 0 for a row that is reported. */
    final long[] values;

    /** A bit a row: 1 if it was parsed, and 0 if it is reported. */
    final long[] parsed;

    // One block's words and its values. They live as long as the texts: a form allocates nothing.
    final long[] head = new long[BLOCK];
    final long[] tail = new long[BLOCK];
    final long[] clock = new long[BLOCK];
    private final long[] block = new long[BLOCK];
    private final byte[] end = new byte[16];

    Texts(byte[] bytes, int[] offsets) {
      this.bytes = bytes;
      this.offsets = offsets;
      rows = offsets.length - 1;
      values = new long[rows];
      parsed = new long[(rows + BLOCK - 1) / BLOCK];
    }
  }

  // ---------------------------------------------------------------------------------------------
  // One text at a time. Each form returns the count of the rows it reports.

  /** The value of the text from {@code start} to {@code end}, or {@code REPORTED}. */
  private interface One {
    long parse(byte[] bytes, int start, int end, byte[] scratch);
  }

  static int javaTime(Texts t, boolean time) {
    return each(t, time ? ParseForms::javaDateTime : ParseForms::javaDate);
  }

  static int plain(Texts t, boolean time) {
    return each(t, time ? ParseForms::plainDateTime : ParseForms::plainDate);
  }

  static int mask(Texts t, boolean time) {
    return each(t, time ? ParseForms::maskDateTime : ParseForms::maskDate);
  }

  static int words(Texts t, boolean time) {
    return each(t, time ? ParseForms::wordsDateTime : ParseForms::wordsDate);
  }

  private static int each(Texts t, One one) {
    int reported = 0;
    for (int from = 0; from < t.rows; from += BLOCK) {
      long bits = 0;
      int until = Math.min(from + BLOCK, t.rows);
      for (int i = from; i < until; i++) {
        long value = one.parse(t.bytes, t.offsets[i], t.offsets[i + 1], t.end);
        if (value == REPORTED) {
          t.values[i] = 0;
          reported++;
        } else {
          t.values[i] = value;
          bits |= 1L << i;
        }
      }
      t.parsed[from / BLOCK] = bits;
    }
    return reported;
  }

  private static long javaDate(byte[] b, int start, int end, byte[] scratch) {
    try {
      return LocalDate.parse(new String(b, start, end - start, StandardCharsets.ISO_8859_1))
          .toEpochDay();
    } catch (DateTimeParseException e) {
      return REPORTED;
    }
  }

  private static long javaDateTime(byte[] b, int start, int end, byte[] scratch) {
    try {
      return LocalDateTime.parse(new String(b, start, end - start, StandardCharsets.ISO_8859_1))
          .toEpochSecond(ZoneOffset.UTC);
    } catch (DateTimeParseException e) {
      return REPORTED;
    }
  }

  private static long plainDate(byte[] b, int start, int end, byte[] scratch) {
    return end - start == DATE && dateLayout(b, start) ? epochDay(b, start) : REPORTED;
  }

  private static long plainDateTime(byte[] b, int start, int end, byte[] scratch) {
    return end - start == DATE_TIME && dateLayout(b, start) && separator(b[start + 10])
        && clockLayout(b, start + 11) ? epochSecond(b, start) : REPORTED;
  }

  private static boolean dateLayout(byte[] b, int at) {
    for (int i = 0; i < DATE; i++) {
      byte c = b[at + i];
      if (i == 4 || i == 7 ? c != '-' : c < '0' || c > '9') {
        return false;
      }
    }
    return true;
  }

  private static boolean clockLayout(byte[] b, int at) {
    for (int i = 0; i < 8; i++) {
      byte c = b[at + i];
      if (i == 2 || i == 5 ? c != ':' : c < '0' || c > '9') {
        return false;
      }
    }
    return true;
  }

  private static boolean separator(byte c) {
    return c == ' ' || c == 'T';
  }

  /** Reads 16 bytes, so a date at the end of the array is copied first. */
  private static long maskDate(byte[] b, int start, int end, byte[] scratch) {
    if (end - start != DATE) {
      return REPORTED;
    }
    byte[] from = b;
    int at = start;
    if (start > b.length - 16) {
      System.arraycopy(b, start, scratch, 0, DATE);
      from = scratch;
      at = 0;
    }
    return (digits(from, at) & 0x3FF) == 0x36F && b[start + 4] == '-' && b[start + 7] == '-'
        ? epochDay(b, start) : REPORTED;
  }

  private static long maskDateTime(byte[] b, int start, int end, byte[] scratch) {
    return end - start == DATE_TIME
        && (digits(b, start) | digits(b, start + 3) << 3) == 0x6DB6F
        && b[start + 4] == '-' && b[start + 7] == '-' && separator(b[start + 10])
        && b[start + 13] == ':' && b[start + 16] == ':' ? epochSecond(b, start) : REPORTED;
  }

  /** A bit for each of 16 bytes that is a digit. */
  private static long digits(byte[] b, int at) {
    return ByteVector.fromArray(ByteVector.SPECIES_128, b, at).sub((byte) '0')
        .compare(VectorOperators.ULT, (byte) 10).toLong();
  }

  private static int two(byte[] b, int at) {
    return b[at] * 10 + b[at + 1] - 11 * '0';
  }

  /** The epoch day of ten characters in the layout of a date. */
  private static long epochDay(byte[] b, int at) {
    int year = two(b, at) * 100 + two(b, at + 2);
    int month = two(b, at + 5);
    int day = two(b, at + 8);
    boolean leap = (year & 3) == 0 && (year % 100 != 0 || (year & 15) == 0);
    if (month < 1 || month > 12 || day < 1 || day > 28 && day > (month == 2 ? leap ? 29 : 28
        : 30 + ((month ^ month >> 3) & 1))) {
      return REPORTED;
    }
    int before = 365 * year + (year + 3) / 4 - (year + 99) / 100 + (year + 399) / 400
        + (489 * month - 480 >> 4) - (month > 2 ? leap ? 1 : 2 : 0);
    return before + day - 1 - EPOCH;
  }

  /** The second of nineteen characters in the layout of a date with a time. */
  private static long epochSecond(byte[] b, int at) {
    long epochDay = epochDay(b, at);
    int hour = two(b, at + 11);
    int minute = two(b, at + 14);
    int second = two(b, at + 17);
    return epochDay == REPORTED || hour > 23 || minute > 59 || second > 59 ? REPORTED
        : epochDay * SECONDS_PER_DAY + hour * 3600 + minute * 60 + second;
  }

  private static long wordsDate(byte[] b, int start, int end, byte[] scratch) {
    return end - start == DATE
        ? epochDay((long) WORD.get(b, start), (long) WORD.get(b, start + 2)) : REPORTED;
  }

  private static long wordsDateTime(byte[] b, int start, int end, byte[] scratch) {
    if (end - start != DATE_TIME || !separator(b[start + 10])) {
      return REPORTED;
    }
    long epochDay = epochDay((long) WORD.get(b, start), (long) WORD.get(b, start + 2));
    long x = (long) WORD.get(b, start + 11) ^ CLOCK;
    long numbers = 10 * x + (x >>> 8) & NUMBERS;
    if (epochDay == REPORTED || ((x | x + TAIL_ROOM | numbers + CLOCK_ROOM) & HIGH_BITS) != 0) {
      return REPORTED;
    }
    return epochDay * SECONDS_PER_DAY + (numbers & 0xFF) * 3600 + (numbers >>> 24 & 0xFF) * 60
        + (numbers >>> 48);
  }

  private static long epochDay(long head, long tail) {
    long h = head ^ HEAD;
    long x = tail ^ TAIL;
    long numbers = 10 * x + (x >>> 8) & NUMBERS;
    long year = 10 * h + (h >>> 8);
    long century = year & 0xFF;
    long low = year >>> 16 & 0xFF;
    long ifZero = low - 1;
    long leap = ((low | century & ifZero >>> 62) & 3) - 1 >>> 63;
    long month = MONTHS >>> (numbers >>> 22 & 0x3C);
    long day = numbers >>> 48;
    long odd = h | h + HEAD_ROOM | x | x + TAIL_ROOM | NOT_ZERO - numbers | numbers + MONTH_ROOM
        | 28 + (month & 3) + (month >>> 2 & leap) - day;
    if ((odd & HIGH_BITS) != 0) {
      return REPORTED;
    }
    long centuries = century + 1 - (ifZero >>> 63);
    long late = month >>> 3 & 1;
    return 36_525 * century + 365 * low + (low + 3 >>> 2) - centuries + (centuries + 3 >>> 2)
        + (489 * (numbers >>> 24 & 0xFF) - 480 >> 4) - 2 * late + (late & leap) + day - 1 - EPOCH;
  }

  // ---------------------------------------------------------------------------------------------
  // Several texts at once, a block of rows at a time

  /** Returns the count of the rows it reports. */
  static int lanes(Texts t, boolean time) {
    int reported = 0;
    for (int from = 0; from < t.rows; from += BLOCK) {
      int count = Math.min(BLOCK, t.rows - from);
      load(t, time, from, count);
      long bits;
      if (count == BLOCK) {
        bits = parse(t, time, t.values, from);
      } else {
        // A word of zeros has no digit, so the rows past the last one are reported.
        Arrays.fill(t.head, count, BLOCK, 0);
        bits = parse(t, time, t.block, 0);
        System.arraycopy(t.block, 0, t.values, from, count);
      }
      t.parsed[from / BLOCK] = bits;
      reported += count - Long.bitCount(bits);
    }
    return reported;
  }

  /**
   * The words of {@code count} rows, for {@code parse} to read as vectors. Whole blocks go by, so
   * that a vector is not read right after the stores of its lanes, which a CPU makes wait.
   *
   * <p>There is no branch on the length. A row of another length gets the high bit of a byte, which
   * no digit and no separator has. If it starts too near the end of the array, its words are read
   * before it.
   */
  private static void load(Texts t, boolean time, int from, int count) {
    byte[] b = t.bytes;
    int length = time ? DATE_TIME : DATE;
    int last = b.length - length;
    if (last < 0) {
      Arrays.fill(t.head, 0, count, 0);
      return;
    }
    for (int i = 0; i < count; i++) {
      int start = t.offsets[from + i];
      int other = t.offsets[from + i + 1] - start ^ length;
      int at = Math.min(start, last);
      t.head[i] = (long) WORD.get(b, at) | (other | -other) & Long.MIN_VALUE;
      t.tail[i] = (long) WORD.get(b, at + (time ? 3 : 2));
      if (time) {
        t.clock[i] = (long) WORD.get(b, at + 11);
      }
    }
  }

  /** What {@code lanes} takes to load alone: every word is loaded, and read into a vector. */
  static long loads(Texts t, boolean time) {
    long all = 0;
    for (int from = 0; from < t.rows; from += BLOCK) {
      load(t, time, from, Math.min(BLOCK, t.rows - from));
      all ^= read(t, time);
    }
    return all;
  }

  private static long read(Texts t, boolean time) {
    LongVector all = LongVector.zero(LONGS);
    for (int i = 0; i < BLOCK; i += LANES) {
      LongVector row = LongVector.fromArray(LONGS, t.head, i)
          .lanewise(XOR, LongVector.fromArray(LONGS, t.tail, i));
      if (time) {
        row = row.lanewise(XOR, LongVector.fromArray(LONGS, t.clock, i));
      }
      all = row.lanewise(XOR, all);
    }
    return all.reduceLanes(XOR);
  }

  /**
   * A factor below 2^32 for lanes below 2^32. AVX2 has no product of 64-bit lanes, and C2 makes one
   * of 32-bit halves where it sees that both upper halves are 0, as in {@link EpochUnits}.
   */
  private static LongVector factor(long c) {
    return LongVector.broadcast(LONGS, c << 32).lanewise(LSHR, 32);
  }

  /**
   * Parses the block that is loaded, to {@code to} from {@code at} on, and returns the bits of the
   * rows parsed. The arithmetic is that of {@code epochDay} of two words.
   *
   * <p>No step is a method of its own. C2 takes in only so much code that is not the Vector API's,
   * and past that a call stays a call, whose vectors are objects.
   */
  private static long parse(Texts t, boolean time, long[] to, int at) {
    LongVector by36525 = factor(36_525);
    LongVector by365 = factor(365);
    LongVector by489 = factor(489);
    LongVector by60 = factor(60);
    LongVector toMinutes = factor(60 << 24 | 1);
    LongVector by86400 = factor(SECONDS_PER_DAY);
    long bits = 0;
    for (int i = 0; i < BLOCK; i += LANES) {
      LongVector h = LongVector.fromArray(LONGS, t.head, i).lanewise(XOR, HEAD);
      LongVector odd = h.or(h.add(HEAD_ROOM));
      LongVector tail = LongVector.fromArray(LONGS, t.tail, i);
      if (time) {
        // The number is negative if the character is a space or a T, and else at least 0.
        LongVector c = tail.lanewise(LSHR, 56);
        odd = odd.or(c.lanewise(XOR, ' ').sub(1).or(c.lanewise(XOR, 'T').sub(1)).not());
        tail = tail.lanewise(LSHL, 8).or('0');
      }
      LongVector x = tail.lanewise(XOR, TAIL);
      LongVector numbers = x.lanewise(LSHL, 3).add(x.lanewise(LSHL, 1)).add(x.lanewise(LSHR, 8))
          .and(NUMBERS);
      odd = odd.or(x).or(x.add(TAIL_ROOM))
          .or(numbers.broadcast(NOT_ZERO).sub(numbers)).or(numbers.add(MONTH_ROOM));

      LongVector year = h.lanewise(LSHL, 3).add(h.lanewise(LSHL, 1)).add(h.lanewise(LSHR, 8));
      LongVector century = year.and(0xFF);
      LongVector low = year.lanewise(LSHR, 16).and(0xFF);
      LongVector ifZero = low.sub(1);
      LongVector leap = century.and(ifZero.lanewise(LSHR, 62)).or(low).and(3).sub(1)
          .lanewise(LSHR, 63);
      LongVector month = numbers.broadcast(MONTHS)
          .lanewise(LSHR, numbers.lanewise(LSHR, 22).and(0x3C));
      LongVector day = numbers.lanewise(LSHR, 48);
      odd = odd.or(month.and(3).add(28).add(month.lanewise(LSHR, 2).and(leap)).sub(day));

      LongVector centuries = century.add(1).sub(ifZero.lanewise(LSHR, 63));
      LongVector late = month.lanewise(LSHR, 3).and(1);
      LongVector days = century.mul(by36525).add(low.mul(by365))
          .add(low.add(3).lanewise(LSHR, 2))
          .sub(centuries).add(centuries.add(3).lanewise(LSHR, 2))
          .add(numbers.lanewise(LSHR, 24).and(0xFF).mul(by489).sub(480).lanewise(LSHR, 4))
          .sub(late.add(late)).add(late.and(leap)).add(day);
      LongVector value;
      if (time) {
        LongVector y = LongVector.fromArray(LONGS, t.clock, i).lanewise(XOR, CLOCK);
        LongVector clock = y.lanewise(LSHL, 3).add(y.lanewise(LSHL, 1)).add(y.lanewise(LSHR, 8))
            .and(NUMBERS);
        odd = odd.or(y).or(y.add(TAIL_ROOM)).or(clock.add(CLOCK_ROOM));
        // The hour is in byte 0 and the minute in byte 3, so byte 3 on of the product is
        // 60 hours and the minutes.
        LongVector minutes = clock.and(LOW32).mul(toMinutes).lanewise(LSHR, 24).and(0xFF_FFFF);
        value = days.and(LOW32).mul(by86400).add(minutes.mul(by60))
            .add(clock.lanewise(LSHR, 48)).sub((EPOCH + 1) * SECONDS_PER_DAY);
      } else {
        value = days.sub(EPOCH + 1);
      }

      LongVector high = odd.and(HIGH_BITS);
      if (NO_MASK) {
        LongVector good = high.lanewise(LSHR, 7).sub(1).lanewise(ASHR, 63);
        value.and(good).intoArray(to, at + i);
        bits |= good.and(BIT_OF_LANE).reduceLanes(VectorOperators.OR) << i;
      } else {
        VectorMask<Long> good = high.compare(VectorOperators.EQ, 0);
        value.broadcast(0).blend(value, good).intoArray(to, at + i);
        bits |= good.toLong() << i;
      }
    }
    return bits;
  }
}

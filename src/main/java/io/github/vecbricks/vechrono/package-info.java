/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */

/**
 * The {@code java.time} API over arrays, with SIMD through the Java Vector API: instants, local
 * date-times and zoned date-times as arrays of longs, converted between them in a time zone, with
 * the results of {@code java.time}.
 *
 * <h2 id="start">Where to start</h2>
 *
 * <ul>
 * <li>{@link io.github.vecbricks.vechrono.InstantVector}: an array of {@code Instant}s, made from
 *     epoch seconds, milliseconds or microseconds. {@code atZone} puts it in a zone.
 * <li>{@link io.github.vecbricks.vechrono.LocalDateTimeVector}: an array of {@code LocalDateTime}s.
 *     {@code ofInstant} and {@code atZone} convert, and it has the fields, such as {@code getYear}.
 * <li>{@link io.github.vecbricks.vechrono.ZonedDateTimeVector}: an array of {@code ZonedDateTime}s
 * of one zone, made by {@code atZone} and {@code ofLocal}. For the instants of local times, call
 *     {@code atZone(zone).toInstant()}, or {@code toEpochSecond()} on the zoned array.
 * <li>{@link io.github.vecbricks.vechrono.VChrono}: only for code that writes its own vector loop.
 * </ul>
 *
 * <p>Use it for many values in one zone. Keep {@code java.time} for a few values, for rows that
 * each have a zone of their own (or group them by zone first), for parsing and formatting, and for
 * methods that these classes do not have.
 *
 * <h2 id="program">A small program</h2>
 *
 * <p>Microseconds with a null row, their local hour in New York:
 *
 * {@snippet :
 * ZoneId zone = ZoneId.of("America/New_York");
 * long[] epochMicro = {0L, 0L, 1_700_000_000_000_000L};  // the middle row is null
 * long[] valid = {0b101L};                               // one bit a row, the first row lowest
 * InstantVector instants = InstantVector.ofEpochMicros(epochMicro, valid);
 * ZonedDateTimeVector zoned = instants.atZone(zone);
 * long[] hour = zoned.getHour();
 * long[] bits = zoned.validArray();                      // null if every row is valid
 * for (int i = 0; i < zoned.length(); i++) {
 *   boolean isNull = bits != null && (bits[i >>> 6] >>> i & 1) == 0;
 *   System.out.println(isNull ? "null" : hour[i]);
 * }
 * }
 *
 * <h2 id="jvm">What the JVM needs</h2>
 *
 * <p>The Maven coordinates are {@code io.github.vecbricks:vechrono}; the module name is
 * {@code io.github.vecbricks.vechrono}. It needs JDK 25 and the module
 * {@code jdk.incubator.vector}. On the class path, pass {@code --add-modules jdk.incubator.vector}
 * to {@code java}, tests included; without it the first call throws {@code NoClassDefFoundError}.
 * {@code javac} needs the option only for code that itself names a type of that module, such as
 * {@code LongVector}. A program with a {@code module-info.java} says {@code requires
 * jdk.incubator.vector;} there instead. The JVM warns that it uses an incubator module, which is
 * expected.
 *
 * <h2 id="values">Values and nulls</h2>
 *
 * <p>A value is {@code java.time}'s: the seconds since the epoch and the nanosecond of the second,
 * in two arrays. For a local time the seconds are those it would have at UTC.
 *
 * <p>Nulls are a bitmap, a bit a row, the lowest bit of the first {@code long} first: row {@code i}
 * is bit {@code i % 64} of {@code bitmap[i / 64]}. A set bit is a valid row, and a null bitmap
 * means that every row is valid. A bitmap needs at least {@code (rows + 63) / 64} longs: a shorter
 * one throws {@code IllegalArgumentException}. A row of a result is valid where it is in each
 * input. The words of a row that is not valid are unspecified, and such a row never makes a call
 * throw. A method that returns a {@code long[]}, such as a getter, returns no bitmap: take the
 * object's {@code validArray()}.
 *
 * <h2 id="results">Results you can reuse</h2>
 *
 * <p>A method that returns values has a form that makes its result and one that writes into its
 * last argument, which must have as many rows and may be the receiver: another length throws
 * {@code IllegalArgumentException}. The three array types have no public constructor, so keep the
 * object that a call returned and pass it to the next one. Where one array holds two different
 * words of a call, the result is unspecified. After warm-up the form with a result usually
 * allocates nothing. It does allocate for a bitmap that a result needs for the first time, for what
 * a zone or a thread needs at its first call, for a call in another zone than the last one, for
 * {@code get} of a field that {@code java.time} computes, and for a zone that
 * {@link io.github.vecbricks.vechrono.ZoneData#served} says is not served.
 *
 * <h2 id="errors">The contract and errors</h2>
 *
 * <p>The contract, which no version changes: for a zone's rules read on the running JVM, each valid
 * row of each method equals the result of the {@code java.time} method of the same name on that
 * row's value, with that JVM's rules, to the nanosecond. A method that {@code java.time} does not
 * have says which call it stands for. A call throws the exception {@code java.time} throws for the
 * first valid row it throws for, such as {@code DateTimeException} past the least or the greatest
 * value of the type, and {@code ArithmeticException} where a long overflows; the arrays of the
 * result are then unspecified. The library holds no time-zone data: it reads the rules of the JVM
 * it runs in.
 *
 * <p>An object is as safe to share between threads as its arrays are.
 *
 * <h2 id="speed">When it is fast</h2>
 *
 * <p>A call that converts in a zone looks at the least and the greatest value of the valid rows and
 * counts the changes of the zone's offset between them. Up to 8 changes, about four years where
 * summer time is kept, each value is compared with those changes, which is fast. Over more, it
 * depends on the method. {@code
 * ofInstant} and {@code InstantVector.atZone} use a table of the years 1900 to 2100, and search for
 * each value outside them. {@code LocalDateTimeVector.atZone}, {@code ofLocal}, and the truncation
 * and overlap methods of {@code ZonedDateTimeVector}, search for one row at a time. So pass one
 * batch of close values in a call, not a whole column of values that lie years apart. Each class
 * says more, also where a plain loop or {@code java.time} is faster. The measurements are on the <a
 * href="https://github.com/vecbricks/vechrono/blob/main/bench/results/README.md">results
 * page</a>.
 *
 * <p>The base level, {@link io.github.vecbricks.vechrono.VChrono}, works on one vector, each word a
 * lane of a {@code LongVector}. It holds the contract inside the domain it was given; its micros
 * and one-long arms equal it through their conversions. A lane that is not live holds the first
 * argument's bits.
 */
package io.github.vecbricks.vechrono;

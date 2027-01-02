/*
 * Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
 * express or implied. See the License for the specific language governing permissions and
 * limitations under the License.
 */

/**
 * The {@code java.time} API over arrays, with SIMD through the Java Vector API: instants, dates,
 * local date-times and zoned date-times as arrays of longs, converted between them in a time
 * zone, with the results of {@code java.time}.
 *
 * <h2 id="start">Where to start</h2>
 *
 * <ul>
 * <li>{@link io.github.vecbricks.vechrono.InstantVector}: an array of {@code Instant}s, made from
 *     epoch seconds, milliseconds or microseconds. {@code atZone} puts it in a zone.
 * <li>{@link io.github.vecbricks.vechrono.LocalDateTimeVector}: an array of {@code LocalDateTime}s.
 *     {@code of} makes it from years to nanoseconds, {@code ofInstant} and {@code atZone} convert,
 *     and it has the fields, such as {@code getYear}, the sums of days to years, such as
 *     {@code plusMonths}, and {@code until}.
 * <li>{@link io.github.vecbricks.vechrono.LocalDateVector}: an array of {@code LocalDate}s, made
 *     from epoch days, from years, months and days, or by {@code toLocalDate}. It has the fields,
 *     such as {@code getYear}, {@code lengthOfMonth}, the same sums, and {@code until}.
 * <li>{@link io.github.vecbricks.vechrono.ZonedDateTimeVector}: an array of {@code ZonedDateTime}s
 * of one zone, made by {@code atZone} and {@code ofLocal}. For the instants of local times, call
 *     {@code atZone(zone).toInstant()}, or {@code toEpochSecond()} on the zoned array. As in
 *     {@code java.time}, a local time in a gap moves later by the gap's length, and one in an
 *     overlap takes the earlier offset.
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
 * LocalDateTimeVector local = LocalDateTimeVector.ofInstant(instants, zone);
 * long[] hour = local.getHour();
 * long[] bits = local.validArray();                      // null: every row is valid
 * for (int i = 0; i < local.length(); i++) {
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
 * in two arrays. For a local time the seconds are those it would have at UTC. A date is one array,
 * of the days since 1970-01-01.
 *
 * <p>Nulls are a bitmap, a bit a row, the lowest bit of the first {@code long} first: row {@code i}
 * is bit {@code i % 64} of {@code bitmap[i / 64]}. A set bit is a valid row, and a null bitmap
 * means that every row is valid. A bitmap needs at least {@code (rows + 63) / 64} longs: a shorter
 * one throws {@code IllegalArgumentException}. A row of a result is valid where it is in each
 * input. The values of a row that is not valid are unspecified, and such a row never makes a call
 * throw. A method that returns a {@code long[]} or an {@code int[]}, such as a getter, returns no
 * bitmap: take the object's {@code validArray()}. For {@code toEpochSecond(offset, valid, result)}
 * with an array of offsets, the valid rows are those of both {@code validArray()} and the
 * {@code valid} you passed, and for {@code until} they are those of both objects.
 *
 * <h2 id="results">Results you can reuse</h2>
 *
 * <p>A method that returns values has a form that makes its result and one that writes into its
 * last argument, which must have as many rows and may be the receiver: another length throws
 * {@code IllegalArgumentException}. So do arrays of one call whose lengths differ, such as seconds
 * and nanoseconds. The array types have no public constructor, so keep the object that a call
 * returned and pass it to the next one. Do not give one {@code long[]} to a call for two different
 * things, such as the seconds and the nanoseconds: the result is then unspecified.
 *
 * <p>A method that makes an object copies your arrays and your bitmap into it. Only {@code wrap}
 * shares them: a later change of either is seen in the other.
 *
 * <p>After warm-up the form with a result usually
 * allocates nothing. It does allocate for a bitmap that a result needs for the first time, for what
 * a zone or a thread needs at its first call, for a call in another zone than the last one, for
 * {@code get} of a field that {@code java.time} computes, for a call that first runs {@code
 * java.time} on each valid row, as {@code until} can in {@code NANOS}, and for a zone that
 * {@link io.github.vecbricks.vechrono.ZoneData#served} says is not served.
 *
 * <h2 id="errors">The contract and errors</h2>
 *
 * <p>The contract, which no version changes: for a zone's rules read on the running JVM, each valid
 * row of each method equals the result of the {@code java.time} method of the same name on that
 * row's value, with that JVM's rules, to the nanosecond. A method that {@code java.time} does not
 * have says which call it stands for. A call throws the exception {@code java.time} throws for the
 * first valid row it throws for, such as {@code DateTimeException} past the least or the greatest
 * value of the type, and {@code ArithmeticException} where a long or an int overflows; the
 * arrays of the result are then unspecified. The library holds no time-zone data: it reads the
 * rules of the JVM it runs in.
 *
 * <p>An object is as safe to share between threads as its arrays are: do not read a result in one
 * thread while a call in another writes it.
 *
 * <h2 id="speed">When it is fast</h2>
 *
 * <p>The first calls in a JVM can be much slower than the same work in {@code java.time}: until the
 * JIT's optimizing compiler has compiled a loop, its vectors can be objects on the heap. What
 * follows, and the measurements, are about code that has warmed up.
 *
 * <p>A call that converts in a zone looks at the least and the greatest value of the valid rows
 * and counts the changes of the zone's offset between them. Up to 8 changes, about four years
 * where summer time is kept, each value is compared with those changes, which is fast. Over more,
 * it uses tables of the years 1900 to 2100, one for instants and one for local times, and searches
 * for each value outside them. So pass one batch of close values in a call, not a whole column of
 * values that lie years apart. Each class says more, also where a plain loop or {@code java.time}
 * is faster. The measurements are on the <a
 * href="https://github.com/vecbricks/vechrono/blob/main/bench/results/README.md">results page</a>.
 *
 * <p>The base level, {@link io.github.vecbricks.vechrono.VChrono}, works on one vector. Each lane,
 * a position of a {@code LongVector}, holds one value: its seconds in one vector and its
 * nanoseconds in another. It keeps the contract for the range that its steps or table were made
 * for. Its forms for microseconds, and for one long of nanoseconds, give the same results in those
 * units. A lane that a mask leaves out keeps what the first argument had there.
 */
package io.github.vecbricks.vechrono;

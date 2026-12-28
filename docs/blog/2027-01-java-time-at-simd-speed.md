# java.time at SIMD speed: the same answers, a whole vector at a time

<!-- DRAFT 5, 27 December 2026. The numbers are medians of bench/results/array-types-*epyc9v74*.txt, as
     `docs/blog/figures.py numbers <512 bits> <128 bits>` prints them, rounded.
     Before publishing: the nightly fuzz of the array types must be on main and green. -->

**In short.** Spark answers many questions about a timestamp by calling `java.time` once for each
row. [vechrono](https://github.com/vecbricks/vechrono) is `java.time` for arrays: the same names,
the same answers to the nanosecond, and a whole vector of values at a time. Converting timestamps to
local time takes 0.4 ns a value on a CPU with 512-bit vectors, 24 times less than the best plain
loop.

## What hour(ts) costs

Take a query that everybody has written:

```sql
SELECT hour(ts), count(*) FROM events GROUP BY hour(ts)
```

A timestamp in Spark is one long, the microseconds since 1970. To find its hour in your session's
time zone, Spark asks Java. This is its code, shortened:

```scala
microsToInstant(micros).atZone(zoneId).toLocalDateTime.getHour
```

It is good code: short, clear and right, because `java.time` is right. It also goes through three
objects to read one number, an `Instant`, a `ZonedDateTime` and a `LocalDateTime`. Then the next row
comes, and it all happens again. For a billion rows, a billion times.

`minute`, `from_utc_timestamp` and a cast of a timestamp to a date take the same road. If your table
has timestamps, you pay for it many times a day.

## Your CPU can do eight at once

For twenty years CPUs have had instructions that do one thing to several numbers together. They are
called SIMD: single instruction, multiple data. On a server with AVX-512, one addition adds eight
longs. Say you want the New York time of eight events:

[![Eight UTC times become New York times: one after another with java.time, or all together with vechrono.](img/one-or-eight.svg)](img/one-or-eight.svg)

Engines written in C++ are built on this. Java can do it too now, with the
[Vector API](https://openjdk.org/jeps/508). What was missing is a date library that uses it.
`java.time` was designed for one value: each method takes one object and returns one object, and no
compiler turns that into vector code for you.

## The same code, for an array

This is `java.time`, for one value:

```java
LocalDateTime local = LocalDateTime.ofInstant(instant, zone);
Instant back = local.atZone(zone).toInstant();
```

And this is vechrono, for an array:

```java
LocalDateTimeVector local = LocalDateTimeVector.ofInstant(instants, zone);
InstantVector back = local.atZone(zone).toInstant();
```

If you can read the first, you can read the second. That is on purpose. The names, the meaning and
even the exceptions are those of `java.time`, so you can move a loop over line by line.

The instants come from two arrays of longs, the seconds since 1970 and the nanoseconds within the
second:

```java
InstantVector instants = InstantVector.ofEpochSecond(second, nano);
```

If you have Spark's microseconds, split them first, in a loop over the rows:

```java
second[i] = Math.floorDiv(micros[i], 1_000_000L);
nano[i] = Math.floorMod(micros[i], 1_000_000L) * 1_000L;
```

The times below start from an `InstantVector` that is already made. They include neither this step
nor `ofEpochSecond`.

## What you get

**Speed.** On an array of 4096 timestamps from one year:

[![From an instant to local time: java.time takes 40 ns a value, the best plain loop 10 ns, vechrono 0.4 ns.](img/speed.svg)](img/speed.svg)

The gain can be above eight, even with eight longs in a vector: the plain loop searches for the
zone's offset again for each row. vechrono finds the clock changes in the array's range once, so no
row has to search.

**No garbage.** The loop over `java.time` makes 92 bytes of objects for each value. vechrono
writes into arrays that you can use again, so there is nothing to collect.

**The same answers.** Fast date code is easy to write if it may be wrong twice a year. vechrono's
promise is that each row equals what `java.time` returns on your JVM, to the nanosecond, in every
time zone the JDK has. I do not ask you to trust that: a job compares the two every night. It checks
the conversions underneath around every clock change of about 600 time zones, and the array types
you see here on random values.

**Nothing to tune.** You give it an array and a time zone. How to go through it fastest is its
problem.

## When it helps less

Timings of a loop are not timings of a query. A query gains as much as it spends in date functions,
and reading the data may cost more. Beyond that:

- **Short arrays** gain less, since each call has some work to do first: 4.6 times at 64 values.
- **Timestamps spread over many years** gain less, since the clocks change twice in most of them.
  Over ten years, the way to local time is still 6 times faster than the best plain loop. The
  way back is about 1.8 times faster than `java.time` there, and a good plain loop is a
  little faster than vechrono.
- **A date far away**, such as 9999-12-31 for "no date", costs some time. On the way to local
  time, 4096 values with one such date take 1.4 ns a value in place of 0.66, which is still 13 times
  faster than the plain loop. On the way back, vechrono then searches for each row.
- **Older or smaller CPUs** have narrower vectors. With two longs in a vector it is 13 times. I
  measured that on the same CPU, limited to 128-bit vectors, so a real smaller CPU may differ.
- **JVM starts differ.** The three times in the figure are medians over 12 to 22 starts. In 7 of 22, vechrono
  took 0.55 to 1.03 ns instead of about 0.42. The comparisons in this list rest on fewer starts.
- **Not all of `java.time` is there.** 0.2.0 has instants, local and zoned date-times, the
  conversions between them, adding seconds and nanoseconds, the fields such as `getHour`, and
  `truncatedTo`. So it does all of `hour(ts)`: `instants.atZone(zone).getHour()`. For the hour
  and the year, on three CPUs, that is 2.4 to 25 times as fast as `java.time`, and 1.8 to 8.3 times as fast as the
  best plain loop. Over two centuries the gain is smaller. No CPU without AVX-512 was measured for
  this. Adding months or days, and formatting, are not there.

It needs JDK 25 with `--add-modules jdk.incubator.vector`, as the Vector API is still incubating.

## What this means for Spark

Apache Spark does not use vechrono, and adding the jar to your cluster will not make `hour(ts)`
faster. I wrote it for [Varka](https://github.com/vecbricks/varka), my fork of Spark that compiles
SQL expressions to vector code. Varka's functions for timestamps with a time zone come next. I
build and test each idea here first, against `java.time`, and then bring it to the engine.

But vechrono knows nothing about Spark or Varka. If your own Java or Scala code loops over
timestamps, in a data source, a batch function or a service, you can use it today:

```xml
<dependency>
  <groupId>io.github.vecbricks</groupId>
  <artifactId>vechrono</artifactId>
  <version>0.2.0</version>
</dependency>
```

If you find a row that differs from `java.time`, that is a bug, and I would like to
[hear about it](https://github.com/vecbricks/vechrono/issues).

## How these were measured

One thread of an AMD EPYC 9V74 in a GitHub runner, OpenJDK 25.0.5, the zone America/New_York, 4096
values a call where nothing else is said. vechrono writes into a result that is there. The loop over
`java.time` runs over an array of `Instant` and makes the `LocalDateTime` objects. The best plain
loop is the faster of two over arrays of longs: one asks
`rules.getOffset(Instant.ofEpochSecond(second))` for each row, the other searches the zone's changes
in an array. The files, with an EPYC 7763 beside it, are in
[bench/results](https://github.com/vecbricks/vechrono/tree/main/bench/results).

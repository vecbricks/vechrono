# java.time at SIMD speed: the same answers, a whole vector at a time

<!-- DRAFT 3, 26 December 2026, for Spark users and developers. Text in [[double brackets]] waits
     for a number from the release's results files, or for a figure made from them. No number about
     speed is added by hand. Each is a row of the release's files, all from one CPU:
     `docs/blog/figures.py numbers <512 bits> <128 bits>` prints them all. The rows are of
     JavaTimeBenchmark, with inputs = year and size = 4096 where nothing else is said:
     N1  vechronoOfInstant at 512 bits, into a result that is there
     N2  javaTimeOfInstant in the same run: LocalDateTime.ofInstant over an array of objects
     N3  the best plain loop over arrays of longs in the same run: the faster of
         scalarLongsOfInstant, which asks ZoneRules, and scalarSearchOfInstant, which searches the
         zone's changes; the script chooses it for each ratio and prints its name
     N4  N3 / N1, the headline: over the best plain loop
     N5  javaTimeOfInstant:gc.alloc.rate.norm of the same run: bytes allocated a value
     N6  as N4, with size = 64
     N7  as N4, from the run at 128 bits on the same CPU
     N8  as N4, with inputs = decade
     N9  javaTimeAtZone / vechronoAtZone with inputs = decade, at 512 bits; scalarSearchAtZone is
         the faster of the two there, which the sentence says: check it with the final files -->

**In short.** Spark answers many questions about a timestamp by calling `java.time` once for each
row. [vechrono](https://github.com/vecbricks/vechrono) is `java.time` for arrays: the same names,
the same answers to the nanosecond, and a whole vector of values at a time. Converting timestamps to
local time takes [[N1]] ns a value on a CPU with 512-bit vectors, [[N4]] times less than the best
plain loop.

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
longs.

[![Eight timestamps make eight trips through java.time, or one trip through vechrono, side by side in a vector.](img/one-or-eight.svg)](img/one-or-eight.svg)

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

The times below do not include this step.

## What you get

**Speed.** On an array of 4096 timestamps from one year:

[[Figure: ns a value for java.time over objects (N2), the best plain loop (N3) and vechrono (N1),
at 512 bits.]]

The gain can be above eight, even with eight longs in a vector: the plain loop searches for the
zone's offset again for each row. vechrono finds the clock changes in the array's range once, so no
row has to search.

**No garbage.** The loop over `java.time` makes [[N5]] bytes of objects for each value. vechrono
writes into arrays that you can use again, so there is nothing to collect.

**The same answers.** Fast date code is easy to write if it may be wrong twice a year. vechrono's
promise is that each row equals what `java.time` returns on your JVM, to the nanosecond, in every
time zone the JDK has. I do not ask you to trust that: a job compares the two every night. It checks
the conversions underneath around every clock change of about 600 time zones, and the array types
you see here on random values. [[CHECK: fuzz of the array types merged]]

**Nothing to tune.** You give it an array and a time zone. How to go through it fastest is its
problem.

## When it helps less

Timings of a loop are not timings of a query. A query gains as much as it spends in date functions,
and reading the data may cost more. Beyond that:

- **Short arrays** gain less, since each call has some work to do first: [[N6]] times at 64 values.
- **Timestamps spread over many years** gain less, since the clocks change twice in most of them.
  Over ten years, the way to local time is still [[N8]] times faster than the best plain loop. The
  way back is about [[N9]] times faster than `java.time` there, and a good plain loop is a
  little faster than vechrono.
- **Older or smaller CPUs** have narrower vectors. With two longs in a vector it is [[N7]] times. I
  measured that on the same CPU, limited to 128-bit vectors, so a real smaller CPU may differ.
- **Not all of `java.time` is there.** 0.1.0 has instants, local and zoned date-times, the
  conversions between them, and adding seconds and nanoseconds. **It has no `getHour` yet.** So it
  does the first part of `hour(ts)`, finding the local time, and leaves the last step to you.
  Months, truncation and formatting are not in it either.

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
  <version>0.1.0</version>
</dependency>
```

If you find a row that differs from `java.time`, that is a bug, and I would like to
[hear about it](https://github.com/vecbricks/vechrono/issues).

## How these were measured

[[The CPU, the JDK, the commit, and links to the release's results files. The best plain loop is the
faster of two over arrays of longs: one asks `rules.getOffset(Instant.ofEpochSecond(second))` for
each row, the other searches the zone's changes in an array. No number is from a laptop.]]

# vechrono

The `java.time` API on the Java Vector API. `InstantVector`, `LocalDateTimeVector` and
`ZonedDateTimeVector` hold an array of values each, and their methods carry `java.time`'s names
and meaning, so scalar code ports line for line:

```java
// java.time, one value at a time
LocalDateTime ldt = LocalDateTime.ofInstant(instant, zone);
Instant back = ldt.atZone(zone).toInstant();

// vechrono, an array of values at a time
LocalDateTimeVector ldt = LocalDateTimeVector.ofInstant(instant, zone);   // an InstantVector
InstantVector back = ldt.atZone(zone).toInstant();
```

Every valid row equals what `java.time` returns on the running JVM, to the nanosecond.

It is written for [Varka](https://github.com/vecbricks/varka), a vectorized expression compiler
for Apache Spark, as the reference and the test oracle of its datetime kernels, the way
[vfdlibm](https://github.com/vecbricks/vfdlibm) is for its math kernels. It has no dependency on
Spark or Varka and can be used on its own.

## Status

0.x, nothing released. The base level below and the three types are here; `PLAN.md`, "Scope, in
order", says what comes next.

## The contract

For a zone's rules read on the running JVM, each valid row of each method equals the result of the
`java.time` method of the same name on that row's value, with that JVM's rules, to the nanosecond.
A call throws the exception `java.time` throws when any valid row would. The base level is
exact inside the domain of the steps or the table it was given; outside it a lane's value is
unspecified, and nothing is checked or thrown. A lane that is not live holds the first argument's
bits.

A value is `java.time`'s: the seconds since the epoch and the nanosecond of the second, 0 to
999,999,999, as `Instant.getEpochSecond()` and `getNano()` hold them, over `java.time`'s whole
range. Both are arrays of longs, and a bitmap says which rows are valid.

Below the types is a base level, `VChrono`, for callers who write the loop and know their range,
such as [Varka](https://github.com/vecbricks/varka)'s kernels: the forms on one `LongVector`, over
steps and tables, with two named arms, Spark's (microseconds and the nanoseconds within them) and
one long of nanoseconds (the years 1677 to 2262).

**Time-zone data.** The library ships none. It reads the rules of the JVM it runs in, so its
answers move with that JVM's tzdb exactly as `java.time`'s do: two JVMs with two tzdb versions
give two answers, and each equals its own `java.time`.

## Supported JDKs

JDK 25 only, while the Vector API is incubating. Run with `--add-modules jdk.incubator.vector`.

## Building

    mvn -B verify

Java 25 and Maven 3.9 or later. `AGENTS.md` has the rules for working here.

## Licence

Apache License, Version 2.0: see `LICENSE` and `NOTICE`. The library contains no code from
OpenJDK, ThreeTen, Joda-Time or cctz, and no time-zone data.

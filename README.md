# vechrono

Batch forms of `java.time` on the Java Vector API: functions over `LongVector` lanes whose every
live lane equals what `java.time` returns on the running JVM, to the nanosecond. It converts an
instant to a local time and back in a named time zone, a vector of rows at a time.

It is written for [Varka](https://github.com/vecbricks/varka), a vectorized expression compiler
for Apache Spark, as the reference and the test oracle of its datetime kernels, the way
[vfdlibm](https://github.com/vecbricks/vfdlibm) is for its math kernels. It has no dependency on
Spark or Varka and can be used on its own.

## Status

0.x, nothing released. The repository holds the build and the plan; the first forms come one
pull request at a time (`PLAN.md`, "Scope, in order").

## The contract

For a zone's rules read on the running JVM, each live lane of each function equals the result of
the function's `java.time` definition on that lane's argument, with that JVM's rules, to the
nanosecond, for every lane inside the domain of the steps or the table it was given.

A value is two words: a lane of microseconds since the epoch and a lane of the nanoseconds within
the microsecond, 0 to 999. Each form also has a one-long arm, `micros * 1000 + nanos`, for the
years 1677 to 2262. A lane that is not live holds the first argument's bits.

| function | its `java.time` definition |
| :--- | :--- |
| `toLocal` | `LocalDateTime.ofInstant(instant, zone)` |
| `toInstant` | `LocalDateTime.atZone(zone).toInstant()`, or the gap's end under that rule |
| `toInstantKept` | `ZonedDateTime.ofLocal(local, zone, kept).toInstant()` |
| `plusNanos` | `Instant.plusNanos(delta)` |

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

# vechrono

vechrono is `java.time` for arrays. It has the names and the meaning of `java.time`, and works on
a whole vector of values at a time with the Java Vector API. Every valid row equals what
`java.time` returns on the same JVM, to the nanosecond.

It is for Java and Scala code that loops over many timestamps: a data source, a batch job, a
function of Apache Spark. It has no dependencies, and no code of Spark in it.

**For AI agents, and for a quick start:** [docs/USING.md](docs/USING.md) says when to use it and
when not, maps `java.time` calls to it, and has the setup, a full example and the usual errors.

## An example

The local time of each instant of an array, with `java.time`:

```java
static long[] localSeconds(long[] second, long[] nano, ZoneId zone) {
  long[] local = new long[second.length];
  for (int i = 0; i < second.length; i++) {
    Instant instant = Instant.ofEpochSecond(second[i], nano[i]);
    local[i] = LocalDateTime.ofInstant(instant, zone).toEpochSecond(ZoneOffset.UTC);
  }
  return local;
}
```

The same with vechrono:

```java
static long[] localSeconds(long[] second, long[] nano, ZoneId zone) {
  InstantVector instants = InstantVector.ofEpochSecond(second, nano);
  return LocalDateTimeVector.ofInstant(instants, zone).toEpochSecond(ZoneOffset.UTC);
}
```

The loop is gone and the names stay. The imports are `java.time.*` and
`io.github.vecbricks.vechrono.*`.

**Writing into a result you have.** Each conversion, sum and getter also has a form that takes its
result as the last argument, so a loop over batches of one length can use the same objects again:

```java
LocalDateTimeVector local = LocalDateTimeVector.ofInstant(monday, zone);
LocalDateTimeVector.ofInstant(tuesday, zone, local);   // overwrites local
```

**Nulls.** A bitmap says which rows are valid, one bit a row, the lowest bit of the first `long`
first. A row that is not valid never makes a call throw, and its numbers in a result mean nothing:

```java
InstantVector instants = InstantVector.ofEpochSecond(second, nano, valid);
```

**Spark's timestamps.** Spark holds a timestamp as one long of microseconds. The array types take
seconds and nanoseconds, so split it first:

```java
second[i] = Math.floorDiv(micros[i], 1_000_000L);
nano[i] = Math.floorMod(micros[i], 1_000_000L) * 1_000L;
```

## Using it

```xml
<dependency>
  <groupId>io.github.vecbricks</groupId>
  <artifactId>vechrono</artifactId>
  <version>0.1.0</version>
</dependency>
```

It needs **JDK 25**, and no other version for now, since the Vector API is still incubating. The JVM
loads an incubating module only when it is told to, so pass this option to `javac` and to `java`:

    --add-modules jdk.incubator.vector

A program with a `module-info.java` names the two modules there instead:

```java
module example {
  requires io.github.vecbricks.vechrono;
  requires jdk.incubator.vector;
}
```

`java` prints a warning that an incubator module is in use. That is expected.

## Speed

Nanoseconds a value, on 4096 values of one year in America/New_York. The plain loop is the faster of
two over arrays of longs, one with `ZoneRules` and one with a search of the zone's changes. vechrono
starts from an `InstantVector` or a `LocalDateTimeVector` that is there, and writes into a result
that is there.

| | `java.time` | plain loop | vechrono |
| :--- | ---: | ---: | ---: |
| instant to local time, EPYC 9V74, 512 bits | 40 | 10 | 0.42 |
| local time to instant, EPYC 9V74, 512 bits | 48 | 22 | 0.90 |
| instant to local time, EPYC 7763, 256 bits | 47 | 16 | 0.99 |
| local time to instant, EPYC 7763, 256 bits | 61 | 30 | 1.5 |

Each number is a median over many starts of the JVM, since the speed differs from start to start. A
plain loop is as fast or faster in these cases:

- `LocalDateTimeVector.atZone` over a range with more than 8 changes of the offset,
- `LocalDateTimeVector.ofInstant` over such a range, for its times outside the years 1900 to 2099,
- `InstantVector.plusNanos` on the EPYC 7763, and on 64 values at 128 bits on the EPYC 9V74.

In the first two cases it works a row at a time, and is 1.2 to 2.8 times as fast as `java.time`.

See [all the results](bench/results/README.md) and their files.

## What it has

| type | what a row is | methods |
| :--- | :--- | :--- |
| `InstantVector` | an `Instant` | `ofEpochSecond`, `plusSeconds`, `plusNanos`, `atZone`, `getEpochSecond`, `getNano` |
| `LocalDateTimeVector` | a `LocalDateTime` | `ofEpochSecond`, `ofInstant`, `atZone`, `toEpochSecond`, `getNano` |
| `ZonedDateTimeVector` | a `ZonedDateTime`, with one zone for all rows | `ofLocal`, `withEarlierOffsetAtOverlap`, `withLaterOffsetAtOverlap`, `toInstant`, `toLocalDateTime`, `toEpochSecond`, `getNano`, `getOffset`, `getZone` |

A few methods have no twin in `java.time`: `length`, `wrap`, which makes an object over your arrays
with no copy, and `secondArray`, `nanoArray`, `offsetArray` and `validArray`, which give out the
arrays themselves.

Below these types is `VChrono`, for code that writes its own vector loop and knows the range of
its values, such as the kernels of a query engine. Its methods take a `LongVector` and check no
value. They also have forms for microseconds, and for one long of nanoseconds.

| type | what it is | methods |
| :--- | :--- | :--- |
| `VChrono` | the conversions and sums on one vector; some conversions also take one value | `toLocal`, `toLocalMicros`, `toLocalNanos`, `toInstant`, `toInstantMicros`, `toInstantNanos`, `toInstantGapEnd`, `toInstantGapEndMicros`, `toInstantGapEndNanos`, `insideGap`, `toInstantKept`, `toInstantKeptMicros`, `toInstantKeptNanos`, `plusNanos`, `plusNanosNano`, `plusNanosMicros`, `plusNanosMicrosNano`, `plusNanosOneLong`, `splitNanos`, `splitNanosNano` |
| `Zones` | the cache of `ZoneData` | `of`, `cached` |
| `ZoneData` | the offset changes of one zone | `build`, `fixed`, `served`, `check`, `size`, `bytes`, `offsetSecondsAt`, `changes`, `localChanges`, `changesAt`, `changeOffsets`, `toLocalArgs`, `toInstantArgs` |
| `ZoneData.Check` | what the check of a `ZoneData` against `java.time` found | `stored`, `ruleChanges`, `gaps`, `overlaps`, `closestWindowsSeconds`, `compared`, `failure` |
| `ZoneSteps` | what `toLocal` needs for a range of instants | `of`, `ofMicros`, `ofNanos`, `count`, `unit`, `least`, `greatest` |
| `LocalSteps` | what `toInstant` needs for a range of local times | `of`, `ofMicros`, `ofNanos`, `rule`, `count`, `unit`, `least`, `greatest` |
| `ZoneTable` | the offsets of a zone from 1900 up to the start of 2100 | `has`, `hasMicros`, `hasNanos`, `of`, `ofMicros`, `ofNanos`, `unit`, `covers` |

`Resolve` names the rules for a local time in a gap or an overlap, and `ZoneSteps.Unit` the units.

## What it does not do yet

- **Fields and calendar arithmetic:** no `getHour`, `getYear`, `plusMonths`, `truncatedTo` or
  `until`. They come in later releases; `PLAN.md`, "Scope, in order", has the order.
- **Other types:** no arrays of `LocalDate`, `LocalTime`, `OffsetDateTime` or `Duration`.
- **Parsing and formatting** are not planned.

## The contract

For a zone's rules read on the running JVM, each valid row of each method equals the result of the
`java.time` method of the same name on that row's value, with that JVM's rules, to the nanosecond.
A call throws the exception `java.time` throws when any valid row would. A row that differs is a
bug: please [report it](https://github.com/vecbricks/vechrono/issues).

`VChrono` is exact inside the domain of the steps or the table it was given. Outside it a lane's
value is unspecified, and nothing is checked or thrown. A lane that is not live holds the first
argument's bits.

**Time-zone data.** The library ships none. It reads the rules of the JVM it runs in, so its
answers move with that JVM's tzdb exactly as `java.time`'s do: two JVMs with two tzdb versions
give two answers, and each equals its own `java.time`.

**Versions.** While the version is 0.x, a minor version may break the API and a patch may not. No
version changes the contract.

## Where it comes from

vechrono is written for [Varka](https://github.com/vecbricks/varka), a vectorized expression
compiler for Apache Spark, as the reference and the test oracle of its datetime kernels, the way
[vfdlibm](https://github.com/vecbricks/vfdlibm) is for its math kernels. Apache Spark itself does
not use it.

## Building

    mvn -B verify

Java 25 and Maven 3.9 or later. `AGENTS.md` has the rules for working here, and
`docs/RELEASING.md` the steps of a release.

## Licence

Apache License, Version 2.0: see `LICENSE` and `NOTICE`. The library contains no code from
OpenJDK, ThreeTen, Joda-Time or cctz, and no time-zone data.

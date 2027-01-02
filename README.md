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

**Writing into a result you have.** Each conversion, sum and getter, and `until`, also has a form that
takes its result as the last argument, so a loop over batches of one length can use the same objects
again:

```java
LocalDateTimeVector local = LocalDateTimeVector.ofInstant(monday, zone);
LocalDateTimeVector.ofInstant(tuesday, zone, local);   // overwrites local
```

**Nulls.** A bitmap says which rows are valid, one bit a row, the lowest bit of the first `long`
first. A row that is not valid never makes a call throw, and its numbers in a result mean nothing:

```java
InstantVector instants = InstantVector.ofEpochSecond(second, nano, valid);
```

**Spark's timestamps.** Spark holds a timestamp as one long of microseconds.
`InstantVector.ofEpochMicros(micros)` reads such longs as they are, and `toEpochMicros()` gives them
back. Where you need the seconds and nanoseconds yourself, such as for local times that you hold as
microseconds, split them like this:

```java
second[i] = Math.floorDiv(micros[i], 1_000_000L);
nano[i] = Math.floorMod(micros[i], 1_000_000L) * 1_000L;
```

## Using it

```xml
<dependency>
  <groupId>io.github.vecbricks</groupId>
  <artifactId>vechrono</artifactId>
  <version>0.3.0</version>
</dependency>
```

It needs **JDK 25**, and no other version for now, since the Vector API is still incubating. The JVM
loads an incubating module only when it is told to, so pass this option to `java`. `javac` needs it
only for code that names a type of the module, such as `LongVector`:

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

Each number in this table is a median over many starts of the JVM, since the speed differs from
start to start.

### The hour of a timestamp in a time zone

From epoch seconds and nanoseconds to the hour in America/New_York, as
`instants.atZone(zone).getHour()`. Nanoseconds a value, 4096 values. `java.time` runs
`Instant.ofEpochSecond(s, n).atZone(zone).getHour()` in a loop. The plain loop is the faster of the
two over arrays of longs, as above. These rows are from one run on each CPU. All three CPUs have
AVX-512, also where the vectors are narrower: no CPU without it was measured.

| CPU, vectors | the values span | `java.time` | plain loop | vechrono |
| :--- | :--- | ---: | ---: | ---: |
| EPYC 9V74, 512 bits | a year | 39.2 | 12.9 | 1.56 |
| Xeon 8573C, 256 bits | a year | 40.7 | 17.3 | 3.01 |
| Xeon 6975P-C, 128 bits | a year | 29.7 | 13.6 | 3.34 |
| EPYC 9V74, 512 bits | 1850 to 2050 | 32.5 | 12.5 | 7.08 |
| Xeon 8573C, 256 bits | 1850 to 2050 | 49.9 | 30.2 | 9.39 |
| Xeon 6975P-C, 128 bits | 1850 to 2050 | 36.1 | 23.0 | 9.62 |

The same runs have the year, and values of ten years. In all of them vechrono is 2.4 to 25 times
as fast as `java.time`, and 1.8 to 8.3 times as fast as the plain loop. Values over two centuries
are fast too, only less so.

### Many years in one call

`LocalDateTimeVector.atZone` and then `toInstant`, in America/New_York. Nanoseconds a value, 4096
values, one run on each CPU. The plain loop is the faster of the two, as above. In 0.2.0 the library
took 27.0 over ten years at 512 bits on the same CPU model, no faster than the plain loop.

| CPU, vectors | the values span | `java.time` | plain loop | vechrono |
| :--- | :--- | ---: | ---: | ---: |
| EPYC 9V74, 512 bits | ten years | 46.4 | 23.0 | 4.07 |
| EPYC 9V45, 256 bits | ten years | 41.3 | 18.6 | 3.87 |
| EPYC 9V74, 128 bits | ten years | 48.4 | 22.0 | 3.01 |
| EPYC 9V74, 512 bits | two centuries | 34.3 | 22.5 | 11.4 |
| EPYC 9V45, 256 bits | two centuries | 27.8 | 18.5 | 9.37 |
| EPYC 9V74, 128 bits | two centuries | 42.4 | 22.8 | 11.1 |

### Arrays of dates

Dates of 1900 to 2099, 4096 values, one run on each CPU. The first three columns of numbers are
nanoseconds a value on an EPYC 9V74 with 512-bit vectors. The others say how many times as fast as
`java.time` vechrono is: under 1 it is slower. *Of days* means that `java.time` makes each
`LocalDate` from its epoch day first. In all other rows but `of` and `toLocalDate` it reads
`LocalDate` objects that are there.

| | `java.time` | plain loop | vechrono | 512 bits, EPYC 9V74 | 256 bits, EPYC 7763 | 128 bits, EPYC 7763 | 128 bits, Neoverse N2 |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `of(year, month, dayOfMonth)` | 4.16 | 3.29 | 1.41 | 3.0 | 2.6 | 1.33 | 1.43 |
| `LocalDateTimeVector.toLocalDate` | 13.3 | 0.83 | 0.17 | 77 | 45 | 25 | 24 |
| `getYear`, of days | 3.24 | 4.44 | 1.30 | 2.5 | 1.62 | 0.82 | 0.50 |
| `getDayOfMonth`, of days | 5.52 | 4.81 | 1.26 | 4.4 | 2.9 | 1.48 | 1.02 |
| `lengthOfMonth`, of days | 8.20 | 5.46 | 1.79 | 4.6 | 3.8 | 1.90 | 0.81 |
| `plusDays` | 9.33 | 0.22 | 0.39 | 24 | 12 | 6.3 | 17 |
| `plusMonths` | 10.2 | 13.8 | 3.08 | 3.3 | 1.80 | 0.95 | 0.55 |
| `plusYears` | 7.71 | 13.6 | 2.38 | 3.2 | 1.71 | 0.92 | 0.69 |
| `until` in `DAYS` | 10.3 | 0.22 | 0.22 | 48 | 43 | 43 | 35 |
| `until` in `MONTHS` | 2.28 | 11.3 | 2.72 | 0.84 | 0.39 | 0.20 | 0.19 |
| `until` in `YEARS` | 2.91 | 12.5 | 2.99 | 0.97 | 0.47 | 0.24 | 0.22 |

`until` in months is slower than `java.time` on every CPU. With 128-bit vectors so are more of
these, and the plain loop is often as fast or faster. No row of vechrono allocates.

### Where vechrono does not win

- **`InstantVector.plusNanos` with 128-bit vectors.** With a delta for each value it is only about
  as fast as a plain loop on the EPYC 7763 and on Arm (Neoverse N2), and with 64 values no faster.
- **`truncatedTo` of local times.** To a minute a plain loop is 1.2 to 1.4 times as fast with 128-bit
  vectors, and 1.1 times with AVX2. To a millisecond it is 1.1 times as fast on Arm. To an hour or a
  day the library is as fast or faster. That is with 4096 values. With 64 a plain loop is faster to
  every unit with 128-bit vectors, and with AVX2 it is 1.6 times as fast to a minute, 1.1 times to a
  millisecond, and as fast to a day.
- **`getDayOfYear` at 128 bits** (EPYC 9V45): a plain loop over longs takes 5.71 ns a value, and
  vechrono 6.23.
- **`toEpochMicros` and `toEpochMilli` at 128 bits** (EPYC 9V45), when one value lies at the end of
  a long's range: a plain loop is faster.
- **`until` of dates in months or years**, from `LocalDate` objects that you hold. With 4096 values
  `java.time` is 1.2 times as fast in months with 512-bit vectors and as fast in years, 2.1 to 2.5
  times as fast with AVX2, and 4 to 5 times with 128-bit vectors. With 64 values it is 1.4 times as
  fast in both with 512-bit vectors.
- **Sums of months and years of dates with 128-bit vectors.** With 4096 values
  `java.time` is about as fast on the EPYC 7763 and 1.4 to 1.8 times as fast on Arm.
- **Fields of dates with 128-bit vectors.** `getYear` is slower than `java.time` even where it makes
  each `LocalDate` from its day first, and on Arm so is `lengthOfMonth`.
- **`plusDays` of dates.** A plain loop, which checks no range, is 1.7 times as fast with 512-bit
  vectors and 4096 values, and 4.1 times with 64. With narrower vectors it is 4 to 7 times as fast
  with both.
- **Objects that you hold already.** A `LocalDate` or a `LocalDateTime` keeps its year, month and
  day, so reading them from it is faster than computing them. For the hour, minute and second of
  local times, the objects are about as fast or faster with AVX2, and faster at 128 bits. A program
  that holds `ZonedDateTime` objects reads the year faster from them on each measured CPU, and the
  hour with 128-bit vectors.
- **Short arrays.** With 64 values, reading the hour, minute or second from `LocalDateTime` objects
  that you hold is as fast or faster on every measured CPU. `LocalDateTimeVector.toLocalDate` is
  then no faster than a plain loop with AVX2, and slower with 128-bit vectors.

See [all the results](bench/results/README.md) and their files.

## What it has

| type | what a row is | methods |
| :--- | :--- | :--- |
| `InstantVector` | an `Instant` | `ofEpochSecond`, `ofEpochMilli`, `ofEpochMicros`, `toEpochMilli`, `toEpochMicros`, `plusSeconds`, `plusNanos`, `truncatedTo`, `atZone`, `getEpochSecond`, `getNano` |
| `LocalDateVector`, after 0.3.0 | a `LocalDate` | `of`, `ofEpochDay` (of a `long[]` or an `int[]`), `toEpochDay`, `toEpochDayInt`, `atStartOfDay`, `getYear`, `getMonthValue`, `getDayOfMonth`, `getDayOfYear`, `get`, `lengthOfMonth`, `plusDays`, `plusWeeks`, `plusMonths`, `plusYears`, `minusDays`, `minusWeeks`, `minusMonths`, `minusYears`, `until` |
| `LocalDateTimeVector` | a `LocalDateTime` | `of` (of seven fields, after 0.3.0), `ofEpochSecond`, `ofInstant`, `atZone`, `toEpochSecond`, `toLocalDate` (after 0.3.0), `getYear`, `getMonthValue`, `getDayOfMonth`, `getDayOfYear`, `getHour`, `getMinute`, `getSecond`, `getNano`, `get`, `truncatedTo`, `plusDays`, `plusWeeks`, `plusMonths`, `plusYears`, `minusDays`, `minusWeeks`, `minusMonths`, `minusYears`, `until` (these nine after 0.3.0) |
| `ZonedDateTimeVector` | a `ZonedDateTime`, with one zone for all rows | `ofLocal`, `withEarlierOffsetAtOverlap`, `withLaterOffsetAtOverlap`, `toInstant`, `toLocalDateTime`, `toEpochSecond`, `getYear`, `getMonthValue`, `getDayOfMonth`, `getDayOfYear`, `getHour`, `getMinute`, `getSecond`, `getNano`, `get`, `truncatedTo`, `getOffset`, `getZone` |

The getters and `until` return a `long[]`. `get` takes a `TemporalField`, for the fields that
have no getter here, such as `local.get(ChronoField.DAY_OF_WEEK)`.

A few methods have no twin in `java.time`: `ofEpochMicros` and `toEpochMicros`; `toEpochDayInt`,
which returns an `int[]`; `length`; `wrap`, which makes an object over your arrays with no copy; and
`secondArray`, `nanoArray`, `offsetArray`, `epochDayArray` and `validArray`, which give out the
arrays themselves.

Below these types is `VChrono`, for code that writes its own vector loop and knows the range of
its values, such as the kernels of a query engine. Its methods take a `LongVector` and check no
value. The conversions, the sums, the fields, `truncatedTo`, `daysUntil` and `monthsUntil` also
have forms for microseconds, and for one long of nanoseconds.

| type | what it is | methods |
| :--- | :--- | :--- |
| `VChrono` | the conversions, sums, differences, fields and truncation on one vector; some conversions also take one value | `toLocal`, `toLocalMicros`, `toLocalNanos`, `toInstant`, `toInstantMicros`, `toInstantNanos`, `toInstantGapEnd`, `toInstantGapEndMicros`, `toInstantGapEndNanos`, `insideGap`, `toInstantKept`, `toInstantKeptMicros`, `toInstantKeptNanos`, `plusNanos`, `plusNanosNano`, `plusNanosMicros`, `plusNanosMicrosNano`, `plusNanosOneLong`, `splitNanos`, `splitNanosNano`, `splitMillis`, `splitMillisNano`, `splitMicros`, `splitMicrosNano`, `joinMillis`, `joinMicros`, `truncatedTo`, `truncatedToNano`, `truncatedToMicros`, `truncatedToMicrosNano`, `truncatedToNanos`, `secondsUntil`, `microsUntil`; and, each also with `Micros` and `Nanos` at the end of the name, `getHour`, `getMinute`, `getSecond`, `epochDay`, `getYear`, `getMonthValue`, `getDayOfMonth`, `getDayOfYear`, `dayOfWeek`, `quarterOfYear`, `weekOfWeekBasedYear`, `weekBasedYear`, `plusDays`, `plusMonths`, `plusYears`, `daysUntil`, `monthsUntil` (the sums of days to years and the four of `until` after 0.3.0) |
| `Zones` | the cache of `ZoneData` | `of`, `cached` |
| `ZoneData` | the offset changes of one zone | `build`, `fixed`, `served`, `check`, `size`, `bytes`, `offsetSecondsAt`, `changes`, `localChanges`, `changesAt`, `changeOffsets`, `toLocalArgs`, `toInstantArgs` |
| `ZoneData.Check` | what the check of a `ZoneData` against `java.time` found | `stored`, `ruleChanges`, `gaps`, `overlaps`, `closestWindowsSeconds`, `compared`, `failure` |
| `ZoneSteps` | what `toLocal` needs for a range of instants | `of`, `ofMicros`, `ofNanos`, `count`, `unit`, `least`, `greatest` |
| `LocalSteps` | what `toInstant` needs for a range of local times | `of`, `ofMicros`, `ofNanos`, `rule`, `count`, `unit`, `least`, `greatest` |
| `ZoneTable` | the offsets of a zone from 1900 up to the start of 2100 | `has`, `hasMicros`, `hasNanos`, `of`, `ofMicros`, `ofNanos`, `unit`, `covers` |

`Resolve` names the rules for a local time in a gap or an overlap, and `ZoneSteps.Unit` the units.

## What it does not do yet

- **Fields and calendar arithmetic:** no methods that set a field, such as `withHour`.
  `LocalDateVector` and `LocalDateTimeVector` have sums of days, weeks, months and years, and
  `VChrono` of days, months and years, but none of hours or minutes. Those two types have `until`,
  and `VChrono` has forms of it. All these were added after 0.3.0. `InstantVector` has sums of
  seconds and nanoseconds, and `ZonedDateTimeVector` has no sums. There is no `getDayOfWeek` or
  `getMonth`, since they return enums: use `get(field)` or `getMonthValue`. `PLAN.md`, "Scope, in
  order", has what comes later.
- **Dates:** `LocalDateVector` has no comparison yet.
- **Other types:** no arrays of `LocalTime`, `OffsetDateTime` or `Duration`.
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

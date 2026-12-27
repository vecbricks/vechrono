# Using vechrono: a guide for AI agents and people in a hurry

This page is for code that **calls** vechrono 0.1.0. To change vechrono itself, read `AGENTS.md`.

## When to use it

Use it when Java or Scala code on **JDK 25** converts **many** timestamps between instants and
local times: instants or local times in `long[]` arrays, one time zone for a call, and results
that must equal `java.time`'s.

Do not use it, and keep `java.time`, when:

- the program runs on another JDK, or cannot pass an option to `java`;
- there are a few values, or each row has its own zone (group the rows by zone first);
- you need parsing, formatting, or a method that the README's
  [What it has](../README.md#what-it-has) does not list;
- the times of one call span many years **and** you call `atZone`: little is gained, see "Speed".

## Setup

The dependency is `io.github.vecbricks:vechrono:0.1.0`, on Maven Central. It has no dependencies.
Every JVM that runs it, tests included, needs `--add-modules jdk.incubator.vector`.

Maven, for the tests (`maven-surefire-plugin`):

```xml
<configuration>
  <argLine>--add-modules jdk.incubator.vector</argLine>
</configuration>
```

sbt:

```scala
libraryDependencies += "io.github.vecbricks" % "vechrono" % "0.1.0"
fork := true
javaOptions += "--add-modules=jdk.incubator.vector"
```

`javac` needs the option only for code that names `LongVector` itself.

| what you see | why |
| :--- | :--- |
| `NoClassDefFoundError: jdk/incubator/vector/LongVector` at the first call | `java` ran without `--add-modules jdk.incubator.vector` |
| `package jdk.incubator.vector is not visible` | the same option is missing for `javac` |
| `bad class file`, or `UnsupportedClassVersionError` with `69.0` | the JDK is older than 25 |
| `WARNING: Using incubator modules` | expected |

## From java.time to vechrono

`second`, `nano` and `valid` are `long[]`; `zone` is a `ZoneId`.

| `java.time`, one row | vechrono, all rows |
| :--- | :--- |
| `Instant.ofEpochSecond(s, n)` | `InstantVector.ofEpochSecond(second, nano)` |
| the same, with null rows | `InstantVector.ofEpochSecond(second, nano, valid)` |
| `instant.plusSeconds(k)`, `plusNanos(k)` | the same names, with one `long` or a `long[]` |
| `LocalDateTime.ofInstant(instant, zone)` | `LocalDateTimeVector.ofInstant(instants, zone)` |
| `local.toEpochSecond(ZoneOffset.UTC)` | `locals.toEpochSecond(ZoneOffset.UTC)` |
| `local.atZone(zone)` | `locals.atZone(zone)` |
| `ZonedDateTime.ofLocal(local, zone, offset)` | `ZonedDateTimeVector.ofLocal(...)` |
| `instant.atZone(zone)` | `instants.atZone(zone)` |
| `zoned.withEarlierOffsetAtOverlap()`, `withLaterOffsetAtOverlap()` | the same names |
| `zoned.toInstant()`, `toLocalDateTime()`, `toEpochSecond()`, `getOffset()` | the same names |
| `getEpochSecond()`, `getNano()` | the same names, where the `java.time` type has them |

**Not in 0.1.0:** `getHour`, `getYear`, `getDayOfWeek`, `truncatedTo`, `plusMonths`, `until`,
`LocalDate`, `Duration`. Do not guess a name: the README's "What it has" lists every public
method. The hour and the start of the day take a line of arithmetic, as below.

## Recipe: the local hour and the start of the day

Microseconds in, null rows allowed, whatever they hold:

```java
static void hourAndDayStart(
    long[] micros, boolean[] isNull, ZoneId zone, int[] hour, long[] dayStartMicros) {
  int n = micros.length;
  long[] second = new long[n];
  long[] nano = new long[n];
  long[] valid = new long[(n + 63) / 64];             // one bit a row, the lowest bit first
  for (int i = 0; i < n; i++) {
    second[i] = Math.floorDiv(micros[i], 1_000_000L);  // floorDiv, not /: times before 1970
    nano[i] = Math.floorMod(micros[i], 1_000_000L) * 1_000L;
    if (!isNull[i]) {
      valid[i >>> 6] |= 1L << i;
    }
  }
  InstantVector instants = InstantVector.ofEpochSecond(second, nano, valid);
  long[] local = LocalDateTimeVector.ofInstant(instants, zone).secondArray();
  long[] midnight = new long[n];
  for (int i = 0; i < n; i++) {
    long secondOfDay = Math.floorMod(local[i], 86_400L);
    hour[i] = (int) (secondOfDay / 3_600);
    midnight[i] = local[i] - secondOfDay;
  }
  long[] start = LocalDateTimeVector.wrap(midnight, new long[n], valid)
      .atZone(zone)                                   // gaps and overlaps as LocalDateTime
      .toEpochSecond();
  for (int i = 0; i < n; i++) {
    dayStartMicros[i] = start[i] * 1_000_000L;         // means nothing where isNull[i]
  }
}
```

The start of the day is `date.atStartOfDay().atZone(zone)`. `date.atStartOfDay(zone)` differs from
it where a gap starts before midnight and ends after it, as in America/Toronto on 31 March 1919.

## Speed

- Speed depends on how many changes of the zone's offset the times of **one call** span. Up to 8,
  about four years where summer time is kept, every conversion is at its fastest.
- Over more changes, `atZone` works a row at a time. It is then 1.2 to 2 times as fast as
  `java.time` in [the results](../bench/results/README.md). A loop that calls `ZoneRules` for each
  row is slower than that. Only a loop of your own that searches the zone's changes in an array is
  about as fast or faster.
- Over more changes, `ofInstant` takes a table for the times from 1900 on and before
  2100-01-01T00:00:00Z, and searches for each time outside those years on its own, a row at a time.
  So a date such as 9999-12-31 among others costs its own search and does not decide how the rest
  are done. Where most of a long run of rows is outside those years, it searches for the whole run.
- So call it once for each batch, not for a whole column, if the times of a batch are close
  together.
- Use the forms with a result as the last argument, and pass the same objects for each batch. A
  result must have as many rows as the input, so a shorter last batch needs a result of its own.

## Trust, and how to check

Each valid row equals the `java.time` method of the same name on the same JVM, to the nanosecond,
and a call throws what `java.time` throws if a valid row would. Compare with a `java.time` loop on
your own data in one test; a row that differs is a bug to
[report](https://github.com/vecbricks/vechrono/issues).

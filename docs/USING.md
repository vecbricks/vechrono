# Using vechrono: a guide for AI agents and people in a hurry

This page is for code that **calls** vechrono 0.3.0. To change vechrono itself, read `AGENTS.md`.

## When to use it

Use it when Java or Scala code on **JDK 25** works with **many** timestamps: it converts them
between instants and local times, reads their fields such as the hour or the year, or truncates
them. The values are in `long[]` arrays, a call has one time zone, and results must equal
`java.time`'s.

Do not use it, and keep `java.time`, when:

- the program runs on another JDK, or cannot pass an option to `java`;
- there are a few values, or each row has its own zone (group the rows by zone first);
- you need parsing, formatting, or a method that the README's
  [What it has](../README.md#what-it-has) does not list;
- you already hold `LocalDateTime` or `ZonedDateTime` objects and only read fields from them: that
  is often as fast or faster.

Short arrays gain less than long ones. With 64 values, the hour and the year in a zone are still
faster than a `java.time` loop from epoch seconds. Fields read from `java.time` objects that you
already have may be faster from the objects.

## Setup

The dependency is `io.github.vecbricks:vechrono:0.3.0`, on Maven Central. It has no dependencies.
Every JVM that runs it, tests included, needs `--add-modules jdk.incubator.vector`.

Maven, for the tests (`maven-surefire-plugin`):

```xml
<configuration>
  <argLine>--add-modules jdk.incubator.vector</argLine>
</configuration>
```

sbt:

```scala
libraryDependencies += "io.github.vecbricks" % "vechrono" % "0.3.0"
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
| `Instant.ofEpochMilli(ms)` | `InstantVector.ofEpochMilli(millis)` |
| microseconds since 1970, as Spark holds them | `InstantVector.ofEpochMicros(micros)` |
| `instant.toEpochMilli()`, and the microseconds | `instants.toEpochMilli()`, `toEpochMicros()` |
| `instant.plusSeconds(k)`, `plusNanos(k)` | the same names, with one `long` or a `long[]` |
| `LocalDateTime.ofInstant(instant, zone)` | `LocalDateTimeVector.ofInstant(instants, zone)` |
| `local.toEpochSecond(ZoneOffset.UTC)` | `locals.toEpochSecond(ZoneOffset.UTC)` |
| `local.atZone(zone)` | `locals.atZone(zone)` |
| `ZonedDateTime.ofLocal(local, zone, offset)` | `ZonedDateTimeVector.ofLocal(...)` |
| `instant.atZone(zone)` | `instants.atZone(zone)` |
| `zoned.withEarlierOffsetAtOverlap()`, `withLaterOffsetAtOverlap()` | the same names |
| `zoned.toInstant()`, `toLocalDateTime()`, `toEpochSecond()`, `getOffset()` | the same names |
| `getEpochSecond()`, `getNano()` | the same names, where the `java.time` type has them |
| `getYear()`, `getMonthValue()`, `getDayOfMonth()`, `getDayOfYear()` | the same names, on local and zoned date-times; each returns a `long[]` |
| `getHour()`, `getMinute()`, `getSecond()` | the same names, likewise |
| `getDayOfWeek().getValue()`, and other fields | `get(ChronoField.DAY_OF_WEEK)`, `get(field)` |
| `truncatedTo(unit)` | the same name, on instants, local and zoned date-times |
| `plusDays(k)`, `plusWeeks(k)`, `plusMonths(k)`, `plusYears(k)`, and with `minus` | after 0.3.0 only: the same names, on dates and local date-times, with one `long` or a `long[]` |
| `start.until(end, unit)`, `unit.between(start, end)` | after 0.3.0 only: `starts.until(ends, unit)`, on dates and local date-times; returns a `long[]` |

**Not in 0.3.0:** the sums of days to years in the table above, `until`, methods that set a field, such as `withHour`, `getDayOfWeek`
and `getMonth` (they return enums: use `get(field)` or `getMonthValue`), `LocalDate`, `LocalTime`,
`Duration`, parsing and formatting. Do not guess a name: the README's "What it has" lists every
public method.

**On `main` and in the next release:** `LocalDateVector`, an array of `LocalDate`s held as epoch
days in a `long[]`. `LocalDate.ofEpochDay(d)` is `LocalDateVector.ofEpochDay(epochDay)`, over a
`long[]` or an `int[]`, `Math.toIntExact(date.toEpochDay())` is `dates.toEpochDayInt()`,
`LocalDate.of(y, m, d)` is `LocalDateVector.of(year, month, dayOfMonth)` over three `long[]`s,
`LocalDateTime.of(y, m, d, h, min, s, n)` is `LocalDateTimeVector.of` over seven `long[]`s,
`local.toLocalDate()` is `locals.toLocalDate()`, and `date.atStartOfDay()`, `toEpochDay()`,
`getYear()`, `getMonthValue()`, `getDayOfMonth()`, `getDayOfYear()`, `lengthOfMonth()` and
`get(field)` keep their names. The sums of days to years and `until` are on it and on
`LocalDateTimeVector`, as the table says. `VChrono` has them for one vector of local times, not of
epoch days, without the sums of weeks and `minus`, and with `until` as `daysUntil`, `monthsUntil`,
`secondsUntil` and `microsUntil`.

## Recipe: the local hour and the start of the day

Microseconds in, null rows allowed, whatever they hold:

```java
static void hourAndDayStart(
    long[] micros, boolean[] isNull, ZoneId zone, long[] hour, long[] dayStartMicros) {
  int n = micros.length;
  long[] valid = new long[(n + 63) / 64];             // one bit a row, the lowest bit first
  for (int i = 0; i < n; i++) {
    if (!isNull[i]) {
      valid[i >>> 6] |= 1L << i;
    }
  }
  InstantVector instants = InstantVector.ofEpochMicros(micros, valid);
  LocalDateTimeVector local = LocalDateTimeVector.ofInstant(instants, zone);
  local.getHour(hour);                                // means nothing where isNull[i]
  local.truncatedTo(ChronoUnit.DAYS)
      .atZone(zone)                                   // gaps and overlaps as LocalDateTime
      .toInstant()
      .toEpochMicros(dayStartMicros);                 // likewise
}
```

The start of the day is `date.atStartOfDay().atZone(zone)`. `date.atStartOfDay(zone)` differs from
it where a gap starts before midnight and ends after it, as in America/Toronto on 31 March 1919.

## Speed

- Speed depends on how many changes of the zone's offset the times of **one call** span. Up to 8,
  about four years where summer time is kept, each value is compared with those changes, which is
  fast.
- Over more changes, a call uses a table for the times from 1900 on and before
  2100-01-01T00:00:00Z. Each time outside those years is searched for on its own. An array of under
  32 rows of instants is then searched whole.
- One date such as 9999-12-31 among instants costs its own search, and does not decide how the rest
  are done. Among **local** times it does, in a zone that keeps summer time: every row of
  `LocalDateTimeVector.atZone` and `ofLocal` then reads the table. Among times of four years, with
  4096 values a call and 256-bit or 512-bit vectors, `atZone` takes about four times as long as
  without that date. The closer together the other times lie, the larger the difference. The call is
  still about four times as fast as a plain loop.
- Both ways use the table: `ofInstant` and `InstantVector.atZone`, and since 0.3.0
  `LocalDateTimeVector.atZone`, `ofLocal`, and `truncatedTo` and the overlap methods of zoned
  date-times. Over ten years `atZone` is about 5 to 7 times as fast as a loop of your own that
  searches the zone's changes in an array, with 4096 values, in
  [the results](../bench/results/README.md).
- With 128-bit vectors, as most Arm CPUs have, `plusNanos` with a delta for each value and
  `truncatedTo` an hour or a day are about as fast as a plain loop over longs or faster, but not with
  64 values. For `truncatedTo` a minute a plain loop is faster there. With AVX2 it is faster too: a
  little with long arrays, 1.6 times with 64 values.
- `LocalDateVector.until` in months or years is not faster than `java.time` on `LocalDate` objects
  that you hold, and with 128-bit vectors it takes 4 to 5 times as long. Nor are its sums of months
  and years faster there.
- So call it once for each batch, not for a whole column, if the times of a batch are close
  together.
- Use the forms with a result as the last argument, and pass the same objects for each batch. A
  result must have as many rows as the input, so a shorter last batch needs a result of its own.
- In your own loops over `VChrono`, give each large loop a method of its own, and do not call
  several of them from one method. HotSpot can merge such loops into one compiled method, and that
  can allocate; the results stay right. Our test of eight loops over `daysUntil` and `monthsUntil`,
  called two or three to a method, found objects in 19 of 20 starts of the JVM with AVX2 and in 18
  of 20 with 512-bit vectors; with one loop to a method, in none. That test also keeps HotSpot from
  inlining the loops through a second caller, which a plain method does not, so measure yours.

## Trust, and how to check

Each valid row equals the `java.time` method of the same name on the same JVM, to the nanosecond,
and a call throws what `java.time` throws if a valid row would. Compare with a `java.time` loop on
your own data in one test; a row that differs is a bug to
[report](https://github.com/vecbricks/vechrono/issues).

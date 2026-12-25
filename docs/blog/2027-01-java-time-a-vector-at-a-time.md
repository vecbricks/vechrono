# java.time answers one value at a time. Here is an array at a time, with the same answers

<!-- DRAFT, 25 December 2026. Text in [[double brackets]] waits for a number from the release's
     results files or for a figure. No other number about speed is to be added by hand.

     Each number is a row of the release's files. "Same row" means the same CPU and the same file.
     N1  OfInstantBenchmark, the row with a new result (the code shown makes one), year, 4096
         values, 512 bits
     N2  the same run, the best scalar loop over arrays of longs (row to be written)
     N3  the same run, LocalDateTime.ofInstant over an array of objects
     N4  N2 / N1: ofInstant alone, over the best scalar loop
     N5  as N4 at 64 values (the size is to be added)
     N6  as N4 for 1850 to 2050 (the input is to be added)
     N7  as N4 at 128 bits (the plan's 128-bit run has no scalar loop yet: add it) -->

**In short.** [vechrono](https://github.com/vecbricks/vechrono) is `java.time` for arrays. Its
classes and methods have `java.time`'s names, and every row equals what `java.time` returns on the
same JVM, to the nanosecond. Turning a year of New York instants into local times takes
[[N1]] ns a value, against [[N2]] for the best plain loop over `java.time` and [[N3]] for the usual
one over objects.

## A conversion, [[N4]] times faster than the best loop

Here is a conversion that every service with users in a time zone has somewhere:

```java
LocalDateTime local = LocalDateTime.ofInstant(instant, zone);
Instant back = local.atZone(zone).toInstant();
```

And here it is for a whole array:

```java
LocalDateTimeVector local = LocalDateTimeVector.ofInstant(instants, zone);
InstantVector back = local.atZone(zone).toInstant();
```

The names are the same on purpose. If you can read the first two lines, you can read the last two.
Here `instants` is an `InstantVector`. It holds two arrays of longs, the seconds since the epoch and the nanosecond of the
second, and `wrap` puts one around arrays you already have, with no copy.

[[Figure 1: a year in New York, ns a value: java.time over objects, the best scalar loop, vechrono;
at 512 and at 256 bits. The scalar loop is the baseline of the headline.]]

## A year of New York is two comparisons

Why is `java.time` slower here? It answers one question at a time, and it has to be ready for any
instant. So each call finds the offset anew, and hands back an object.

But look at what a year holds. In 2025, New York changed its offset twice: on 9 March from UTC-5 to
UTC-4, and on 2 November back again. If all the values are from that year, the answer for each is
one of two offsets, and two comparisons say which:

```java
offset = -18000;                                  // five hours, in seconds
if (second >= 1741503600L) offset = -14400;       // 9 March 2025, 07:00 UTC
if (second >= 1762063200L) offset = -18000;       // 2 November 2025, 06:00 UTC
local = second + offset;
```

With no branches in it, this is exactly what a CPU can do to many values at once. Java reaches those
instructions through the Vector API, and a 512-bit register holds eight longs. So vechrono finds the
least and the greatest instant of the array, asks the zone's rules once which changes lie between
them, and then runs a loop of comparisons and additions.

[![Eight instants of 2025 in a register, two comparisons with the changes of 9 March and 2 November, and eight offsets.](img/two-comparisons.svg)](img/two-comparisons.svg)

Up to eight changes, or four years of New York, are done this way, in both directions. From an
instant to a local time there is a second way for longer ranges, a table of offsets from 1900 to
2100. Past these, vechrono takes the values one at a time, as you would. You do not choose: each
call looks at its range and does. One date in the year 9999 makes that choice for the whole array,
but a row you marked as not valid does not count.

## The hour that does not exist

Going back, from local time to an instant, is where date code goes wrong. On 9 March 2025 the clocks
in New York jumped from 02:00 to 03:00, so 02:30 never happened. On 2 November, 01:30 happened
twice, an hour apart.

`java.time` has an answer for both. It moves 02:30 forward to 03:30, and for 01:30 it takes the
earlier of the two instants, unless you ask for the later. A library that is only *almost* the same
as `java.time` would differ in just these hours, twice a year, in production.

[![New York on 9 March 2025, where 02:30 is moved to 03:30, and on 2 November, where 01:30 comes twice and the first is taken.](img/gap-and-overlap.svg)](img/gap-and-overlap.svg)

So vechrono's promise is not "correct dates". It is narrower and easier to test: each row is what
`java.time` returns, with the time-zone data of the JVM you run on. When you update the JDK, both
change together.

## How do you test a promise like that?

You ask `java.time`, as often as you can. Every night, a job takes each zone that the JDK knows,
about 600 names, and compares every second around every change of its offset. A second job makes up
time zones that nobody would design, and compares random values in them.

Then come the tests of the tests. The build breaks the library on purpose, in about forty small
ways, such as "after" in place of "at or after", and fails if no test notices. Before a release, a
tool makes hundreds more such changes. It found gaps in my tests that a review had missed.

One kind of bug does not show in any answer. The Vector API is fast only while the JIT compiler
keeps the vectors in registers. When it gives up, each vector becomes an object on the heap, the
answers stay right, and the speed is gone. That happened to me. Each benchmark, run by itself, was
fine; a program that converted a week, then four years, then a week again was not. Now a test runs
such a mix and measures what the calls allocate.

## Where it is not faster

[[Figure 4: the gain by the size of the array (64, 1024, 4096) and by the range (a week, a year,
four years, a decade, two centuries), rows with no gain included.]]

- **Short arrays.** Looking for the range and choosing the way costs the same for 64 values as for
  4096. At 64 values the gain is [[N5]].
- **Long ranges.** Two centuries of dates are done one at a time, and gain [[N6]]. From a local time
  to an instant there is no table yet, so anything past eight changes is.
- **Narrow vectors.** With 128 bits, a register holds two longs. There the gain for a year is
  [[N7]]. On x86 CPUs, going back with a preferred offset over several years still makes objects.
- **Adding nanoseconds.** The JIT compiler already turns a plain loop over longs into vector code,
  and on one of my two CPUs that loop is as fast as vechrono.

And two limits that are not about speed. vechrono needs JDK 25 and `--add-modules
jdk.incubator.vector`, because the Vector API is still incubating. And 0.1.0 has only
instants, local and zoned date-times, their conversions, and adding seconds and nanoseconds: no
months, no formatting.

## Try it

```xml
<dependency>
  <groupId>io.github.vecbricks</groupId>
  <artifactId>vechrono</artifactId>
  <version>0.1.0</version>
</dependency>
```

vechrono began as the test bench for the date functions of
[Varka](https://github.com/vecbricks/varka), a vectorized compiler for Apache Spark expressions. It
needs neither Varka nor Spark: any Java program with an array of timestamps can use it. If you find
a row that differs from `java.time`, that is a bug, and I would like to
[hear about it](https://github.com/vecbricks/vechrono/issues).

## How these were measured

[[The CPUs, the JDK, its time-zone data, the commit, and links to the results files of the release.
The best scalar loop is `second + rules.getOffset(Instant.ofEpochSecond(second))`, over arrays of
longs. No number is from a laptop.]]

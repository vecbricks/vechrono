# The results

Nanoseconds a value, on America/New_York, from the files in this directory. Each file has the
host, the commit, the JDK and its time-zone data. Two numbers are compared only within one file, or
between two files that name the same CPU.

The rows of the library are its base level, `VChrono`. **Their time leaves out what is made before
the loop**: the steps of the range, or the table. Every row of `java.time` has its rules or its zone
at hand as well.

## UTC to local time (`toLocal`)

| the values span | form | EPYC 9V74, 512 bits | Xeon 8573C, 512 bits | EPYC 9V74, 128 bits |
| :--- | :--- | ---: | ---: | ---: |
| a week | `java.time` | 16.0 | 15.1 | 16.3 |
| a week | steps | 0.14 | 0.23 | 0.14 |
| a week | table | 1.27 | 0.87 | 1.55 |
| a year | `java.time` | 16.4 | 15.8 | 16.5 |
| a year | steps | 0.16 | 0.25 | 0.35 |
| a year | table | 1.18 | 0.82 | 1.72 |
| four years | `java.time` | 16.3 | 15.3 | 16.5 |
| four years | steps | 0.41 | 0.41 | 1.88 |
| four years | table | 1.19 | 0.84 | 1.60 |

The row of `java.time` is the offset alone, `rules.getOffset(Instant.ofEpochSecond(s))`, added to the
long. It makes no `LocalDateTime`, so it is the least that `java.time` can take.

## Local time to UTC (`toInstant`)

| the values span | form | EPYC 9V74, 512 bits | Xeon 8573C, 512 bits | EPYC 9V74, 128 bits |
| :--- | :--- | ---: | ---: | ---: |
| a week | `java.time` | 65.0 | 66.5 | 66.3 |
| a week | the earlier offset | 0.15 | 0.22 | 0.19 |
| a week | a kept offset | 0.15 | 0.21 | 0.30 |
| a year | `java.time` | 59.0 | 64.5 | 59.7 |
| a year | the earlier offset | 0.17 | 0.25 | 0.35 |
| a year | a kept offset | 0.27 | 0.31 | 1.06 |
| four years | `java.time` | 57.1 | 64.7 | 56.8 |
| four years | the earlier offset | 0.41 | 0.40 | 1.63 |
| four years | a kept offset | 1.03 | 0.89 | 28.4 |

The row of `java.time` is `LocalDateTime.ofEpochSecond(s, 0, UTC).atZone(zone).toEpochSecond()`. It
starts from a long, so it also makes the `LocalDateTime`: this table and the one above do not
compare the two directions of `java.time`.

## Adding nanoseconds (`plusNanos`)

| form | EPYC 9V74, 512 bits | Xeon 8573C, 512 bits | EPYC 9V74, 128 bits |
| :--- | ---: | ---: | ---: |
| `java.time` | 4.41 | 5.70 | 4.40 |
| a plain loop over longs | 0.37 | 0.33 | 0.43 |
| `plusNanos` | 0.26 | 0.34 | 0.43 |

Half of these sums carry. C2 makes vectors of the plain loop too, and on the Xeon it is as fast as
`plusNanos`. The columns of the EPYC 9V74 do not rank the two, since each number is the mean of two
runs that differ: at 512 bits the loop took 0.29 and 0.45, and at 128 bits `plusNanos` took 0.50
and 0.36.

## Long ranges, by the table

| the values span | form | Xeon 8573C, 512 bits | EPYC 7763, 256 bits |
| :--- | :--- | ---: | ---: |
| ten years | `java.time` | 15.7 | 20.3 |
| ten years | table | 0.84 | 2.12 |
| 1900 to 2100 | `java.time` | 32.4 | 21.4 |
| 1900 to 2100 | table | 0.98 | 2.44 |

## Before and after: local time to UTC at 128 bits

`all-forms-128bit-epyc9v74-2026-12-25.txt` was run before `toInstant` had a form with no mask at
two lanes, and `all-forms-128bit-2-epyc9v74-2026-12-25.txt` after, both on an EPYC 9V74. The old
form put its masks on the heap wherever the range held a change.

| the values span | the earlier offset, before | after |
| :--- | ---: | ---: |
| a week, with no change in it | 0.14 | 0.19 |
| a year | 22.6 | 0.35 |
| four years | 80.4 | 1.63 |

Some rows still allocate at 128 bits. Over four years, a kept offset takes 312 bytes a value and
28.4 ns, and the end of a gap 48 bytes and 11.0 ns. Every call with a mask of live lanes takes 104
to 200 bytes and 10.9 to 24.6 ns, on every span.

## The array types against `java.time`

`JavaTimeBenchmark`, 4096 values a call into a result that is there, from the files
`array-types-*`. The library is not forced inline here. The row of `java.time` makes the objects
that a program would hold. The plain loop is over arrays of longs, the faster of two: one asks
`ZoneRules` for each value, the other searches the zone's changes in an array.

Each number is the median over the JVM starts of its row, a start being the median of its
iterations. The speed differs between starts: on the EPYC 9V74 `ofInstant` over a year took at most
0.46 ns in 14 of the 20 starts of the `-starts-` file, and 0.55 to 1.03 ns in the other 6. At the
widest vectors, the rows of a year and vechrono's of ten years have 12 to 22 starts, except the
plain loop of `atZone` that asks `ZoneRules`. That loop and all other rows have 2, but `ofInstant`
over a year at 128 bits on the EPYC 9V74 has 12 for vechrono and the plain loop. The files are
`array-types-release-*`, `-starts-*`, `-rivals-*`, `-128bit-release-*` and `-128bit-starts-*`. The
other files of the array types are older code.

`LocalDateTimeVector.ofInstant`:

| the values span | form | EPYC 9V74, 512 bits | EPYC 9V74, 128 bits | EPYC 7763, 256 bits | EPYC 7763, 128 bits |
| :--- | :--- | ---: | ---: | ---: | ---: |
| a year | `java.time` | 39.7 | 37.1 | 47.0 | 46.5 |
| a year | plain loop | 10.3 | 10.3 | 15.8 | 15.7 |
| a year | vechrono | 0.42 | 0.76 | 0.99 | 1.75 |
| four years | `java.time` | 39.7 | 39.4 | 46.8 | 46.5 |
| four years | plain loop | 10.3 | 10.3 | 21.0 | 20.8 |
| four years | vechrono | 0.59 | 2.10 | 1.52 | 4.31 |
| ten years | `java.time` | 38.7 | 37.8 | 47.0 | 46.3 |
| ten years | plain loop | 10.2 | 11.1 | 21.6 | 21.5 |
| ten years | vechrono | 1.67 | 2.27 | 2.80 | 3.23 |
| two centuries | `java.time` | 33.0 | 30.9 | 47.6 | 46.4 |
| two centuries | plain loop | 10.3 | 10.3 | 18.5 | 22.5 |
| two centuries | vechrono | 12.0 | 12.1 | 29.7 | 29.3 |

`LocalDateTimeVector.atZone`, then `toInstant`:

| the values span | form | EPYC 9V74, 512 bits | EPYC 9V74, 128 bits | EPYC 7763, 256 bits | EPYC 7763, 128 bits |
| :--- | :--- | ---: | ---: | ---: | ---: |
| a year | `java.time` | 48.5 | 48.6 | 61.5 | 65.8 |
| a year | plain loop | 22.5 | 22.4 | 29.6 | 29.6 |
| a year | vechrono | 0.90 | 1.40 | 1.54 | 2.95 |
| four years | `java.time` | 46.4 | 49.2 | 60.3 | 60.6 |
| four years | plain loop | 23.2 | 23.2 | 40.3 | 37.5 |
| four years | vechrono | 1.31 | 4.12 | 2.29 | 8.36 |
| ten years | `java.time` | 48.9 | 48.6 | 63.0 | 63.1 |
| ten years | plain loop | 23.0 | 23.0 | 42.1 | 42.3 |
| ten years | vechrono | 27.0 | 24.8 | 49.2 | 46.0 |
| two centuries | `java.time` | 38.6 | 40.2 | 64.2 | 67.9 |
| two centuries | plain loop | 21.9 | 22.9 | 48.2 | 48.1 |
| two centuries | vechrono | 24.8 | 22.5 | 52.7 | 46.6 |

Up to 0.2.0, a range with more than 8 changes of the offset is done a value at a time by
`LocalDateTimeVector.atZone`, and there a plain loop is about as fast or faster. The same held in
0.1.0 for `ofInstant` if such a range also goes outside 1900 to 2100, the years of its table, as the
two centuries do. "One date far from the others" and "Local times over many years" below have what
both do since.

`InstantVector.plusNanos` with a delta for each value:

| the values span | form | EPYC 9V74, 512 bits | EPYC 9V74, 128 bits | EPYC 7763, 256 bits | EPYC 7763, 128 bits |
| :--- | :--- | ---: | ---: | ---: | ---: |
| any | `java.time` | 5.00 | 4.83 | 6.11 | 6.01 |
| any | plain loop | 2.31 | 2.39 | 2.59 | 2.81 |
| any | vechrono | 0.74 | 1.94 | 2.57 | 4.97 |

At 128 bits on the EPYC 7763 the plain loop was 1.8 times as fast as the library. These rows are of
0.1.0. "The forms of a loop" below has what `plusNanos` does since #85.

## The forms of a loop (`plusNanos`, `truncatedTo`)

For issues #85 and #120, `TwoLanesBenchmark` measured up to three forms of each loop: the vectors the
library had (wide), vectors with no product of 64-bit lanes and no shift that keeps the sign, which
AVX2 has no single instruction for (narrow), and a loop with no vectors (plain). Nanoseconds a value,
4096 values, by whole calls with their checks. The form that the library takes is in bold. The
caller's loop is the one of the tables above and below, which checks nothing.

| `plusNanos`, a delta for each value | caller's loop | wide | narrow | plain |
| :--- | ---: | ---: | ---: | ---: |
| EPYC 7763, 128 bits | 2.75 | 4.97 | **2.67** | 3.20 |
| EPYC 7763, 256 bits | 3.12 | 2.53 | **1.25** | 2.49 |
| EPYC 9V74, 128 bits | 2.82 | 1.99 | **1.63** | 2.31 |
| EPYC 9V74, 512 bits | 2.41 | 0.76 | **0.69** | 1.94 |
| Neoverse N2, 128 bits | 2.21 | 2.97 | 3.21 | **2.10** |

| `truncatedTo` a day | caller's loop | wide | narrow | plain |
| :--- | ---: | ---: | ---: | ---: |
| EPYC 7763, 128 bits | 1.15 | 1.35 | **0.86** | 1.60 |
| EPYC 7763, 256 bits | 1.15 | 0.71 | **0.48** | 1.40 |
| EPYC 9V74, 128 bits | 1.03 | 0.54 | **0.71** | 1.41 |
| EPYC 9V74, 512 bits | 1.03 | **0.26** | 0.32 | 1.25 |
| Neoverse N2, 128 bits | 0.99 | **0.96** | 1.35 | 1.11 |

| `truncatedTo` a minute, a millisecond | caller's loop | wide | plain |
| :--- | ---: | ---: | ---: |
| a minute, EPYC 7763, 128 bits | 1.27 | 2.75 | **1.73** |
| a minute, EPYC 7763, 256 bits | 1.26 | **1.38** | 1.56 |
| a minute, EPYC 9V74, 128 bits | 1.08 | 1.52 | **1.52** |
| a minute, EPYC 9V74, 512 bits | 1.08 | **0.58** | 1.33 |
| a minute, Neoverse N2, 128 bits | 1.08 | 2.44 | **1.34** |
| a millisecond, EPYC 7763, 128 bits | 1.04 | **0.96** | 1.02 |
| a millisecond, EPYC 7763, 256 bits | 1.06 | **0.68** | 0.99 |
| a millisecond, EPYC 9V74, 128 bits | 0.88 | **0.76** | 0.88 |
| a millisecond, EPYC 9V74, 512 bits | 0.95 | **0.39** | 0.89 |
| a millisecond, Neoverse N2, 128 bits | 0.59 | 1.23 | **0.67** |

Minutes and milliseconds have no narrow form: the rows of the files that name one ran the wide loop,
and differ from it by noise. The plain form to a day, in the files and here, was dropped, since no
CPU takes it. An hour takes the loop of a day.

With 64 values a call, at 128 bits, a caller's loop is as fast or faster: on the EPYC 7763 2.97
against 3.21 for `plusNanos`, where both rows spread by 0.4, and 1.14 against 1.45 to a day; on the
Neoverse N2 2.20 against 2.41, and 0.99 against 1.56. A call has a cost of its own, and `plusNanos`
looks at the range of the values first. At 256 bits on the EPYC 7763 it is 1.14 against 1.14 to a
day, 1.26 against 2.06 to a minute and 1.09 against 1.25 to a millisecond. The files are
`loop-forms-*`, one run each. Ratios under 1.3 here are not confirmed by a second run.

## The clock fields (`getHour`, `getMinute`, `getSecond`)

`JavaTimeBenchmark`, on local times of 1970 to 2038, every row into a `long[]` that is there.
`java.time` has two rows. *Ready objects* reads the field of a `LocalDateTime` that the program
already holds, in cache: that is a load, since the object keeps its fields, and what it cost to make
the object is not counted. *From seconds* starts from the `long[]` that vechrono and the plain loop
take, and makes each object first, with `LocalDateTime.ofEpochSecond`.

4096 values a call:

| CPU, vectors | field | vechrono | `java.time`, ready objects | `java.time`, from seconds | plain loop |
| :--- | :--- | ---: | ---: | ---: | ---: |
| EPYC 9V74, 512 bits | hour | 0.27 | 0.75 | 11.1 | 1.51 |
| | minute | 0.40 | 0.75 | 11.1 | 2.46 |
| | second | 0.32 | 0.75 | 11.3 | 1.76 |
| EPYC 9V45, 256 bits | hour | 0.28 | 0.50 | 9.35 | 1.10 |
| | minute | 0.47 | 0.51 | 9.93 | 1.89 |
| | second | 0.36 | 0.52 | 9.88 | 1.35 |
| EPYC 7763, 256 bits, AVX2 | hour | 0.85 | 0.85 | | 1.72 |
| | minute | 1.09 | 0.88 | | 2.76 |
| | second | 0.92 | 0.91 | | 1.88 |
| Xeon 6973P-C, 128 bits | hour | 0.84 | 0.63 | 9.78 | 1.18 |
| | minute | 1.41 | 0.63 | 10.2 | 1.94 |
| | second | 1.12 | 0.63 | 9.65 | 1.40 |

So a program that holds its times as longs gains at every width. One that holds `LocalDateTime`
objects should read them: at 128 bits that is 1.3 to 2.2 times as fast as the library, and with AVX2
about as fast or faster.

With 64 values a call, the ready objects are as fast as the library or faster on every CPU, and at
128 bits the plain loop is about as fast. The files are `clock-fields-*`; those with a `2` have the
row from seconds.

## The forms of a clock field

Issue #143 asks for clock fields that are fast with two lanes on x86. `ClockFormsBenchmark` times
the day, the hour, the minute and the second of a count of microseconds since the epoch, and the
hour and the minute of a microsecond and of a nanosecond of the day. The ways to make a field, with
the names of their rows:

- *Before* (`Today`) is the form of `ClockFields` at the commit of these runs: the second of the day
  by one or two divisions of a double, and then the field.
- *Turns* (`Doubles`) takes the field from the fraction of a day, an hour or a minute. The day, and
  the hour of a value within a day, are not made so: each is one product of doubles, rounded to the
  nearest whole number, which is the quotient of `ClockFields` in fewer steps.
- *Halves* (`Halves`) uses products of 32-bit numbers alone.
- *Varka's* (`HalfFirst`) is the division that Varka compiles with `longDivide=HALF_FIRST`, written
  out here by hand.
- The plain loop divides one long at a time, and `java.time` makes an object of each value and reads
  it.

Nanoseconds a value, 1024 values a call, the mean of two starts of the JVM. A star marks a mean whose
error, as JMH gives it, is over a tenth of it. Most of that error is a difference between the two
starts:

| values | field | CPU, vectors | before | turns | halves | Varka's | plain loop | `java.time` |
| :--- | :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: |
| microseconds since the epoch | day | EPYC 7763, 128 bits | 0.63 | 0.33 | 0.59 | 1.95 | 0.99 | 19.7 |
|  |  | Neoverse N2, 128 bits | 0.74 | 0.59 | 1.03 | 1.72 | 0.90 | 18.6 |
|  |  | EPYC 7763, 256 bits | 0.30 | 0.22 | 0.30 | 1.04 | 1.00 | 19.7 |
|  |  | EPYC 9V74, 512 bits | 0.14 | 0.13 | 0.25 | 0.43 | 0.86 | 16.9 |
|  | hour | EPYC 7763, 128 bits | 2.30 | 0.59 | 0.81 | 4.97 | 1.88 | 14.1 |
|  |  | Neoverse N2, 128 bits | 2.03 | 1.07 | 1.60 | 3.93 | 1.47 | 13.5 |
|  |  | EPYC 7763, 256 bits | 1.17 | 0.33* | 0.45* | 3.03* | 1.97 | 14.1 |
|  |  | EPYC 9V74, 512 bits | 0.45 | 0.23 | 0.32 | 0.94 | 1.66 | 12.2 |
|  | minute | EPYC 7763, 128 bits | 3.00 | 0.61 | 0.81 | 8.68 | 2.01 | 13.7 |
|  |  | Neoverse N2, 128 bits | 2.74 | 1.07 | 1.61 | 7.81 | 1.58 | 13.4 |
|  |  | EPYC 7763, 256 bits | 1.51 | 0.33* | 0.42 | 4.37 | 2.01 | 13.7 |
|  |  | EPYC 9V74, 512 bits | 0.60 | 0.23 | 0.31 | 1.53 | 1.78 | 11.8 |
|  | second | EPYC 7763, 128 bits | 2.58 | 0.59 | 0.80 | 8.69 | 1.94 | 13.9 |
|  |  | Neoverse N2, 128 bits | 2.28 | 1.07 | 1.61 | 7.81 | 1.43 | 13.5 |
|  |  | EPYC 7763, 256 bits | 1.32 | 0.36 | 0.42 | 4.39 | 2.02 | 13.9 |
|  |  | EPYC 9V74, 512 bits | 0.49 | 0.23 | 0.31 | 1.54 | 1.68 | 12.0 |
| microsecond of the day | hour | EPYC 7763, 128 bits | 0.63* | 0.33 | 0.20 | 1.02 | 0.90 | 4.38 |
|  |  | Neoverse N2, 128 bits | 0.90 | 0.60 | 0.46 | 1.62 | 0.51 | 3.91 |
|  |  | EPYC 7763, 256 bits | 0.28* | 0.19* | 0.12* | 0.53 | 0.90 | 4.82* |
|  |  | EPYC 9V74, 512 bits | 0.20 | 0.13 | 0.08 | 0.33 | 0.87* | 4.02 |
|  | minute | EPYC 7763, 128 bits | 1.07 | 0.39 | 0.41 | 3.88 | 1.96 | 4.60 |
|  |  | Neoverse N2, 128 bits | 1.42 | 0.78 | 0.90 | 3.46 | 1.29 | 3.93 |
|  |  | EPYC 7763, 256 bits | 0.53 | 0.22* | 0.34* | 1.99 | 1.70 | 4.81* |
|  |  | EPYC 9V74, 512 bits | 0.31 | 0.15 | 0.15 | 0.78 | 1.64 | 4.07 |
| nanosecond of the day | hour | EPYC 7763, 128 bits | 0.57 | 0.36* | 0.47* | 1.08 | 0.91 | 3.89 |
|  |  | Neoverse N2, 128 bits | 0.90 | 0.60 | 0.72 | 1.61 | 0.52 | 3.67 |
|  |  | EPYC 7763, 256 bits | 0.28 | 0.20* | 0.22* | 0.53 | 0.90 | 3.88 |
|  |  | EPYC 9V74, 512 bits | 0.20 | 0.12 | 0.16 | 0.33 | 0.79 | 3.41 |
|  | minute | EPYC 7763, 128 bits | 1.05 | 0.42* | 0.58 | 3.92 | 1.72 | 4.07 |
|  |  | Neoverse N2, 128 bits | 1.43 | 0.78 | 1.12 | 3.48 | 1.19 | 3.65 |
|  |  | EPYC 7763, 256 bits | 0.54 | 0.24 | 0.31* | 1.98 | 1.66 | 4.09 |
|  |  | EPYC 9V74, 512 bits | 0.32 | 0.15 | 0.22 | 0.78 | 1.44 | 3.57 |

- **Turns are faster than the form before in every line.** From microseconds since the epoch they
  are 1.9 to 4.9 times as fast for the hour, the minute and the second, and 1.1 to 1.9 times for the
  day. Within a day they are 1.4 to 2.7 times as fast.
- **Halves are the fastest for one input, the hour of a microsecond of the day**: 1.3 to 1.7 times
  as fast as turns. For every other input turns are ahead of them, by 1.03 to 2.0 times.
- **The plain loop** is slower than turns in every line but two: on the Neoverse N2 it gives the
  hour of a value within a day in 0.51 to 0.52, against 0.60 for turns. For the microsecond of the
  day halves take 0.46 there.
- **At 128 bits on the EPYC 7763**, the case of the issue, the form before is slower than the plain
  loop for the hour, the minute and the second of microseconds since the epoch. Turns are 3.2 to 3.3
  times as fast as that loop.

**The two starts of a row can differ much.** They do by more than a tenth in 26 of the 192 cells, 18
of them on the EPYC 7763 at 256 bits, and by up to 1.7 times. By the faster start of each row turns
are still ahead of the form before in every line, by 1.17 to 5.0 times, and of halves everywhere but
for the hour of a microsecond of the day, by 1.05 to 2.1 times. Single ratios move: on the EPYC 7763
the hour of a microsecond of the day gains 1.6 times at 128 bits and not 1.9, and turns are 1.2
times as fast as halves for its minute at 256 bits and not 1.5.

**There is one run a CPU**, so a ratio under 1.3 is not confirmed by a second run.
Among those are the day by turns against the form before at 512 bits (1.12) and on the Neoverse N2
(1.25), and the minute of a microsecond of the day by turns against halves on two of the CPUs
(1.03). No run has a field of local seconds or of nanoseconds since the epoch, or the second of a
value within a day. The library is forced inline. No row of vectors allocates. The files are
`clock-forms-*`; those with `128bit` in the name are of the EPYC 7763 held to 128 bits and of the
Neoverse N2, which has no more.

## The fields of the calendar

The getters of issue #81: the year, the month, the day of the month and of the year, and the week of
the ISO year, from longs that hold local seconds. Nanoseconds a value, 4096 values a call:

| CPU, vectors | field | vechrono | `java.time`, ready objects | `java.time`, from seconds | plain loop |
| :--- | :--- | ---: | ---: | ---: | ---: |
| EPYC 9V74, 512 bits | year | 1.63 | 0.74 | 11.1 | 5.52 |
| | day of month | 1.56 | 0.75 | 11.8 | 5.50 |
| | day of year | 1.90 | 9.94 | 20.7 | 5.77 |
| | week | 2.45 | 33.0 | 46.6 | 10.0 |
| EPYC 9V74, 256 bits | year | 2.42 | 0.74 | 11.1 | 5.52 |
| | day of month | 2.37 | 0.75 | 11.8 | 5.52 |
| | day of year | 2.91 | 9.86 | 20.6 | 5.70 |
| | week | 3.80 | 33.3 | 46.0 | 10.0 |
| EPYC 7763, 256 bits, AVX2 | year | 3.43 | 0.90 | 13.0 | 6.35 |
| | day of month | 3.17 | 0.88 | 14.0 | 6.36 |
| | day of year | 3.74 | 13.7 | 27.0 | 6.50 |
| | week | 4.81 | 41.0 | 56.2 | 11.3 |
| EPYC 9V45, 128 bits | year | 5.50 | 0.57 | 11.1 | 5.51 |
| | day of month | 5.25 | 0.62 | 11.9 | 5.67 |
| | day of year | 6.23 | 11.5 | 22.5 | 5.71 |
| | week | 8.69 | 32.8 | 43.8 | 10.3 |

A `LocalDateTime` holds its year, month and day, so reading them from ready objects is the fastest
way. It computes the day of the year and the week, and there the library is 1.8 to 13 times as fast.
A program that holds longs gains 2 to 19 times over `java.time`. Against the plain loop the library
gains 3.0 to 4.1 times at 512 bits, 1.7 to 2.6 times at 256, and little or nothing at 128. The files
are `calendar-get-*`.

## Truncation

`truncatedTo` of issue #84, with local and with zoned times in New York. Nanoseconds a value, 4096
values a call. The plain loop has no zoned form.

Since #119, hours, half days and days take one division of the seconds. The new rows of the EPYC
7763 are of commit 3b313dc, which has the code of #119 but for a comment. The other rows are of
the code before #119, commit 8c85be5: the EPYC 9V45 was not measured again.

| CPU, vectors | call | vechrono | `java.time`, ready objects | `java.time`, from seconds | plain loop |
| :--- | :--- | ---: | ---: | ---: | ---: |
| EPYC 7763, 256 bits, AVX2 | to the day | 0.77 | 20.2 | 36.7 | 1.15 |
| | to the hour | 0.74 | 20.6 | 36.6 | 1.15 |
| | zoned to the day, one year | 4.28 | 70.5 | 119 | |
| | zoned to the day, a century | 53.4 | 74.8 | 115 | |
| EPYC 7763, 128 bits | to the day | 1.36 | 20.6 | 36.5 | 1.14 |
| | to the hour | 1.33 | 20.6 | 36.5 | 1.14 |
| | zoned to the day, one year | 7.33 | 70.2 | 116 | |
| | zoned to the day, a century | 56.2 | 73.4 | 111 | |
| EPYC 9V45, 256 bits, before #119 | to the day | 0.58 | 11.9 | 20.4 | 0.75 |
| | to the hour | 0.55 | 12.0 | 20.7 | 0.74 |
| | zoned to the day, one year | 2.05 | 43.4 | 74.4 | |
| | zoned to the day, a century | 16.8 | 44.9 | 71.7 | |
| EPYC 7763, 256 bits, AVX2, before #119 | to the day | 1.40 | 20.7 | 36.6 | 1.14 |
| | to the hour | 1.41 | 20.7 | 36.7 | 1.14 |
| | zoned to the day, one year | 4.77 | 69.9 | 114 | |
| | zoned to the day, a century | 54.7 | 75.1 | 123 | |
| EPYC 7763, 128 bits, before #119 | to the day | 2.75 | 20.6 | 36.5 | 1.14 |
| | to the hour | 2.75 | 20.7 | 36.4 | 1.14 |
| | zoned to the day, one year | 8.70 | 71.7 | 114 | |
| | zoned to the day, a century | 56.7 | 71.8 | 113 | |

The library beats `java.time` in every row, by 1.3 to 50 times. For local times on the EPYC 7763,
a plain loop over longs was still faster at 128 bits, about 1.2 times, until issue #120: "The forms
of a loop" above has the rows since. At 256 bits
the library was 1.5 times as fast as the plain loop with 4096 values, but with 64 values the
plain loop was faster: 1.15 against 1.34. With 64 values at 128 bits it was 1.14 against 1.87.
Zoned times gain most when the values of an array lie close together. Values spread over a century
meet a change of offset in almost every batch, and the gain falls to 1.3 to 2.7 times over ready
objects. The files are `truncated-to-*`.

## One date far from the others (`ofInstant`)

`JavaTimeBenchmark`, nanoseconds a value for `ofInstant` in America/New_York. *One far* is the
input of four years with one 9999-12-31 in each array, which lies outside the table's years, 1900
to 2100.

| CPU, vectors | values a call | four years | one far | two centuries | `java.time`, one far | plain loop, one far |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: |
| EPYC 9V74, 512 bits | 4096 | 0.66 | 1.40 | 6.18 | 41.0 | 19.0 |
| | 64 | 2.82 | 5.22 | 8.66 | 41.8 | 19.9 |
| Xeon 8573C, 512 bits | 4096 | 0.95 | 1.33 | 5.06 | 33.3 | 13.3 |
| | 64 | 3.02 | 4.55 | 6.61 | 33.6 | 13.7 |
| EPYC 9V45, 128 bits | 4096 | 1.46 | 2.17 | 5.14 | 29.4 | 11.9 |
| | 64 | 2.82 | 4.47 | 6.46 | 29.6 | 12.6 |

So a call with one far date takes 1.4 to 2.1 times what it takes without it: it is not free, but it
no longer costs every row a search. Before, `ofInstant` searched for each row of such an array;
the input of two centuries, whose arrays took that way too, went from 12.0 to 6.18 on the EPYC 9V74
at 4096 values. The other inputs are within the spread of JVM starts of what they were on that CPU:
0.41, 0.58, 0.59 and 1.76 for a week, a year, four years and a decade in 0.1.0, and 0.44, 0.60, 0.66
and 1.75 now. The files are `ofinstant-far-*`.

## Local times over many years (`atZone`, `ofLocal`)

`JavaTimeBenchmark` in America/New_York, on main after the table of local times (#93), which 0.2.0
does not have. *One far* is the input of four years with one 9999-12-31 in each array. The plain
loop is the faster of the two. Nanoseconds a value, 4096 values a call, one run each:

`LocalDateTimeVector.atZone`, then `toInstant`:

| the values span | form | EPYC 9V74, 512 bits | EPYC 9V45, 256 bits | EPYC 9V74, 128 bits |
| :--- | :--- | ---: | ---: | ---: |
| four years | `java.time` | 48.7 | 40.7 | 48.4 |
| four years | plain loop | 23.2 | 22.3 | 23.3 |
| four years | vechrono | 1.31 | 1.27 | 4.06 |
| one far | `java.time` | 50.0 | 38.4 | 47.9 |
| one far | plain loop | 23.5 | 21.3 | 23.2 |
| one far | vechrono | 5.76 | 5.29 | 5.01 |
| ten years | `java.time` | 46.4 | 41.3 | 48.4 |
| ten years | plain loop | 23.0 | 18.6 | 22.0 |
| ten years | vechrono | 4.07 | 3.87 | 3.01 |
| two centuries | `java.time` | 34.3 | 27.8 | 42.4 |
| two centuries | plain loop | 22.5 | 18.5 | 22.8 |
| two centuries | vechrono | 11.4 | 9.37 | 11.1 |

`ZonedDateTimeVector.ofLocal`:

| the values span | form | EPYC 9V74, 512 bits | EPYC 9V45, 256 bits | EPYC 9V74, 128 bits |
| :--- | :--- | ---: | ---: | ---: |
| four years | `java.time` | 48.1 | 42.1 | 49.7 |
| four years | plain loop | 22.7 | 23.2 | 23.3 |
| four years | vechrono | 3.21 | 2.57 | 6.99 |
| one far | `java.time` | 49.8 | 42.5 | 49.5 |
| one far | plain loop | 23.3 | 22.8 | 22.9 |
| one far | vechrono | 5.60 | 4.80 | 5.40 |
| ten years | `java.time` | 49.5 | 42.4 | 51.0 |
| ten years | plain loop | 23.1 | 19.5 | 23.1 |
| ten years | vechrono | 4.08 | 3.65 | 3.44 |
| two centuries | `java.time` | 39.5 | 35.9 | 43.9 |
| two centuries | plain loop | 23.8 | 19.4 | 23.2 |
| two centuries | vechrono | 11.6 | 10.5 | 11.5 |

Over ten years `atZone` went from 27.0 to 4.07 on the EPYC 9V74 at 512 bits, and from 24.8 to 3.01
at 128. Over the three columns `atZone` is 4.8 to 7.3 times as fast as the plain loop, and with 64
values a call 3.2 to 5.7 times. At 512 and 256 bits ten years cost about three times what four years
cost, since every row reads the table. At 128 bits they cost less than four years, whose range has
eight steps. Two centuries cost more because the rows before 1900 are searched for. They are 1.8 to
2.1 times as fast as the plain loop, and 1.6 to 2.0 times with 64 values a call. One far date makes
every row read the table too, so `atZone` then takes about four times what four years take at 512
and 256 bits. No row of vechrono allocates. The files are `local-years-*`.

## The fields of a zone's local time

Issue #82: from epoch seconds and nanoseconds to the hour or the year in America/New_York, the whole
chain `atZone(zone).getHour()`. Nanoseconds a value, 4096 values a call. The plain loop is the
faster of two over the longs: one takes the offset from `ZoneRules`, the other searches the changes
of the offset by hand. Two centuries are the years 1850 to 2050:

| CPU, vectors | field | the values span | vechrono | `java.time` | plain loop |
| :--- | :--- | :--- | ---: | ---: | ---: |
| EPYC 9V74, 512 bits | hour | a year | 1.56 | 39.2 | 12.9 |
| |  | a decade | 2.48 | 39.2 | 12.3 |
| |  | two centuries | 7.08 | 32.5 | 12.5 |
| | year | a year | 2.74 | 39.2 | 17.3 |
| |  | a decade | 3.79 | 39.1 | 17.0 |
| |  | two centuries | 8.88 | 32.3 | 16.8 |
| Xeon 8573C, 256 bits | hour | a year | 3.01 | 40.7 | 17.3 |
| |  | a decade | 5.96 | 40.6 | 19.0 |
| |  | two centuries | 9.39 | 49.9 | 30.2 |
| | year | a year | 6.47 | 41.1 | 21.5 |
| |  | a decade | 7.10 | 40.6 | 23.4 |
| |  | two centuries | 12.4 | 53.4 | 35.6 |
| Xeon 6975P-C, 128 bits | hour | a year | 3.34 | 29.7 | 13.6 |
| |  | a decade | 4.80 | 28.9 | 13.3 |
| |  | two centuries | 9.62 | 36.1 | 23.0 |
| | year | a year | 8.31 | 28.5 | 16.2 |
| |  | a decade | 9.85 | 28.8 | 17.6 |
| |  | two centuries | 14.6 | 35.5 | 27.4 |

The library is 2.4 to 25 times as fast as `java.time` and 1.8 to 8.3 times as fast as the plain
loop. The hour of a decade on the Xeon 8573C is uncertain, 5.96 with an error of 4.16; with 64
values a call it is 4.95. No machine without AVX-512 was drawn.

A program that already holds `ZonedDateTime` objects reads the year faster from them on each of
these CPUs, about 1.4 against 1.8 to 2.0 on the EPYC 9V74; the hour is faster from the arrays of a
`ZonedDateTimeVector` at 256 and 512 bits, and from the objects at 128. The files are
`zoned-fields-*`.

## Epoch milliseconds and microseconds

Issue #92: `InstantVector` from and to epoch counts, against the loop that a caller writes without
it, with `Math.floorDiv` and `Math.floorMod` or with exact arithmetic. Nanoseconds a value:

| CPU, vectors | method | vechrono | plain loop |
| :--- | :--- | ---: | ---: |
| EPYC 9V45, 256 bits | `ofEpochMicros` | 0.57 | 1.35 |
| | `ofEpochMilli` | 0.55 | 1.30 |
| | `toEpochMicros` | 0.29 | 0.73 |
| | `toEpochMilli` | 0.32 | 0.74 |
| EPYC 7763, 256 bits, AVX2 | `ofEpochMicros` | 0.83 | 1.99 |
| | `ofEpochMilli` | 0.89 | 1.99 |
| | `toEpochMicros` | 0.75 | 1.56 |
| | `toEpochMilli` | 0.71 | 1.57 |
| EPYC 9V45, 128 bits | `ofEpochMicros` | 1.02 | 1.27 |
| | `ofEpochMilli` | 1.00 | 1.28 |
| | `toEpochMicros` | 0.50 | 0.72 |
| | `toEpochMilli` | 0.50 | 0.72 |

The library is 1.2 to 2.5 times as fast. One value at the end of a long's range makes a call of the
way back look at each row near it: 0.43 at 256 bits on the EPYC 9V45, 1.25 and 1.18 on the EPYC 7763
and 0.92 and 0.89 at 128 bits, where the plain loop is then faster. The files are `epoch-units-*`.

## The forms of a nanosecond timestamp

Issue #125: what each operation takes over four forms of one value. *Parts* are Spark's, the epoch
microseconds in a long and the nanoseconds within one in a short; *one long* is epoch nanoseconds,
the years 1677 to 2262 alone; *seconds* are epoch seconds and the nanosecond of the second; *days*
are epoch days and the nanosecond of the day. The values arrive as parts, so another form converts
each operand first, and converts a result back if it is a timestamp. *Plain* is a loop over parts
with no vectors written in it. An empty cell was not measured. The values lie in 2025, where the zone
changes its offset twice. The library is forced inline (`-XX:CompileCommand=inline`), as a code
generator would have it; a caller without that option may see other times and allocation.
Nanoseconds a value, 512 values, the lesser of two runs:

| EPYC 7763, 128 bits | parts | plain | one long | seconds | days |
| :--- | ---: | ---: | ---: | ---: | ---: |
| compare two | 1.50 | 0.58 | 2.46 | 5.54 | 6.24 |
| the earlier of two | 1.84 | 1.12 | 4.95 | 8.34 | 9.58 |
| add an interval | 0.36 | 0.80 | 3.92 | 6.76 | 8.22 |
| the hour | 1.86 | 1.76 |  | 3.38 | 2.87 |
| the second and its fraction | 3.19 | 1.89 |  | 4.67 | 3.88 |
| the year | 6.83 | 6.21 |  | 9.44 | 6.82 |
| truncate to the hour | 2.90 | 1.73 |  | 6.31 | 4.19 |
| UTC to local time | 0.95 | 1.01 |  | 5.72 | 9.77 |
| the microseconds alone | 0.17 | 0.15 |  | 3.25 | 3.28 |
| the earlier, add, truncate | 5.45 | 2.53 | 9.91 | 12.81 | 10.39 |

| EPYC 7763, 256 bits | parts | plain | one long | seconds | days |
| :--- | ---: | ---: | ---: | ---: | ---: |
| compare two | 0.33 | 0.59 | 0.71 | 2.17 | 2.33 |
| the earlier of two | 0.49 | 1.13 | 2.16 | 3.52 | 4.06 |
| add an interval | 0.20 | 0.24 | 2.07 | 3.63 | 4.27 |
| the hour | 0.95 | 1.76 |  | 1.69 | 1.45 |
| the second and its fraction | 1.67 | 1.88 |  | 2.36 | 1.97 |
| the year | 3.42 | 6.20 |  | 4.74 | 3.42 |
| truncate to the hour | 1.46 | 1.73 |  | 3.21 | 2.38 |
| UTC to local time | 0.22 | 1.01 |  | 2.64 | 3.75 |
| the microseconds alone | 0.10 | 0.08 |  | 1.78 | 1.85 |
| the earlier, add, truncate | 1.95 | 2.53 | 4.11 | 5.85 | 4.46 |

| EPYC 9V74, 512 bits | parts | plain | one long | seconds | days |
| :--- | ---: | ---: | ---: | ---: | ---: |
| compare two | 0.20 | 0.46 | 0.27 | 1.16 | 0.60 |
| the earlier of two | 0.23 | 0.83 | 0.85 | 1.79 | 1.17 |
| add an interval | 0.15 | 0.14 | 0.78 | 1.72 | 1.16 |
| the hour | 0.34 | 1.55 |  | 0.71 | 0.41 |
| the second and its fraction | 0.64 | 1.65 |  | 1.07 | 0.47 |
| the year | 1.62 | 5.45 |  | 2.33 | 1.62 |
| truncate to the hour | 0.53 | 1.48 |  | 1.19 | 0.55 |
| UTC to local time | 0.12 | 0.74 |  | 1.19 | 1.47 |
| the microseconds alone | 0.09 | 0.07 |  | 0.79 | 0.52 |
| the earlier, add, truncate | 0.82 | 2.19 | 1.51 | 2.42 | 1.31 |

Parts, in the faster of their two loops, are the fastest form measured or within a hundredth of it
in every line but one: with 512 bits, days give the second and its fraction 1.4 times as fast. At
128 bits the plain loop over parts is 1.6 to 2.6 times as fast as the vectors for a comparison, a
choice, the second, a truncation and the last line. So it is over one long: a plain loop there
takes 3.37 for the choice, 3.16 for the interval and 5.20 for the last line, still slower than
parts.

Where the values already arrive in another form, a comparison and the last line in that form are
2.1 to 9.9 times as fast as vectors over parts, which have to be made first. No plain loop was run
for such values, and at 128 bits it would narrow that gap.

No loop allocates. The files are `nanos-forms-*`, two runs of one commit for each CPU and width,
and each run starts two JVMs. A few loops keep another speed in each start, and a run's figure is
the mean of its two: at 512 bits `convertDaysToOneLong` took 0.99, 0.12, 0.65 and 0.14 in the four
starts, and `chainSecondsFromSeconds`, `chainPartsFromDays` and `copyParts` had one start apart
from the rest. In the tables above only the choice over parts at 256 bits differed by 1.3 times,
0.64 once and 0.49 three times. Varka's row 662 reads its choice of a form from these files.

## Parsing a date, or a date with a time

Issue #124, an experiment: no method of the library parses text. `ParseBenchmark` reads
`2026-12-29` to an epoch day, and `2026-12-29T10:15:30` to the second of a local time, from texts
that lie one after another in one array of bytes. The ways to do it:

- *`java.time`* makes a string of the bytes and calls `LocalDate.parse` or `LocalDateTime.parse`.
- *Plain loop* takes one text at a time, and a byte at a time.
- *Mask* takes one text at a time, and finds its digits by one comparison of 16 bytes.
- *Words* takes one text at a time, with the arithmetic of the lanes in plain longs.
- *Lanes* takes as many texts at once as a vector has longs: 2 at 128 bits, 4 at 256 and 8 at 512.
- *Loading* is the step of the lanes that brings the bytes into vectors, measured alone.

All but `java.time` and loading make the same checks. A row that does not fit the layout, such as
`2026-1-5`, or that names no day, such as `2026-02-30`, is reported to the caller and not parsed.
What the caller then does with it is not in these numbers. Nanoseconds a value, 16384 values a
call, every row in the layout:

| text | CPU, vectors | `java.time` | plain loop | mask | words | lanes | loading |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: |
| a date | EPYC 7763, 128 bits | 188 | 23.0 | 17.1 | 9.51 | 7.50 | 2.02 |
| | EPYC 7763, 256 bits | 182 | 23.0 | 16.6 | 9.57 | 4.20 | 1.96 |
| | Neoverse N2, 128 bits | 214 | 19.2 | 12.3 | 8.33 | 8.62 | 1.80 |
| | EPYC 9V45, 512 bits | 99.4 | 14.6 | 11.8 | 6.23 | 1.93 | 1.35 |
| with a time | EPYC 7763, 128 bits | 668 | 40.7 | 24.1 | 12.5 | 9.42 | 2.58 |
| | EPYC 7763, 256 bits | 675 | 40.7 | 24.2 | 12.5 | 5.36 | 2.52 |
| | Neoverse N2, 128 bits | 609 | 30.4 | 17.5 | 11.6 | 12.3 | 2.35 |
| | EPYC 9V45, 512 bits | 335 | 24.1 | 14.2 | 8.03 | 2.54 | 1.54 |

How many times as fast the lanes are depends on what they are compared with, and only the last
column shows what the lanes themselves give:

| text | CPU, vectors | against `java.time` | against the plain loop | against words |
| :--- | :--- | ---: | ---: | ---: |
| a date | EPYC 7763, 128 bits | 25 | 3.1 | 1.27 |
| | EPYC 7763, 256 bits | 43 | 5.5 | 2.3 |
| | Neoverse N2, 128 bits | 25 | 2.2 | 0.97 |
| | EPYC 9V45, 512 bits | 52 | 7.6 | 3.2 |
| with a time | EPYC 7763, 128 bits | 71 | 4.3 | 1.33 |
| | EPYC 7763, 256 bits | 126 | 7.6 | 2.3 |
| | Neoverse N2, 128 bits | 49 | 2.5 | 0.94 |
| | EPYC 9V45, 512 bits | 132 | 9.5 | 3.2 |

- **Against `java.time`** most of the gain is not of the lanes: the plain loop is already 6.8 to 20
  times as fast. `java.time` also makes a string and other objects, 512 bytes a date and 1352 a
  date with a time. No other way allocates.
- **Against the plain loop** the gain is of the arithmetic and the lanes together. The arithmetic
  alone, words against the plain loop, gives 2.3 to 3.3 times, with one text at a time.
- **Against words** the lanes give 3.2 times at 512 bits, from 8 texts at once, and 2.3 times at
  256 bits, from 4. At 128 bits they give 1.27 and 1.33 times on the EPYC 7763, and nothing on the
  Neoverse N2, where words are as fast or slightly faster. At 512 bits loading alone takes 0.6 to
  0.7 of the time of the lanes, and at 256 bits 0.47.
- **The width alone**, on one CPU: on the EPYC 7763 the lanes at 256 bits take 0.56 and 0.57 of
  their time at 128. The run at 512 bits is of another CPU, so the step to it is not of the width
  alone.

Words are 1.5 to 1.9 times as fast as the mask, so they and not the mask are what the lanes have to
beat.

With 1 or 10 rows of a hundred that do not fit, the lanes take the same time within 2 percent, and
in one case of 256 bits within 5, since they have no branch on a row. Words take up to 1.2 times as
long, so there the lanes are 1.24 to 1.59 times as fast on the EPYC 7763 at 128 bits and 2.2 to 2.8
at 256, 0.97 to 0.99 on the Neoverse N2 and 3.1 to 3.5 on the EPYC 9V45. With 10 such rows `java.time` takes 1.3 to 2.5 times as long, since it throws an exception
for each.

The files are `parse-*`, one run a CPU and a width, each of two JVMs, so a ratio under 1.3 here is
not confirmed. The forms are forced inline. The EPYC 7763 was held to 128 bits in one run and had
its own width, 256, in the other.

## Arrays of dates (`LocalDateVector`)

Issue #150: `LocalDateBenchmark` and `LocalDateOfBenchmark`, on dates of 1900 to 2099 in no order.
Nanoseconds a value, 4096 values a call, one run on each CPU and width, each of two JVM starts. The
library is not forced inline. The last column says how many times as fast as `java.time` the library
is: **under 1 it is slower**.

- *`java.time`* works on `LocalDate` objects that are there, except that `of`, `ofEpochDay` and
  `toLocalDate` start from numbers, and the rows *of days* make each `LocalDate` from its epoch day
  first. A sum makes an object for its result, and so do `of`, `ofEpochDay`, `toLocalDate` and
  `atStartOfDay`, about 28 bytes a value.
- *Plain loop* is over arrays of longs. That of `of` makes the same checks as the library, and the
  others make none. For the two rows of ints it is a loop of vectors, which makes none either.
- A sum takes an amount for each row, and the ends for `until` lie up to ten years away.

| EPYC 9V74, 512 bits | `java.time` | plain loop | vechrono | `java.time` / vechrono |
| :--- | ---: | ---: | ---: | ---: |
| `of(year, month, dayOfMonth)` | 4.16 | 3.29 | 1.41 | 3.0 |
| `ofEpochDay(int[])` | 7.90 | 0.12 | 0.11 | 75 |
| `toEpochDayInt` | 5.42 | 0.11 | 0.18 | 30 |
| `LocalDateTimeVector.toLocalDate` | 13.3 | 0.83 | 0.17 | 77 |
| `atStartOfDay` | 1.94 | 0.23 | 0.22 | 9.0 |
| `getYear`, of objects | 0.40 | 4.44 | 1.30 | 0.31 |
| `getYear`, of days | 3.24 | 4.44 | 1.30 | 2.5 |
| `getDayOfMonth`, of objects | 0.45 | 4.81 | 1.26 | 0.36 |
| `getDayOfMonth`, of days | 5.52 | 4.81 | 1.26 | 4.4 |
| `lengthOfMonth`, of objects | 3.35 | 5.46 | 1.79 | 1.88 |
| `lengthOfMonth`, of days | 8.20 | 5.46 | 1.79 | 4.6 |
| `plusDays` | 9.33 | 0.22 | 0.39 | 24 |
| `plusMonths` | 10.2 | 13.8 | 3.08 | 3.3 |
| `plusYears` | 7.71 | 13.6 | 2.38 | 3.2 |
| `until` in `DAYS` | 10.3 | 0.22 | 0.22 | 48 |
| `until` in `MONTHS` | 2.28 | 11.3 | 2.72 | 0.84 |
| `until` in `YEARS` | 2.91 | 12.5 | 2.99 | 0.97 |

| EPYC 7763, 256 bits | `java.time` | plain loop | vechrono | `java.time` / vechrono |
| :--- | ---: | ---: | ---: | ---: |
| `of(year, month, dayOfMonth)` | 5.14 | 3.94 | 1.96 | 2.6 |
| `ofEpochDay(int[])` | 10.3 | 0.14 | 0.13 | 79 |
| `toEpochDayInt` | 6.47 | 0.14 | 0.58 | 11 |
| `LocalDateTimeVector.toLocalDate` | 15.7 | 0.95 | 0.35 | 45 |
| `atStartOfDay` | 2.65 | 0.31 | 0.34 | 7.8 |
| `getYear`, of objects | 0.47 | 5.14 | 2.49 | 0.19 |
| `getYear`, of days | 4.03 | 5.14 | 2.49 | 1.62 |
| `getDayOfMonth`, of objects | 0.53 | 5.48 | 2.33 | 0.23 |
| `getDayOfMonth`, of days | 6.72 | 5.48 | 2.33 | 2.9 |
| `lengthOfMonth`, of objects | 6.43 | 6.31 | 3.21 | 2.0 |
| `lengthOfMonth`, of days | 12.1 | 6.31 | 3.21 | 3.8 |
| `plusDays` | 11.6 | 0.24 | 0.98 | 12 |
| `plusMonths` | 13.3 | 16.0 | 7.37 | 1.80 |
| `plusYears` | 9.11 | 16.0 | 5.31 | 1.71 |
| `until` in `DAYS` | 10.8 | 0.24 | 0.25 | 43 |
| `until` in `MONTHS` | 2.58 | 13.1 | 6.57 | 0.39 |
| `until` in `YEARS` | 3.31 | 14.3 | 7.02 | 0.47 |

| EPYC 7763, held to 128 bits | `java.time` | plain loop | vechrono | `java.time` / vechrono |
| :--- | ---: | ---: | ---: | ---: |
| `of(year, month, dayOfMonth)` | 5.19 | 3.94 | 3.89 | 1.33 |
| `ofEpochDay(int[])` | 10.6 | 0.18 | 0.17 | 63 |
| `toEpochDayInt` | 6.49 | 0.16 | 0.95 | 6.8 |
| `LocalDateTimeVector.toLocalDate` | 15.7 | 0.96 | 0.63 | 25 |
| `atStartOfDay` | 2.66 | 0.37 | 0.51 | 5.2 |
| `getYear`, of objects | 0.47 | 5.15 | 4.94 | 0.10 |
| `getYear`, of days | 4.06 | 5.15 | 4.94 | 0.82 |
| `getDayOfMonth`, of objects | 0.54 | 5.47 | 4.54 | 0.12 |
| `getDayOfMonth`, of days | 6.72 | 5.47 | 4.54 | 1.48 |
| `lengthOfMonth`, of objects | 5.69 | 6.31 | 6.42 | 0.89 |
| `lengthOfMonth`, of days | 12.2 | 6.31 | 6.42 | 1.90 |
| `plusDays` | 11.5 | 0.25 | 1.83 | 6.3 |
| `plusMonths` | 13.2 | 16.0 | 13.9 | 0.95 |
| `plusYears` | 9.35 | 16.0 | 10.2 | 0.92 |
| `until` in `DAYS` | 10.9 | 0.26 | 0.26 | 43 |
| `until` in `MONTHS` | 2.62 | 13.2 | 13.0 | 0.20 |
| `until` in `YEARS` | 3.35 | 14.3 | 13.9 | 0.24 |

| Neoverse N2, 128 bits | `java.time` | plain loop | vechrono | `java.time` / vechrono |
| :--- | ---: | ---: | ---: | ---: |
| `of(year, month, dayOfMonth)` | 7.82 | 4.21 | 5.48 | 1.43 |
| `ofEpochDay(int[])` | 11.1 | 0.16 | 0.16 | 70 |
| `toEpochDayInt` | 5.03 | 0.15 | 0.45 | 11 |
| `LocalDateTimeVector.toLocalDate` | 18.2 | 0.87 | 0.75 | 24 |
| `atStartOfDay` | 7.23 | 0.31 | 0.41 | 18 |
| `getYear`, of objects | 0.49 | 4.54 | 5.84 | 0.08 |
| `getYear`, of days | 2.94 | 4.54 | 5.84 | 0.50 |
| `getDayOfMonth`, of objects | 0.49 | 4.68 | 5.29 | 0.09 |
| `getDayOfMonth`, of days | 5.39 | 4.68 | 5.29 | 1.02 |
| `lengthOfMonth`, of objects | 1.58 | 6.26 | 8.16 | 0.19 |
| `lengthOfMonth`, of days | 6.60 | 6.26 | 8.16 | 0.81 |
| `plusDays` | 13.1 | 0.20 | 0.78 | 17 |
| `plusMonths` | 8.48 | 14.3 | 15.4 | 0.55 |
| `plusYears` | 7.88 | 14.4 | 11.4 | 0.69 |
| `until` in `DAYS` | 9.80 | 0.20 | 0.28 | 35 |
| `until` in `MONTHS` | 2.36 | 11.5 | 12.2 | 0.19 |
| `until` in `YEARS` | 2.97 | 12.3 | 13.3 | 0.22 |

**Slower than `java.time`, or even with it:**

- `until` in `MONTHS` is slower on every CPU: 2.72 against 2.28 at 512 bits, 6.57 against 2.58 at
  256, and about 5 times as slow at 128 bits. In `YEARS` it is even at 512 bits and slower
  elsewhere.
- `getYear` and `getDayOfMonth` of `LocalDate` objects that are there are slower on every CPU, since
  an object holds both: about 3 times at 512 bits and 8 to 12 times at 128. From days the library is
  faster at 256 and 512 bits. At 128 bits `getYear` of days is slower on both CPUs, and
  `getDayOfMonth` of days is even on Arm.
- `plusMonths` and `plusYears` at 128 bits: even on the EPYC 7763, slower on Arm.
- `lengthOfMonth` on Arm is slower, of objects and of days, and of objects at 128 bits on the EPYC
  7763 by a little.

**Against the plain loop:**

- `plusDays` is slower on every CPU, 1.7 times at 512 bits and 4 to 7 elsewhere, and `toEpochDayInt`
  1.6 times at 512 bits and 3 to 6 elsewhere: the library also reads the range of its rows.
- `until` in `DAYS` and `atStartOfDay` are even at 256 and 512 bits. At 128 bits `atStartOfDay` is
  slower on both CPUs, and `until` in `DAYS` on Arm.
- The calendar operations are 2 to 5.7 times as fast at 256 and 512 bits. At 128 bits on the EPYC
  7763 they are between even and 1.6 times as fast. On Arm the plain loop is faster for `of`, the
  fields and, by 1.06 to 1.09 times, `plusMonths` and `until` in months and years.

**64 values a call** cost the library more a value than 4096 in nearly every row, at every width.
The cheap operations slow down by the largest factor: `toLocalDate` takes 0.71 against 0.17 at 512
bits, 0.96 against 0.35 at 256, and 1.21 against 0.63 and 1.14 against 0.75 at 128, on the EPYC 7763
and on Arm. It is then even with the plain loop at 256 bits and slower at 128. `plusDays` takes 0.89
against 0.39 at 512 bits. The calendar operations at 512 bits lose 0.4 to 1.2 ns: `plusMonths` takes
4.26 against 3.08, and `until` in years 3.98 against 2.99, so there `java.time`, at 2.92, is faster.

**Noise.** The medians of the two starts of a row differ by more than 1.15 times in two rows of
these tables, both of `java.time` on the EPYC 7763: `lengthOfMonth` of objects at 256 bits (5.72 and
7.16) and `plusMonths` at 128 bits (14.1 and 12.1). With the faster start the library is still
faster at the first, and slower at the second. A ratio between 0.9 and 1.15 is called even here.

No measured method of the library allocates, at any width or size. Not measured: `getMonthValue`,
`getDayOfYear`, `get(field)`, `plusWeeks`, the sums with `minus`, and the other units of `until`.
The files are `local-date-*`.

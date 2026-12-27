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

A range with more than 8 changes of the offset is done a value at a time by
`LocalDateTimeVector.atZone`, and there a plain loop is about as fast or faster. The same held in
0.1.0 for `ofInstant` if such a range also goes outside 1900 to 2100, the years of its table, as the
two centuries do; "One date far from the others" below has what it does since.

`InstantVector.plusNanos` with a delta for each value:

| the values span | form | EPYC 9V74, 512 bits | EPYC 9V74, 128 bits | EPYC 7763, 256 bits | EPYC 7763, 128 bits |
| :--- | :--- | ---: | ---: | ---: | ---: |
| any | `java.time` | 5.00 | 4.83 | 6.11 | 6.01 |
| any | plain loop | 2.31 | 2.39 | 2.59 | 2.81 |
| any | vechrono | 0.74 | 1.94 | 2.57 | 4.97 |

At 128 bits on the EPYC 7763 the plain loop is 1.8 times as fast as the library.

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

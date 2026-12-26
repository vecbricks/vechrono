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
0.46 ns in 14 of the 20 starts of the `-starts-` file, and 0.55 to 1.03 ns in the other 6. The rows
of a year and vechrono's of ten years have 12 to 22 starts, except the plain loop of `atZone` that
asks `ZoneRules`; it and all other rows have 2. The files are `array-types-release-*`, `-starts-*`
and `-rivals-*`; the columns at 128 bits are from `array-types-128bit-*`, 2 starts of older code
that was a third slower in the one row measured again, except vechrono's `ofInstant` over a year on
the EPYC 9V74, which is from the 10 starts of `array-types-128bit-starts-epyc9v74-2026-12-26.txt`.

`LocalDateTimeVector.ofInstant`:

| the values span | form | EPYC 9V74, 512 bits | EPYC 9V74, 128 bits | EPYC 7763, 256 bits | EPYC 7763, 128 bits |
| :--- | :--- | ---: | ---: | ---: | ---: |
| a year | `java.time` | 39.7 | 38.3 | 47.0 | 47.2 |
| a year | plain loop | 10.3 | 10.4 | 15.8 | 16.9 |
| a year | vechrono | 0.42 | 0.77 | 0.99 | 2.02 |
| four years | `java.time` | 39.7 | 36.8 | 46.8 | 46.0 |
| four years | plain loop | 10.3 | 10.3 | 21.0 | 20.8 |
| four years | vechrono | 0.59 | 2.45 | 1.52 | 4.32 |
| ten years | `java.time` | 38.7 | 39.7 | 47.0 | 47.6 |
| ten years | plain loop | 10.2 | 10.3 | 21.6 | 21.6 |
| ten years | vechrono | 1.67 | 2.13 | 2.80 | 2.99 |
| two centuries | `java.time` | 33.0 | 32.8 | 47.6 | 46.2 |
| two centuries | plain loop | 10.3 | 10.2 | 18.5 | 22.1 |
| two centuries | vechrono | 12.0 | 12.1 | 29.7 | 30.2 |

`LocalDateTimeVector.atZone`, then `toInstant`:

| the values span | form | EPYC 9V74, 512 bits | EPYC 9V74, 128 bits | EPYC 7763, 256 bits | EPYC 7763, 128 bits |
| :--- | :--- | ---: | ---: | ---: | ---: |
| a year | `java.time` | 48.5 | 49.5 | 61.5 | 61.6 |
| a year | plain loop | 22.5 | 22.8 | 29.6 | 29.5 |
| a year | vechrono | 0.90 | 1.84 | 1.54 | 3.32 |
| four years | `java.time` | 46.4 | 49.2 | 60.3 | 62.9 |
| four years | plain loop | 23.2 | 22.6 | 40.3 | 37.9 |
| four years | vechrono | 1.31 | 4.85 | 2.29 | 8.38 |
| ten years | `java.time` | 48.9 | 49.2 | 63.0 | 63.1 |
| ten years | plain loop | 23.0 | 22.5 | 42.1 | 42.1 |
| ten years | vechrono | 27.0 | 24.7 | 49.2 | 41.3 |
| two centuries | `java.time` | 38.6 | 42.6 | 64.2 | 73.8 |
| two centuries | plain loop | 21.9 | 23.0 | 48.2 | 47.5 |
| two centuries | vechrono | 24.8 | 25.0 | 52.7 | 51.5 |

A range with more than 8 changes of the offset is done a value at a time by
`LocalDateTimeVector.atZone`, and there a plain loop is about as fast or faster. The same holds for
`ofInstant` if such a range also goes outside 1900 to 2100, the years of its table, as the two
centuries do.

`InstantVector.plusNanos` with a delta for each value:

| the values span | form | EPYC 9V74, 512 bits | EPYC 9V74, 128 bits | EPYC 7763, 256 bits | EPYC 7763, 128 bits |
| :--- | :--- | ---: | ---: | ---: | ---: |
| any | `java.time` | 5.00 | 4.84 | 6.11 | 6.07 |
| any | plain loop | 2.31 | 2.37 | 2.59 | 2.59 |
| any | vechrono | 0.74 | 2.30 | 2.57 | 5.38 |

At 128 bits on the EPYC 7763 the plain loop is twice as fast as the library.

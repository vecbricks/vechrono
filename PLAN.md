# vechrono: the plan

The full plan, with every part's sheet, is row 679 of Varka's milestone 9:
[`sql/varka/plans/m9/VARKA-679.md`](https://github.com/vecbricks/varka/blob/master/sql/varka/plans/m9/VARKA-679.md)
in `vecbricks/varka`. This file is its summary for working here; where the two differ, that plan
wins until this file is corrected.

## 1. The goal

Spark answers every datetime expression by calling `java.time` once a row. Varka's kernels answer
a batch at a time, and each kernel must give `java.time`'s answer in every lane. `vechrono` holds
those batch forms outside Spark, as `java.time`'s API over vectors: its names and its meaning,
lane by lane, so that scalar `java.time` code ports to it line for line, and every lane equals
what `java.time` returns on the running JVM, at nanosecond precision. It is to Varka's datetime
kernels what [vfdlibm](https://github.com/vecbricks/vfdlibm) is to its math kernels. A form is
written and tested here first, where a build takes seconds and needs no Spark. Varka then emits
the same operations as its own IR nodes, and Varka's tests hold the emitted kernel to the
library's form and to `java.time`. No Varka kernel calls the library at run time.

## 2. How it grows

One form a pull request, each paired with the Varka row that lowers it:

1. An issue on each side, linked both ways. The library issue names the Varka row.
2. The library pull request comes first where it can: the form, its test against `java.time`,
   its planted faults and its benchmark. Its description says `Paired with vecbricks/varka row
   <n>`.
3. The Varka pull request lowers the form as IR nodes and checks the kernel against `java.time`.
4. When a release holds new forms, one Varka pull request raises the pinned version and adds
   the cross-check of those forms. Varka pins a released version and never a snapshot.
5. Neither side waits for the other, and a difference between the two is a finding of both: a
   hard-case line here and a fixture row in Varka before either fix merges.
6. The zone database is Varka's first: a change to it is made in Varka, and the library ports
   the merged change.

## 3. Scope, in order

**The unit is the nanosecond, from the first release.** A value is `java.time`'s: the seconds
since the epoch and the nanosecond of the second, 0 to 999,999,999, over `java.time`'s whole
range. Both words are `LongVector`s of one species. Each form has two named arms beside it:

1. **The micros arm**, Spark's `TimestampNanosVal`: a lane of microseconds since the epoch and
   a lane of the nanoseconds within the microsecond, 0 to 999. Varka's kernels compute this
   shape and are compared with it.
2. **The one-long arm**, one long of nanoseconds, over the years 1677 to 2262: a measured fast
   path.

An arm equals the contract through its conversion, on every lane of its domain.

**Release 0.1.0** holds, in this order:

1. `ZoneData` and `Zones`, the zone database in seconds, on the instant line and on the local
   line, ported from Varka's merged zone classes with the unit changed.
2. The layer below the API: instant to local as steps and as a table, and local to instant
   under the three rules, each with its micros arm and its one-long arm; `plusNanos`.
3. The API: `InstantVector`, `LocalDateTimeVector` and `ZonedDateTimeVector` with
   the methods of section 4, and a benchmark that holds them to no allocation.

**After 0.1.0**, the forms come as their Varka rows do: the clock fields and the cast to a day, the
calendar fields, the casts, truncation and the constructors, the sums and the difference, under
`java.time`'s names (`getYear`, `truncatedTo`, `until`, ...), the table of the local line, and the
forms that read the second word. Each comes in the contract's shape and both arms.

**Never here:** no parsing, no formatting, no `java.time` object in a lane, no time-zone data of
the library's own, no run-time dependency.

## 4. The API's shape

**The API** is `java.time`'s, over vectors: three carriers of `LongVector` words.

- `InstantVector`: `ofEpochSecond`, `getEpochSecond`, `getNano`, `plusSeconds` and `plusNanos`
  (a `long` or a `LongVector`), `atZone`.
- `LocalDateTimeVector`: `ofEpochSecond(epochSecond, nanoOfSecond, offset)`, with the offset a
  `ZoneOffset` or a `LongVector` of seconds, throwing `DateTimeException` for a nano outside 0
  to 999,999,999; `toEpochSecond(offset)`, `getNano`, `ofInstant(InstantVector, ZoneId)`,
  `atZone`.
- `ZonedDateTimeVector`: `ofLocal(ldt, zone, preferredOffset)`, `toInstant`,
  `toLocalDateTime`, `getOffset` (a lane of seconds), `withEarlierOffsetAtOverlap`,
  `withLaterOffsetAtOverlap`.

Each method has an overload whose last argument is a `VectorMask<Long>` of the live lanes. A
`ZoneOffset` is a lane of seconds. The API reduces the live lanes to their range and picks the
form below by itself: the table where it covers the range, else steps, else, for a range of
more than 8 changes, `java.time`'s scalar answer lane by lane, so that no call throws where
`java.time` does not. Its arrays live in a per-thread workspace, so no call allocates.

**The layer below**, for a caller that knows its range (Varka's kernels mirror it):

- `ZoneData`: one zone's offset changes in seconds, built at run time from the running JVM's
  `ZoneRules`, on the instant line and on the local line. `Zones`: the cache of `ZoneData`.
- `ZoneSteps` and `LocalSteps`: the scalars of the step form for a range, with 0, 2 or 8 steps,
  in seconds, micros (`ofMicros`) or nanos (`ofNanos`); `LocalSteps` carries the rule
  (`Resolve`) for a gap or an overlap.
- `VChrono`: the forms over steps or a table, `toLocal`, `toInstant`, `toInstantKept`,
  `plusNanos`, and their `*Micros` and `*Nanos` arms.
- `SecondTable`, `ZoneTable` and `NanoTable`: the table form in each shape, a bucket of about
  six days from 1900 to 2100; `ZoneTable` has the layout Varka's row 686 reads.

## 5. The contract

For a zone's rules read on the running JVM, each live lane of each method of the API equals the
result of the `java.time` method of the same name on that lane's value, with that JVM's rules,
to the nanosecond, and a call throws the exception `java.time` throws when any live lane would.
In the layer below, each live lane equals the form's `java.time` definition inside the domain
of the steps or the table it was given; a live lane outside it has an unspecified value, and
nothing is checked. An arm equals the contract through its conversion. A lane that is not live
holds the first argument's bits.

For a lane `(s, n)`, `instantOf(s, n)` is `Instant.ofEpochSecond(s, n)` and `localOf(s, n)` is
`LocalDateTime.ofEpochSecond(s, n, ZoneOffset.UTC)`:

| form below the API | its `java.time` definition, for a lane `(s, n)` |
| :--- | :--- |
| `toLocal` | `LocalDateTime.ofInstant(instantOf(s, n), zone)` |
| `toInstant`, earlier offset | `localOf(s, n).atZone(zone).toInstant()` |
| `toInstant`, a gap's end | the gap's instant when `localOf(s, n)` is in a gap, else as above |
| `toInstantKept` | `ZonedDateTime.ofLocal(localOf(s, n), zone, kept).toInstant()` |
| `plusNanos` | `instantOf(s, n).plusSeconds(ds).plusNanos(dn)`, for a delta of two words `(ds, dn)` |

The gap's end is a rule of Spark's, not a `java.time` method, so it is in the layer below only.

## 6. Testing

The method is differential: every form is compared with `java.time`, called once a lane on the
same JVM, with that JVM's rules. **No expected value is committed.** A hard-case file holds
inputs only (a zone id and an instant or a local time), and each test computes the expected
value with `java.time`.

- **The harness** (`Oracle`, `Inputs`, the checks) compares both words at nanosecond precision,
  at every vector width the host has. Its self-test shows that the checks fail on a wrong lane.
- **Planted faults.** Each fault is a one-line change named by `-Dvechrono.fault=<name>`, run in
  a JVM of its own by a surefire execution `fault-<name>`, and must make one named test case fail
  by an assertion. A test that does not fail under its fault proves nothing.
- **Every zone, every night.** A sweep runs every second around every offset change of every
  zone the JDK names, under each rule, at each width; a mismatch becomes a hard-case line.
- **No count of the JDK's zones, rules or changes is asserted.** Tests iterate
  `ZoneId.getAvailableZoneIds()` and print the counts with the tzdb version.

## 7. Measurement

A claim about speed traces to a committed file under `bench/results/`, written by the benchmark
workflow on GitHub's runners: an AMD EPYC 7763 at 256 and 128 bits, and an AVX-512 host at 512
bits. JMH runs with the body inlined and the arms of a comparison in one run. A ratio under 1.3
is run again and compared by minimums. The laptop's numbers are never quoted.

## 8. The rules

- **The licence.** Never copy or translate a line of OpenJDK's `java.time`, ThreeTen,
  Joda-Time or cctz, and never open those sources. `java.time` is read through its Javadoc and
  its behaviour alone, and called from tests as the oracle.
- **The time-zone data.** The library reads the rules of the JVM it runs in, so its answers move
  with that JVM's tzdb exactly as `java.time`'s do. That is the contract, not a defect.
- **Changes** go through pull requests on branches; the founding commit and the owner's release
  commits are the exceptions. Every part is under 1000 changed lines.
- **Releases** are owner-run, from a tag, to Maven Central as `io.github.vecbricks:vechrono`.
  0.1.x supports JDK 25 only, since the Vector API is incubating.

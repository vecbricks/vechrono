# vechrono: the plan

The full plan, with every part's sheet, is row 679 of Varka's milestone 9:
[`sql/varka/plans/m9/VARKA-679.md`](https://github.com/vecbricks/varka/blob/master/sql/varka/plans/m9/VARKA-679.md)
in `vecbricks/varka`. This file is its summary for working here; where the two differ, that plan
wins until this file is corrected.

## 1. The goal

Spark answers every datetime expression by calling `java.time` once a row. Varka's kernels answer
a batch at a time, and each kernel must give `java.time`'s answer in every lane. `vechrono` holds
those batch forms outside Spark: functions over `LongVector` lanes whose every lane equals what
`java.time` returns on the running JVM, at nanosecond precision. It is to Varka's datetime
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

**The unit is the nanosecond, from the first release.** A value has two shapes:

1. **The two words**, the contract and the reference over the whole range: a lane of
   microseconds since the epoch and a lane of the nanoseconds within the microsecond, 0 to 999
   (Spark's `TimestampNanosVal`). Both words are `LongVector`s of one species. A microsecond
   timestamp is the same value with a zero second word.
2. **One long of nanoseconds**, `micros * 1000 + nanos`, an arm of each form over the years 1677
   to 2262: a measured fast path.

**Release 0.1.0** holds, in this order:

1. `ZoneData` and `Zones`, the zone database, on the instant line and on the local line, ported
   from Varka's merged zone classes.
2. Instant to local, `VChrono.toLocal`, as one offset and as steps, masked and with no mask.
3. The table form of instant to local.
4. Local to instant under the three rules: `VChrono.toInstant` and `VChrono.toInstantKept`.
5. The one-long arm of each of those.
6. `plusNanos` in both shapes, the smallest form that reads and writes both words.

**After 0.1.0**, the forms come as their Varka rows do: the clock fields and the cast to a day,
the calendar fields, the casts, truncation and the constructors, the sums and the difference,
the table of the local line, and the forms that read the second word. Each comes in both shapes.

**Never here:** no parsing, no formatting, no `java.time` object in a lane, no time-zone data of
the library's own, no run-time dependency.

## 4. The API's shape

- `ZoneData`: one zone's offset changes, built at run time from the running JVM's `ZoneRules`,
  on the instant line and on the local line. `Zones`: the cache of `ZoneData` by rules.
- `ZoneSteps` and `LocalSteps`: the scalars of the step form for a range of instants or of local
  times, with 0, 2 or 8 steps; `LocalSteps` carries the rule (`Resolve`) for a gap or an overlap.
- `VChrono`: the public vector forms and their scalar twins. Each form takes its argument lanes,
  the steps or a table, and optionally a mask of live lanes.
- `ZoneTable`: the table form, a bucket of 2^39 microseconds from 1900 to 2100, in the layout
  Varka's row 686 reads.

## 5. The contract

For a `ZoneData` built from a zone's rules on the running JVM, each live lane of each function
equals the result of the function's `java.time` definition on that lane's argument, with that
JVM's rules, to the nanosecond, for every lane inside the domain of the steps or the table it was
given. The one-long arm gives the same value as `micros * 1000 + nanos`. A lane that is not live
holds the first argument's bits. A live lane outside the domain has an unspecified value: the
caller gives the range, as a Varka kernel's runner does.

| function | its `java.time` definition, for a lane `(m, n)` | the second word |
| :--- | :--- | :--- |
| `toLocal` | `LocalDateTime.ofInstant(instantOf(m, n), zone)` | untouched |
| `toInstant`, earlier offset | `localOf(m, n).atZone(zone).toInstant()` | untouched |
| `toInstant`, a gap's end | the gap's instant when `localOf(m, n)` is in a gap, else as above | 0 in a gap |
| `toInstantKept` | `ZonedDateTime.ofLocal(localOf(m, n), zone, kept).toInstant()` | untouched |
| `plusNanos` | `instantOf(m, n).plusNanos(dm * 1000 + dn)` | read and written |

`instantOf(m, n)` is `Instant.ofEpochSecond(floorDiv(m, 1_000_000), floorMod(m, 1_000_000) *
1000 + n)`, and `localOf(m, n)` the same second and nanosecond as a `LocalDateTime` at UTC.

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

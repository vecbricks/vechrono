# vechrono: the plan

The full plan, with every part's sheet, is row 679 of Varka's milestone 9:
[`sql/varka/plans/m9/VARKA-679.md`](https://github.com/vecbricks/varka/blob/master/sql/varka/plans/m9/VARKA-679.md)
in `vecbricks/varka`. This file is its summary for working here; where the two differ, that plan
wins until this file is corrected. The owner decided the two levels of section 4, the tests of section 6, their place in 0.1.0
(section 3, item 4) and the exception in section 8 on 25 December 2026: there this file wins until
that plan is amended.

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
2. The library pull request comes first: the form, its test against `java.time`, its planted
   faults and its benchmark. Its description says `Part of vecbricks/varka row <n>`. A design is
   proved and measured here before Varka builds it.
3. The Varka pull request lowers the merged form as IR nodes and checks the kernel against
   `java.time`.
4. When a release holds new forms, one Varka pull request raises the pinned version and adds
   the cross-check of those forms. Varka pins a released version and never a snapshot.
5. A difference between the two is a finding of both: a hard-case line here and a fixture row in
   Varka before either fix merges.
6. The zone database is the library's first too: a change to it is made here, and Varka ports the
   merged change.

## 3. Scope, in order

**The unit is the nanosecond, from the first release.** A value is `java.time`'s: the seconds since
the epoch and the nanosecond of the second, 0 to 999,999,999, over `java.time`'s whole range. The
base level takes both words as `LongVector`s of one species, the upper level as arrays. Each form
of the base level has two named arms beside it:

1. **The micros arm**, Spark's `TimestampNanosVal`: a lane of microseconds since the epoch and
   a lane of the nanoseconds within the microsecond, 0 to 999. Varka's kernels compute this
   shape and are compared with it.
2. **The one-long arm**, one long of nanoseconds, over the years 1677 to 2262: a measured fast
   path.

An arm equals the contract through its conversion, on every lane of its domain.

**Release 0.1.0** holds, in this order:

1. `ZoneData` and `Zones`, the zone database in seconds, on the instant line and on the local
   line. Varka ports the merged classes.
2. The base level: instant to local as steps and as a table, and local to instant
   under the three rules, each with its micros arm and its one-long arm; `plusNanos`.
3. The API: `InstantVector`, `LocalDateTimeVector` and `ZonedDateTimeVector` with
   the methods of section 4, and a benchmark that holds the forms that take their result to no
   allocation. Issue 10 has the first two types, issue 11 the zone methods.
4. The checks of section 6: the night's sweep and fuzz, the mutation run, and the ported tests of
   every method the release has.

**After 0.1.0**, the forms come as their Varka rows do: the clock fields and the cast to a day, the
calendar fields, the casts, truncation and the constructors, the sums and the difference, under
`java.time`'s names (`getYear`, `truncatedTo`, `until`, ...), the table of the local line, and the
forms that read the second word. Each comes in the contract's shape and both arms.

**Never here:** no parsing, no formatting, no `java.time` object in a lane, no time-zone data of
the library's own, no run-time dependency.

## 4. The API's two levels

**The base level works on one vector, and the upper level on whole arrays.** The owner chose this on
25 December 2026, in place of types that hold two `LongVector`s: on JDK 25 an object that holds a
vector copies its lanes to the heap, so such a type allocates on every call. A type over arrays
also looks at the range of its values, and at the zone, once an array and not once a vector.

Two rules hold the levels together:

- All arithmetic on lanes is in the base level. The upper level adds the loop, the checks and the
  choice of a form, so the two cannot give different answers.
- A caller can go from one to the other: an upper type gives out its arrays, and takes arrays.

### The base level

For a caller that writes the loop and knows its range. Varka's kernels mirror it. It checks no
value, and allocates nothing in the loop.

- `ZoneData`: one zone's offset changes in seconds, built at run time from the running JVM's
  `ZoneRules`, on the instant line and on the local line. `Zones`: the cache of `ZoneData`.
- `ZoneSteps` and `LocalSteps`: the scalars of the step form for a range, with 0, 2 or 8 steps,
  in seconds, micros (`ofMicros`) or nanos (`ofNanos`); `LocalSteps` carries the rule
  (`Resolve`) for a gap or an overlap.
- `VChrono`: the forms over steps or a table, `toLocal`, `toInstant`, `toInstantKept`,
  `plusNanos`, and their `*Micros` and `*Nanos` arms. Each has an overload whose last argument is a
  `VectorMask<Long>` of the live lanes.
- `ZoneTable`: the table form, in seconds, micros (`ofMicros`) or nanos (`ofNanos`), a bucket of
  about six days from 1900 to 2100, with the layout Varka's row 686 reads.

### The upper level

`java.time`'s names over three types. Each is a final class over arrays of one length: the seconds,
the nanoseconds of the second, and which rows are valid.

- `InstantVector`: `ofEpochSecond`, `plusSeconds` and `plusNanos` (a `long`, or a `long[]` with a
  delta a row), `atZone`.
- `LocalDateTimeVector`: `ofEpochSecond(epochSecond, nanoOfSecond, offset)`, with the offset a
  `ZoneOffset` or an array of seconds; `toEpochSecond(offset)`, `ofInstant(InstantVector, ZoneId)`,
  `atZone`.
- `ZonedDateTimeVector`: `ofLocal(ldt, zone, preferredOffset)`, `toInstant`, `toLocalDateTime`,
  `getOffset` (seconds, a row each), `withEarlierOffsetAtOverlap`, `withLaterOffsetAtOverlap`. It
  holds what a `ZonedDateTime` holds: the local time, the offset and the zone.

**The result.** Each method has two forms. The first creates its result, as `java.time` does, so
scalar code ports line for line. The second takes the result to write into as its last argument and
returns it; it allocates nothing after warm-up. The result may be the receiver itself, where the
types agree. No method changes its receiver otherwise.

**Rows that are not valid.** A bitmap in a `long[]`, one bit a row and the lowest bit first, says
which rows hold a value; no bitmap means that all do. A row that is not valid stays so in the
result, its words there are unspecified, and it never makes a call throw. A result of two inputs is
valid where both are.

**Exceptions** are `java.time`'s, of the class the scalar method throws for the lowest valid row it
throws for, with a message that names the row and its value. After an exception the words of the
result are unspecified.

**The arrays.** `getEpochSecond()` and `getNano()` copy into a new array, or into one the caller
gives. `wrap` makes a type over the caller's own arrays with no copy, after one check that each
valid row's nanosecond is from 0 to 999,999,999; `wrap` and the methods that give those arrays out
are the only names with no `java.time` counterpart.

**The choice of the form.** A zone method takes the least and the greatest valid value, then the
steps where that range holds at most 8 changes, else the table where it covers the range, else
`java.time`'s scalar answer a row, so that no call throws where `java.time` does not.

## 5. The contract

For a zone's rules read on the running JVM, each valid row of each method of the upper level equals
the result of the `java.time` method of the same name on that row's value, with that JVM's rules,
to the nanosecond, and a call throws the exception `java.time` throws when any valid row would.
In the base level, each live lane equals the form's `java.time` definition inside the domain
of the steps or the table it was given; a live lane outside it has an unspecified value, and
nothing is checked. An arm equals the contract through its conversion. A lane that is not live
holds the first argument's bits.

For a lane `(s, n)`, `instantOf(s, n)` is `Instant.ofEpochSecond(s, n)` and `localOf(s, n)` is
`LocalDateTime.ofEpochSecond(s, n, ZoneOffset.UTC)`:

| form of the base level | its `java.time` definition, for a lane `(s, n)` |
| :--- | :--- |
| `toLocal` | `LocalDateTime.ofInstant(instantOf(s, n), zone)` |
| `toInstant`, earlier offset | `localOf(s, n).atZone(zone).toInstant()` |
| `toInstant`, a gap's end | the gap's instant when `localOf(s, n)` is in a gap, else as above |
| `toInstantKept` | `ZonedDateTime.ofLocal(localOf(s, n), zone, kept).toInstant()` |
| `plusNanos` | `instantOf(s, n).plusSeconds(ds).plusNanos(dn)`, for a delta of two words `(ds, dn)` |

The gap's end is a rule of Spark's, not a `java.time` method, so it is in the base level only.

## 6. Testing

The method is differential: every form is compared with `java.time`, called once a lane on the
same JVM, with that JVM's rules. **No expected value is committed**, but in the ported tests
below. A hard-case file holds inputs only (a zone id and an instant or a local time), and each test computes the expected
value with `java.time`.

- **The harness** (`Oracle`, `Inputs`, the checks) compares both words at nanosecond precision,
  at every vector width the host has. Its self-test shows that the checks fail on a wrong lane.
- **Planted faults.** Each fault is a one-line change named by `-Dvechrono.fault=<name>`, run in
  a JVM of its own by a surefire execution `fault-<name>`, and must make one named test case fail
  by an assertion. A test that does not fail under its fault proves nothing.
- **Mutants (#36).** Planted faults are the bugs somebody thought of. Two runs make the others. PIT
  changes the scalar code: the zone database, the steps, the table's build, the cache, and the
  checks, the choice by rule and the scalar twins of `VChrono`. In a vector body there is little for
  PIT to change, so a survey changes those by hand, one step at a time: a threshold one second off,
  `GE` for `GT`, the sign of a delta, and each choice of an arm or of a number of steps. A mutant
  that no test catches gets a test, or a written reason why no input shows it.
- **Coverage (#36)** of the same scalar code, by JaCoCo, says what no test runs. It is a list of
  gaps and no measure of the tests: a vector body reads as covered after one lane. Both tools run
  from scripts and are no part of the pom.
- **Fuzzing, every night (#37).** Beside the sweep, a seeded program draws made-up rules, ranges,
  masks and second words, with a fresh seed each night. The log and the failure's issue print the
  seed, which replays the failure. A mismatch on a zone of the JDK becomes a hard-case line; one on
  made-up rules, which have no zone id, becomes a named test that builds the rules.
- **The tests of `java.time` itself (#38),** ported from ThreeTen's backport, `threetenbp` (BSD
  3-clause); section 8 has the terms. A method takes the tests of its `java.time` definition
  (section 5), on inputs inside its domain, in every lane and at every width; a class of the API
  arrives with its own. A list names every test left out and why: a method the library does not
  have, an input outside the domain, or a rule with no `java.time` twin, such as a gap's end.
  These files alone hold expected values, and each value is compared with `java.time` too. If the
  two differ, the test fails, with one exception: a case on a named region whose rules have changed
  since, which is listed by name with the tzdb version that changed it.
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
  its behaviour alone, and called from tests as the oracle. One exception: the test files of
  `threetenbp` may be read and ported, into a test directory of their own, with its copyright
  notice and licence. Its main sources stay closed, and so do the JDK's tests, which are under
  GPL v2.
- **The time-zone data.** The library reads the rules of the JVM it runs in, so its answers move
  with that JVM's tzdb exactly as `java.time`'s do. That is the contract, not a defect.
- **Changes** go through pull requests on branches; the founding commit and the owner's release
  commits are the exceptions. Every part is under 1000 changed lines.
- **Releases** are owner-run, from a tag, to Maven Central as `io.github.vecbricks:vechrono`.
  0.1.x supports JDK 25 only, since the Vector API is incubating.

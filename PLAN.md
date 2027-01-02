# vechrono: the plan

The full plan, with every part's sheet, is row 679 of Varka's milestone 9:
[`sql/varka/plans/m9/VARKA-679.md`](https://github.com/vecbricks/varka/blob/master/sql/varka/plans/m9/VARKA-679.md)
in `vecbricks/varka`. This file is its summary for working here; where the two differ, that plan
wins until this file is corrected. The owner decided the two levels of section 4, the tests of
section 6, their place in 0.1.0 (section 3, item 4) and the exception in section 8 on 25 December
2026: there this file wins until that plan is amended.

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
   under the rules of `Resolve`, each with its micros arm and its one-long arm; `plusNanos`.
3. The API: `InstantVector`, `LocalDateTimeVector` and `ZonedDateTimeVector` with
   the methods of section 4, and a benchmark that holds the forms that take their result to no
   allocation. Issue 10 has the first two types, issue 11 the zone methods.
4. The checks of section 6: the night's sweep and fuzz, the mutation run, and the ported tests of
   every method the release has.

**Release 0.2.0** adds, on top of 0.1.0:

1. The clock fields and the calendar fields, in `VChrono`, `LocalDateTimeVector` and
   `ZonedDateTimeVector`, and `get(TemporalField)` in the two array types. `VChrono.epochDay` is
   the cast to a day.
2. `truncatedTo` in all three array types and in `VChrono`.
3. Epoch milliseconds and microseconds, in `InstantVector` and `VChrono`.
4. `ofInstant` and `InstantVector.atZone` that keep the table when some dates are outside its years.

**Release 0.3.0** adds no public method. It has the table of the local line (issue 93), loops of
`plusNanos` and `truncatedTo` that are chosen by the CPU, and a fix of a rare allocation.

**After 0.3.0**, the forms come as their Varka rows do: the other casts, the constructors, the
calendar sums and the difference, under `java.time`'s names (`plusMonths`, `until`, ...), arrays of
dates, and the forms that read the second word. Each comes in the contract's shape and both arms.
`LocalDateVector` is the array of dates: first its conversions, then its fields and
`lengthOfMonth`, then `of(year, month, dayOfMonth)`, and its sums after those of local times.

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
value. Its forms with no mask allocate nothing in the loop, with two exceptions, both on x86 with
vectors of 128 bits: `toInstantGapEnd` and `toInstantKept` with 8 steps follow two values, which is
more than C2 takes into one loop, and once a loop of 8 steps has run, under any rule, one of theirs
with fewer steps may allocate too. The forms with a mask also allocate there, since C2 has no mask
of two lanes on x86. The lanes are right in every case.

That is for a method with one loop, which calls one form, or `toInstantGapEnd` and `insideGap`. C2
limits the size of all it compiles together, a caller's other loops included, so a method that runs
several loops of 8 steps has no such promise. `toInstantKept` takes the most of that size. C2 also
leaves a call of a method that already has compiled code of more than `InlineSmallCode` bytes, 2500
by default on x86, so the order of its compiles counts. A method that called three loops of
`daysUntil` allocated in one of them, and did not with that limit raised. The promise is what the
tests tagged `alone` measure, in a JVM with tiers. Without them (`-XX:-TieredCompilation`) the limit
is 1000, and `monthsUntil` and some of the calendar sums allocate; at 2500 they do not.

- `ZoneData`: one zone's offset changes in seconds, built at run time from the running JVM's
  `ZoneRules`, on the instant line and on the local line. `Zones`: the cache of `ZoneData`.
- `ZoneSteps` and `LocalSteps`: the scalars of the step form for a range, with 0, 2 or 8 steps,
  in seconds, micros (`ofMicros`) or nanos (`ofNanos`); `LocalSteps` carries the rule
  (`Resolve`) for a gap or an overlap.
- `VChrono`: the forms over steps or a table, `toLocal`, `toInstant`,
  `toInstantGapEnd`, `toInstantKept`, `plusNanos`, and their `*Micros` and `*Nanos` arms. Each
  has an overload whose last argument is a `VectorMask<Long>` of the live lanes. Each rule of a gap
  or an overlap that needs code of its own has a method of its own: a loop that chose the rule would
  allocate its vectors.
- `VChrono.getHour`, `getMinute` and `getSecond`, and their `*Micros` and `*Nanos` arms, each with
  its `VectorMask` overload: the clock fields of a local time. They take no steps and read the first
  word alone.
- `VChrono.epochDay`, `getYear`, `getMonthValue`, `getDayOfMonth` and `getDayOfYear`, with the same
  two arms and masks: the day of a local time and its calendar fields, for every day that
  `LocalDateTime` holds.
- `VChrono.dayOfWeek`, `quarterOfYear`, `weekOfWeekBasedYear` and `weekBasedYear`, with the same
  arms and masks, named for the fields that `get(TemporalField)` takes.
- `VChrono.plusDays`, `plusMonths` and `plusYears`, with the same two arms, each with a `long` for
  all lanes or a `LongVector` of an amount for each. A calendar sum moves a local time by whole
  days, so it changes the first word alone. The level stays small, so there is no `plusWeeks` and no
  `minus`, which are one operation more for the caller, and no `VectorMask` overload: these forms
  check nothing, and a blend after them does the same.
- `VChrono.daysUntil` and `monthsUntil`, with the same two arms, for two local times of one word,
  and `secondsUntil` and `microsUntil` for two of both words: what `until` counts, toward zero. They
  have no mask, as the sums have none. Other units have no form. A longer one, but for an era, is a
  quotient of one of these by a constant, which a plain loop over the counts makes with a
  multiplication.
- `VChrono.truncatedTo` and `truncatedToNano`, the arms `truncatedToMicros`,
  `truncatedToMicrosNano` and `truncatedToNanos`, each with its `VectorMask` overload: a value
  truncated to a unit from nanoseconds to days. An instant and a local time take the same forms.
- `VChrono.splitNanos` and `splitNanosNano`: a count of nanoseconds as seconds and a nanosecond, by
  `floorDiv` and `floorMod`.
- `VChrono.splitMillis` and `splitMicros` with `splitMillisNano` and `splitMicrosNano`: the same for
  a count of milliseconds or microseconds. `joinMillis` and `joinMicros`: the count of the two
  words, rounded down, modulo 2^64. These have no micros or one-long arm, being conversions between
  such forms themselves.
- `ZoneTable`: the table form, in seconds, micros (`ofMicros`) or nanos (`ofNanos`), a bucket of
  about six days from 1900 to 2100, with the layout Varka's row 686 reads.

### The upper level

`java.time`'s names over final classes. Three hold arrays of one length, from index 0: the
seconds, the nanoseconds of the second, and a bitmap of the valid rows. `LocalDateVector` holds the
epoch days and a bitmap. All arrays are `long[]`, the days too: those of `LocalDate` go 170 times as
far as an int does. Spark and Arrow hold a day in an int, so `ofEpochDay` also takes an `int[]`, and
`toEpochDayInt`, which is `Math.toIntExact` of `toEpochDay`, gives one back.

| type | its seconds count | methods |
| :--- | :--- | :--- |
| `InstantVector` | from the epoch | `ofEpochSecond(epochSecond, nanoAdjustment)`, `ofEpochMilli`, `ofEpochMicros`, `toEpochMilli`, `toEpochMicros`, `plusSeconds`, `plusNanos`, `truncatedTo`, `atZone`, `getEpochSecond`, `getNano` |
| `LocalDateTimeVector` | as if at UTC | `of(year, month, dayOfMonth, hour, minute, second, nanoOfSecond)`, `ofEpochSecond(epochSecond, nanoOfSecond, offset)`, `ofInstant(instant, zone)`, `atZone`, `toEpochSecond(offset)`, `toLocalDate`, `getHour`, `getMinute`, `getSecond`, `getNano`, `getYear`, `getMonthValue`, `getDayOfMonth`, `getDayOfYear`, `get(field)`, `truncatedTo`, `plusDays`, `plusWeeks`, `plusMonths`, `plusYears`, `minusDays`, `minusWeeks`, `minusMonths`, `minusYears`, `until(end, unit)` |
| `LocalDateVector` | none: its days count from 1970-01-01 | `of(year, month, dayOfMonth)`, `ofEpochDay`, of a `long[]` or an `int[]`, `toEpochDay`, `toEpochDayInt`, `atStartOfDay`, `getYear`, `getMonthValue`, `getDayOfMonth`, `getDayOfYear`, `get(field)`, `lengthOfMonth`, `plusDays`, `plusWeeks`, `plusMonths`, `plusYears`, `minusDays`, `minusWeeks`, `minusMonths`, `minusYears`, `until(end, unit)` |
| `ZonedDateTimeVector` | from the epoch, with an offset a row beside it, and one zone | `ofLocal(local, zone, preferredOffset)`, `toInstant`, `toLocalDateTime`, `toEpochSecond`, `getHour`, `getMinute`, `getSecond`, `getNano`, `getYear`, `getMonthValue`, `getDayOfMonth`, `getDayOfYear`, `get(field)`, `getOffset`, `getZone`, `withEarlierOffsetAtOverlap`, `withLaterOffsetAtOverlap`, `truncatedTo` |

**Arguments a row.** The sums take a `long` or a `long[]`. An offset is a
`ZoneOffset` or a `long[]` of seconds; one outside 18 hours either way throws `DateTimeException`,
as `ZoneOffset.ofTotalSeconds` does. A null `preferredOffset` means the earlier offset, as in
`java.time`. A nanosecond adjustment may be any `long`; a nanosecond of the second may not. Each
method that takes arrays has an overload with a bitmap of their valid rows after them, but for
`ofLocal`, whose valid rows are those of `local`. Its `preferredOffset` is a `long[]` or null, and
has no `ZoneOffset` overload, since a null would fit both.

**The result.** Each method has two forms. The first creates its result, as `java.time` does, so
scalar code ports line for line. The second takes the result to write into as its last argument
and returns it.

- Its length must be that of the inputs, or the call throws `IllegalArgumentException`.
- It may be the receiver or an argument, or share an array with one, if the array holds the same
  word in both. An array that holds two different words of one call makes the result unspecified.
- A `ZonedDateTimeVector` takes the zone of the call, whatever zone it had.
- No method changes its receiver or an argument in another way.
- `toEpochSecond` with an offset a row returns a `long[]`, so a second array could be the offsets'
  bitmap or the result. It has a form with neither and one with both, whose bitmap may be null.
- The second form allocates nothing after warm-up, but for a zone that `ZoneData` does not serve,
  and for a zone other than the last call's, whose entry is looked up. A workspace for each thread holds the numbers of
  the steps, the table's scratch, the last zone with its entry, a copy of one block of rows where
  `ofInstant` takes blocks, and a buffer of one vector for each word. The rows after the last whole vector go through that buffer, so there is no scalar tail and
  no mask. An object that gets its first bitmap allocates it once and keeps it. Where a start and an
  end of `until`, of any two rows, lie too far apart for a long, `java.time` counts each valid row
  first, which may allocate.
- C2 stops inlining at a limit on the size of all it compiles together, and a vector that meets a
  call past it is an object. So each loop over vectors is a method of a class that C2 does not inline
  into a caller (`NotInlined`), and has the whole limit to itself, however many calls the caller's
  method makes.

**Rows that are not valid.** The bitmap has one bit a row, the lowest bit of the first `long` first,
and at least `(length + 63) / 64` longs. Bits past the last row are ignored in an input and 0 in a
result. No bitmap means that every row is valid. An object never shares its bitmap with a result.
A row of a result is valid where it is valid in every input. The words of a row that is not valid
are unspecified, so the loop calls the forms with no mask; but such a row is left out of the least
and the greatest value and of every check, and never makes a call throw.

**Exceptions** are `java.time`'s, of the class the scalar method throws for the lowest valid row it
throws for, with a message that names the row and its value. After one, the words of the result are
unspecified.

**The arrays.** The getters above copy into a new array, or into one the caller gives. These names
alone have no `java.time` counterpart: `length()`; `secondArray()`, `nanoArray()`, `offsetArray()`,
`epochDayArray()` and `validArray()`, which give out the arrays themselves; and `wrap`, on every
type but `ZonedDateTimeVector`, which makes an object over the caller's arrays with no copy. `wrap`
throws `DateTimeException` for a valid row whose nanosecond is not from 0 to 999,999,999 or whose
seconds or day the `java.time` type cannot hold. A caller who writes to the arrays keeps to that
range; past it, results are unspecified. `ofEpochMicros` and `toEpochMicros`, of `InstantVector`, are two more: `java.time` names the pair of milliseconds, and the owner approved
these names on 27 December 2026. `toEpochMicros` rounds down, as `toEpochMilli` does.
`toEpochDayInt`, of `LocalDateVector`, is one more, for the days of Spark and Arrow.
There is no `wrap` of a `ZonedDateTimeVector`, since an offset must belong to its zone.

**From an instant to a local time,** a method takes the least and the greatest valid value and then
the first of these that serves it: the steps, for at most 8 changes; the table, where the zone has
one and it covers the range; where the zone has a table and the range meets its years and goes past
them, a block of rows at a time, in which the valid rows inside those years take the steps or the
table of their own range and each of the others a scalar answer, or, where the block is short or
none of its rows is inside, every row a scalar answer; else, and for a short array, a scalar answer a
row, from the zone's entry. A scalar answer equals `java.time`. **From a local time to an instant**
it takes the first of the same four, with a table of its own; a block of rows always takes that table,
however short it is, and then a scalar answer for each valid row outside the years. A zone that `ZoneData`
does not serve always takes the scalar answer, from its `ZoneRules`. So no call throws where `java.time` does not.

**The preferred offset.** `ofLocal` does not use `toInstantKept`, which follows two values and so
allocates at 128 bits on x86. It takes the instants of the earlier and of the later offset in a loop
each, a block of rows at a time, and then chooses for each row.

**The table of local times** has the buckets of `ZoneTable` in seconds, and is no part of the API. A
change is a window on the local line, the times that it skips or repeats, so a bucket holds the end
of the window that it meets, and the offsets before and after it. The start is the end less the
difference of the two. A window over the edge between two buckets is in both. If two windows meet one
bucket, the zone has no such table.

**A gap.** `atZone` and `ofLocal` take the instant with the offset before the gap, and the result has
the offset after it. So a local time in a gap moves later by the length of the gap, as in
`java.time`, and is not the one that was given. The offset is not looked up at the instant: a zone's
offset may change again before the time that the gap moved to.

**An overlap.** `withEarlierOffsetAtOverlap` and `withLaterOffsetAtOverlap` find the new offset
from the local time, by the steps, the table or a scalar answer as `atZone` does. The first two give each local
time an offset that the zone has there. A gap may have moved a row past the start of the next
change, and then `java.time` keeps an offset that the zone does not have there. So a zone with two
changes nearer than 36 hours, the longest gap there can be, takes the scalar answer; no zone of
tzdb is known to have them.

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
| `toInstant`, later offset | in an overlap, `localOf(s, n).toInstant(later)` with the offset after it, else as for the earlier offset |
| `toInstantGapEnd` | the gap's instant when `localOf(s, n)` is in a gap, else as for the earlier offset |
| `toInstantKept` | `ZonedDateTime.ofLocal(localOf(s, n), zone, kept).toInstant()` |
| `plusNanos` | `instantOf(s, n).plusSeconds(ds).plusNanos(dn)`, for a delta of two words `(ds, dn)` |
| `getHour`, `getMinute`, `getSecond` | `localOf(s, n).getHour()`, `.getMinute()`, `.getSecond()`; `n` is not read |
| `epochDay`, `getYear`, `getMonthValue`, `getDayOfMonth`, `getDayOfYear` | `localOf(s, n).toLocalDate().toEpochDay()`, and the method of `localOf(s, n)` of the same name; `n` is not read |
| `plusDays`, `plusMonths`, `plusYears` | the method of `localOf(s, n)` of the same name, with the lane's amount; `n` stays as it is |
| `daysUntil`, `monthsUntil` | `localOf(s, 0).until(localOf(t, 0), unit)` of that unit, for a start `(s, n)` and an end `(t, m)` |
| `secondsUntil` | `localOf(s, n).until(localOf(t, m), SECONDS)`; `microsUntil` is the same with `MICROS`, of microseconds |

The later offset is that of `withLaterOffsetAtOverlap`, but for one case that no zone of the JDK
has: a gap that moves the local time to or past the next change. The gap's end is a rule of Spark's,
not a `java.time` method, so it is in the base level only.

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
- **Allocation.** The benchmarks of the forms must not allocate, but each runs one shape of input,
  and C2 decides what to inline from what ran before. So a test tagged `alone`, in a JVM of its
  own, also gives one thread zones and ranges in turn. C2 also decides by which method it compiled
  first, so each night counts the starts of the JVM in which such a test fails. Some of these tests
  make several calls from one method, which C2 may compile together.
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
workflow on GitHub's runners: an AMD EPYC 7763 at 256 and 128 bits, an AVX-512 host at 512
bits, and a Neoverse N2 where the 128 bits of Arm are asked about. JMH runs with the body inlined and the arms of a comparison in one run. A ratio under 1.3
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
- **Changes** go through pull requests on branches. The exceptions are the founding commit and the
  two commits of `dev/release.sh`. Every part is under 1000 changed lines.
- **Releases** are owner-run, from a tag, to Maven Central as `io.github.vecbricks:vechrono`.
  0.1.x supports JDK 25 only, since the Vector API is incubating.

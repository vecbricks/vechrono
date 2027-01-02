# Changelog

All notable changes to vechrono are listed here, newest first, in the form of [Keep a
Changelog](https://keepachangelog.com/en/1.1.0/). vechrono is at 0.x: a minor version may break the
API and a patch may not (`AGENTS.md`, "Releases"). A pull request that changes what a user sees
adds its line under `Unreleased`; a change to tests, docs or the build alone does not. A line for a
breaking change starts with `**Breaking:**` and says what a client must do. The contract of every
version is the same: each valid row of each method equals the result of the `java.time` method of
the same name on that row's value, with the running JVM's rules, to the nanosecond, and a call
throws what `java.time` throws when any valid row would (`PLAN.md`, "The contract"). The base
level is exact inside the domain of the steps or the table it was given; outside it a
lane's value is unspecified, and nothing is checked or thrown.

## [Unreleased]

### Added

- `VChrono.plusDays`, `plusMonths` and `plusYears`, a local time plus an amount for all lanes or one
  for each, and their forms in microseconds, such as `plusDaysMicros`, and in one long of
  nanoseconds, such as `plusDaysNanos`. A day that the new month does not have becomes its last.
- `VChrono.daysUntil` and `monthsUntil`, what `LocalDateTime.until` gives for `DAYS` and `MONTHS`,
  with their forms for microseconds and for one long of nanoseconds, and `secondsUntil` and
  `microsUntil` for values of two words.
- `LocalDateVector`, an array of `LocalDate`s held as epoch days: `of(year, month, dayOfMonth)`,
  `ofEpochDay`, `toEpochDay`, `atStartOfDay`, `getYear`, `getMonthValue`, `getDayOfMonth`,
  `getDayOfYear`, `lengthOfMonth` and `get(TemporalField)`, and `wrap`, `length`, `epochDayArray`
  and `validArray`. Days held as ints, as Spark and Arrow hold them, go in by `ofEpochDay(int[])`
  and come out by `toEpochDayInt`. It has `plusDays`, `plusWeeks`, `plusMonths`, `plusYears` and the
  same with `minus`, with one amount or one for each row, and `until(end, unit)`, for each
  `ChronoUnit` that `LocalDate.until` takes.
- `LocalDateTimeVector.of(year, month, dayOfMonth, hour, minute, second, nanoOfSecond)`, over seven
  arrays, and `toLocalDate`.
- `LocalDateTimeVector.plusDays`, `plusWeeks`, `plusMonths`, `plusYears` and the same with `minus`,
  with one amount or one for each row.
- `LocalDateTimeVector.until(end, unit)`, for each `ChronoUnit` that `LocalDateTime.until` takes.

### Changed

- `VChrono.getHourMicros`, `getMinuteMicros`, `getSecondMicros` and `epochDayMicros`, and the same
  clock fields of one long of nanoseconds, compute each field in fewer steps. On an EPYC 7763 with
  128-bit vectors the hour, the minute and the second of a count of microseconds take a fifth to a
  quarter of the time they did, and the day about half. The results are the same.

## [0.3.0] - 2026-12-31

No new public method: this version is faster and allocates less. A client of 0.2.0 changes only the
version.

### Changed

- `LocalDateTimeVector.atZone`, `ZonedDateTimeVector.ofLocal`, `truncatedTo` and the two overlap
  methods of `ZonedDateTimeVector` use a table over more than 8 changes of the offset, for the local
  times from 1900 on and before 2100. They searched for each row. The results are the same. A zone
  keeps about 190 kB more from the first such call.
- `InstantVector.plusNanos` with a delta for each row, and `truncatedTo` of the types over arrays,
  choose their loops by the CPU. On an EPYC 7763 `plusNanos` takes about half the time it did, with
  128-bit and 256-bit vectors, and `truncatedTo` an hour or more about two thirds. On a Neoverse N2
  `plusNanos` takes about 0.7 of it. The results are the same.

### Fixed

- A call over an array with a bitmap no longer allocates. With 128-bit vectors it did so in about
  one JVM start of a hundred. The results were right.

## [0.2.0] - 2026-12-28

### Added

- `InstantVector.ofEpochMilli`, `ofEpochMicros`, `toEpochMilli` and `toEpochMicros`.
- `VChrono.splitMillis`, `splitMicros` and their `Nano` forms: a count of milliseconds or
  microseconds since the epoch as seconds and a nanosecond; `joinMillis` and `joinMicros`, the
  way back.
- `LocalDateTimeVector.getHour`, `getMinute` and `getSecond`, and `VChrono`'s forms of them on one
  vector in seconds, microseconds (`getHourMicros`) and one long of nanoseconds (`getHourNanos`).
- `VChrono.epochDay` and `getYear` on one vector, for every day of `LocalDateTime`,
  with the same two other forms (`getYearMicros`, `getYearNanos`).
- `VChrono.getMonthValue`, `getDayOfMonth` and `getDayOfYear`, likewise.
- `LocalDateTimeVector.getYear`, `getMonthValue`, `getDayOfMonth` and `getDayOfYear`.
- `VChrono.dayOfWeek`, `quarterOfYear`, `weekOfWeekBasedYear` and `weekBasedYear` on one vector, in
  the same three shapes.
- `LocalDateTimeVector.get(TemporalField)`.
- The same getters and `get(TemporalField)` on `ZonedDateTimeVector`, so that
  `instants.atZone(zone).getHour()` gives the hours of a zone.
- `VChrono.truncatedTo`, for a unit from nanoseconds to days, with `truncatedToNano` for the
  nanosecond of the second, and the arms of microseconds (`truncatedToMicros`,
  `truncatedToMicrosNano`) and of one long of nanoseconds (`truncatedToNanos`).
- `truncatedTo` of `InstantVector`, `LocalDateTimeVector` and `ZonedDateTimeVector`.

### Changed

- `LocalDateTimeVector.ofInstant` and `InstantVector.atZone` answer the rows from 1900 to 2100 of an
  array that also holds dates outside those years by the steps or the table, and search for the
  others alone. An array of 32 rows or more is done this way, and is faster. The results are the
  same.

## [0.1.0] - 2026-12-27

### Added

- `Resolve`, the four rules that turn a local time in a gap or an overlap into an instant.
- `ZoneData`, one set of zone rules laid out for vector code: the changes of its offset in
  seconds, and the numbers a loop over lanes needs to turn an instant into a local time, or a
  local time into an instant under one of the four rules. `ZoneData.build` makes one. `served` says
  whether it may be used and `fixed` whether the zone has one offset for ever. `check` gives a
  `ZoneData.Check`, what the build compared with `java.time`: `stored`, `ruleChanges`, `gaps`,
  `overlaps`, `closestWindowsSeconds`, `compared` and `failure`. The changes are read with `size`,
  `offsetSecondsAt`, `changes`, `localChanges`, `changesAt` and `changeOffsets`, and the numbers of
  a loop with `toLocalArgs` and `toInstantArgs`. `bytes` is the size of the entry in memory.
- `Zones`, which keeps one `ZoneData` for each distinct set of rules a JVM asks for: `Zones.of`
  gives it, and `Zones.cached` is their number.
- `VChrono.toLocal`, the local time of each instant of a vector, and `ZoneSteps`, the few numbers it
  needs for a range of instants. `toLocalMicros` is the same for microseconds. `ZoneSteps.of` and
  `ZoneSteps.ofMicros` make the steps, whose `count`, `unit`, `least` and `greatest` can be read;
  `ZoneSteps.Unit` names the units.
- `VChrono.toInstant`, the instant of each local time of a vector, and `LocalSteps`, the numbers it
  needs. `VChrono.toInstantGapEnd` is the same for the rule `GAP_END`, and `VChrono.insideGap` is
  the lanes whose local time is in a gap. `LocalSteps.of` and `LocalSteps.ofMicros` make the steps,
  whose `rule`, `count`, `unit`, `least` and `greatest` can be read. `VChrono.toInstantMicros` and
  `VChrono.toInstantGapEndMicros` are the same for microseconds.
- `VChrono.toInstantKept`, the same with the offset each value had, which wins in an overlap, and
  `VChrono.toInstantKeptMicros`.
- `ZoneTable`, the offsets of a zone from 1900 to 2100, and `VChrono.toLocal` over it, for a batch
  that holds more changes than `ZoneSteps` does. `ZoneTable.has` and `ZoneTable.hasMicros` say
  whether a zone has a table, `ZoneTable.of` and `ZoneTable.ofMicros` give it, `covers` says
  whether it holds a range, and `unit` is its unit.
- `VChrono.plusNanos` and `plusNanosNano`, the two words of a value plus a delta, and their forms in
  microseconds, `plusNanosMicros` and `plusNanosMicrosNano`.
- `LocalDateTimeVector`, an array of local times with `ofEpochSecond`, `ofInstant`,
  `toEpochSecond` and `getNano` of `LocalDateTime`.
- `InstantVector`, an array of instants with `ofEpochSecond`, `plusSeconds`, `plusNanos`,
  `getEpochSecond` and `getNano` of `Instant`, its exceptions, and a bitmap of the rows that are
  valid.
- `ZonedDateTimeVector`, an array of date-times in one zone with `getZone`, `getOffset`, `getNano`,
  `toEpochSecond`, `toInstant` and `toLocalDateTime` of `ZonedDateTime`. `InstantVector.atZone` and
  `LocalDateTimeVector.atZone` make one.
- `length`, `secondArray`, `nanoArray` and `validArray` of `InstantVector`, `LocalDateTimeVector`
  and `ZonedDateTimeVector`, which give out the arrays themselves, and `offsetArray` of
  `ZonedDateTimeVector`. `InstantVector.wrap` and `LocalDateTimeVector.wrap` make an object over
  the caller's arrays with no copy.
- `ZonedDateTimeVector.ofLocal`, local times in a zone, where a row in an overlap takes the offset
  it prefers.
- `ZonedDateTimeVector.withEarlierOffsetAtOverlap` and `withLaterOffsetAtOverlap`, which give each
  date-time in an overlap the earlier or the later of its two offsets.
- `VChrono.splitNanos` and `splitNanosNano`, the seconds and the nanosecond of a count of
  nanoseconds.
- The same for values of one long of nanoseconds: `VChrono.toLocalNanos`, `toInstantNanos`,
  `toInstantGapEndNanos` and `toInstantKeptNanos`, the sum `plusNanosOneLong`, `ZoneSteps.ofNanos`
  and `LocalSteps.ofNanos`.
- `ZoneTable.ofNanos` and `ZoneTable.hasNanos`, and `VChrono.toLocalNanos` over such a table, for
  values of one long of nanoseconds.

[0.3.0]: https://github.com/vecbricks/vechrono/releases/tag/v0.3.0
[0.2.0]: https://github.com/vecbricks/vechrono/releases/tag/v0.2.0
[0.1.0]: https://github.com/vecbricks/vechrono/releases/tag/v0.1.0

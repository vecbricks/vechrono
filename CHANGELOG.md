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

- `Resolve`, the four rules that turn a local time in a gap or an overlap into an instant.
- `ZoneData`, one set of zone rules laid out for vector code: the changes of its offset in
  seconds, and the numbers a loop over lanes needs to turn an instant into a local time, or a
  local time into an instant under one of the three rules.
- `Zones`, which keeps one `ZoneData` for each distinct set of rules a JVM asks for.
- `VChrono.toLocal`, the local time of each instant of a vector, and `ZoneSteps`, the few numbers it
  needs for a range of instants. `toLocalMicros` is the same for microseconds.
- `VChrono.toInstant`, the instant of each local time of a vector, and `LocalSteps`, the numbers it
  needs. `VChrono.toInstantGapEnd` is the same for the rule `GAP_END`, and `VChrono.insideGap` is
  the lanes whose local time is in a gap.
- `VChrono.toInstantKept`, the same with the offset each value had, which wins in an overlap.
- `ZoneTable`, the offsets of a zone from 1900 to 2100, and `VChrono.toLocal` over it, for a batch
  that holds more changes than `ZoneSteps` does.
- `VChrono.plusNanos` and `plusNanosNano`, the two words of a value plus a delta, and their forms in
  microseconds.
- `LocalDateTimeVector`, an array of local times with `ofEpochSecond`, `ofInstant`,
  `toEpochSecond` and `getNano` of `LocalDateTime`.
- `InstantVector`, an array of instants with `ofEpochSecond`, `plusSeconds`, `plusNanos` and the
  getters of `Instant`, its exceptions, and a bitmap of the rows that are valid.
- `ZonedDateTimeVector`, an array of date-times in one zone with the getters of `ZonedDateTime`,
  `toInstant` and `toLocalDateTime`. `InstantVector.atZone` and `LocalDateTimeVector.atZone`
  make one.
- `ZonedDateTimeVector.ofLocal`, local times in a zone, where a row in an overlap takes the offset
  it prefers.
- `ZonedDateTimeVector.withEarlierOffsetAtOverlap` and `withLaterOffsetAtOverlap`, which give each
  date-time in an overlap the earlier or the later of its two offsets.
- `VChrono.splitNanos` and `splitNanosNano`, the seconds and the nanosecond of a count of
  nanoseconds.
- The same for values of one long of nanoseconds: the conversions of `VChrono` whose names end in
  `Nanos`, the sum `plusNanosOneLong`, `ZoneSteps.ofNanos` and `LocalSteps.ofNanos`.
- `ZoneTable.ofNanos` and `VChrono.toLocalNanos` over it, for values of one long of nanoseconds.

# Tests ported from threetenbp

The files here are ported from the tests of
[threetenbp](https://github.com/ThreeTen/threetenbp), at commit
`01754f00b5edd3f8a9fe2c7c71477a91ec223852`, and stay under its licence (`LICENSE.txt`, BSD
3-clause). `PLAN.md`, "Testing", has the rules for a port.

A ported test keeps its name and its expected values. Its `@DisplayName` is ours. `PortedCases`
holds each value to `java.time` first, and then gives every case to each form of the method: by
steps, by table and scalar, in the three shapes, at each width, in each lane, live and not live.
`PortedSums` does so for the sums of seconds and nanoseconds. `PortedRows` only brings each case to
every row of the types over arrays. The calendar fields of `VChrono` and the calendar sums run their
cases in the tests themselves.

## What the tests of `ZoneRules` become

| There | Here |
|---|---|
| `getOffset(Instant)` | `toLocal` |
| `getOffset(LocalDateTime)`, with one valid offset | `toInstant` under each rule, whatever offset is kept |
| the same in a gap | `toInstant`, `insideGap`, and `toInstantGapEnd` gives the instant of the change |
| the same in an overlap | `toInstant`; `KEPT` takes each valid offset and no other |

## What the tests of `Instant` become

`plus(Duration)`, `plus(long, TemporalUnit)`, `plusSeconds`, `plusMillis` and `plusNanos` are all
sums with a delta of two words, so their cases run through `plusNanos` and `plusNanosNano`. The
finer shapes take the cases that a long of theirs holds, and each test names how many.

`InstantVector` has `ofEpochSecond`, `plusSeconds`, `plusNanos`, `ofEpochMilli` and `toEpochMilli`
themselves, so the cases of `factory_seconds_*`, of the two sums, of `factory_millis_long` and of
`test_toEpochMilli*`, with the ones that expect an exception, run through it, in
`PortedInstantVectorTest`, as does `test_truncatedTo`.

## What the tests of `LocalDateTime` and `ZonedDateTime` become

- `ofInstant` and `ofEpochSecond` become `toLocal`; `atZone`, `toInstant` and `toEpochSecond`
  become `toInstant`.
- `LocalDateTimeVector` has `ofInstant`, `ofEpochSecond`, `toEpochSecond`, `atZone`, `getHour`,
  `getMinute`, `getSecond`, `getNano`, `getYear`, `getMonthValue`, `getDayOfMonth` and
  `getDayOfYear` and `get` themselves, so their cases, with the ones
  that expect an exception, run through it too, in `PortedLocalDateTimeVectorTest`.
- `LocalDateVector` has `of`, `ofEpochDay`, `getYear`, `getMonthValue`, `getDayOfMonth`,
  `getDayOfYear`, `get` and `lengthOfMonth` themselves, so the cases of `TestLocalDate` for them
  run through it, in `PortedLocalDateVectorTest`. `test_toEpochDay` makes its dates by `of`.
  `test_getDayOfWeek` reads the day through `get`, and `test_get` the month through
  `getMonthValue`. `atStartOfDay(ZoneId)` is its `atStartOfDay` and then `atZone`, which give the
  same where no gap starts before midnight and ends after it.
- `LocalDateVector` has `plusDays`, `plusWeeks`, `plusMonths`, `plusYears` and the same with `minus`
  themselves. Each case runs through the call with one amount and through the one with an amount for
  each row, in `PortedLocalDateSumsTest`. It has `until` too, in `PortedDateUntilTest`.
- `ZonedDateTime.ofInstant` is `InstantVector.atZone`, and `ZonedDateTime.of` is
  `LocalDateTimeVector.atZone`. Both make a `ZonedDateTimeVector`, which has `getNano`,
  `toEpochSecond`, `toInstant` and `toLocalDateTime` themselves. Their cases, with the ones that
  expect an exception, run through these types in `PortedZonedDateTimeVectorTest`.
- `PortedRows` brings a case to each lane of a whole vector of the types over arrays, and to each
  row after it. A case in a zone comes with rows on both sides of the changes next to it, since a
  call whose rows are all one value takes no step. `java.time` alone says what those rows give. A
  loop of the source is one call, whose rows are the steps of the loop.
- `LocalDateTimeVector` has `plusYears`, `plusMonths`, `plusWeeks`, `plusDays` and the same with
  `minus` themselves. `VChrono` has no `plusWeeks` and no `minus`, so there a week is 7 days and the
  amount of a `minus` is negated. The cases run through both in `PortedLocalDateTimeSumsTest`, but
  the ones that expect an exception and the four `test_*_symmetry` through `LocalDateTimeVector`
  alone.
- `LocalDateTimeVector` has `until` itself, and its cases run through it in `PortedUntilTest`, a call
  for each unit.
- A `ZonedDateTime` is a local time with an offset kept, so each test that ends in one becomes a
  case of `toInstantKept`: `ofStrict` with a valid offset, `with*OffsetAtOverlap`,
  `withZoneSameLocal` and `with(TemporalAdjuster)`, whose adjusted local time is the input.
- `ZonedDateTimeVector` has `ofLocal`, so the cases of `of(LocalDateTime, ZoneId)`, of `ofStrict`
  with a valid offset, of `withZoneSameLocal` and of `with(TemporalAdjuster)` run through it too,
  in `PortedOfLocalTest`.
- `test_parseWithZoneAndOffsetToInstant` parses a text with an offset and a zone. The library
  parses nothing, so the local time and the offset go to `toInstantKept` and to `ofLocal`, and the
  instant is the one that the source expects.
- `ZonedDateTimeVector` has `withEarlierOffsetAtOverlap` and `withLaterOffsetAtOverlap` themselves,
  so their six tests run through it too.
- A sum of a duration or of a clock unit on a `ZonedDateTime` is three steps: to the instant,
  `plusNanos`, and back.

## What is left out

Every test of a file is either ported under its name or listed here.

From `TestStandardZoneRules`:

- The library has no such method: `test_EtcGmt_nextTransition`, `test_EtcGmt_previousTransition`,
  `test_Kathmandu_nextTransition_historic`, `test_Kathmandu_nextTransition_noRules`,
  `test_London_nextTransition_historic`, `test_London_nextTransition_lastYear`,
  `test_London_nextTransition_rulesBased`, `test_London_previousTransition_historic`,
  `test_London_previousTransition_rulesBased`, `test_London_getTransitions`,
  `test_London_getTransitionRules`, `test_London_getStandardOffset`,
  `test_NewYork_getStandardOffset`, `test_Paris_getStandardOffset`, `test_Dublin_dst`. Of
  `test_Dublin_getStandardOffset`, only the wall offsets are ported.
- They test the object and no conversion: `test_London`, `test_Dublin`, `test_Paris`,
  `test_NewYork` (`isFixedOffset`), `test_equals`, `test_equals_null`, `test_equals_notZoneRules`,
  `test_toString`, `test_serialization_loaded`, `test_getTransitions_immutable`,
  `test_getTransitionRules_immutable`.
- `java.time` answers otherwise: `test_rulesWithoutTransitions`. For yearly rules with no stored
  change before them it gives the base offset, `Z`, and threetenbp the offset of the rules,
  `+01:00`. The library follows `java.time`, and `ZoneFixtures.rulesOnly` has tests of its own.

From `TestFixedZoneRules`:

- Ported in `test_getOffset_LocalDateTime`: `test_getValidOffsets_LDT`,
  `test_getTransition_LDT`, `test_isValidOffset_LDT_ZO`.
- The library has no such method: `test_getStandardOffset_Instant`,
  `test_getDaylightSavings_Instant`, `test_isDaylightSavings_Instant`,
  `test_nextTransition_Instant`, `test_previousTransition_Instant`, `test_getTransitions`,
  `test_getTransitionRules`.
- They test the object, or a null argument, which no lane holds: `test_data_nullInput`,
  `test_equalsHashCode`, `test_serialization`, `test_getTransitions_immutable`,
  `test_getTransitionRules_immutable`.

From `TestInstant`:

- Ported in `plusMillis_long_max`: `plusMillis_long_min`.
- They expect an exception, and `InstantVector` has no such method: `plus_Duration_overflow*`,
  `plus_longTemporalUnit_overflow*`, `plusMillis_long_overflow*`.
- The library has no such method: `minus*`, `now*`, `factory_parse*`, `test_get_*`,
  `test_getLong_*`, `test_query*`, `test_parse*`, and the comparisons (`test_comparisons`,
  `test_compareTo_*`, `test_isBefore_*`, `test_isAfter_*`, `compareToNonInstant`).
- They test the object: `constant_*`, `test_equals*`, `test_hashCode`, `test_toString`,
  `test_serialization*`.

From `TestLocalDateTime`:

- It tests a null argument, which no lane holds: `test_plus_adjuster_null`.
- They expect an exception, and the forms have a domain instead: `factory_ofInstant_instantToo*`,
  `factory_ofInstant_null*` and `test_atZone_nullTimeZone` are ported for `LocalDateTimeVector`
  alone.
- `test_get_times` is ported for `LocalDateTimeVector`, whose `getHour`, `getMinute`, `getSecond` and
  `getNano` it checks.
- `test_get_DateTimeField` (there through `getLong`) and `test_getDayOfWeek` are ported for
  `LocalDateTimeVector.get`.
- `factory_of_7ints*` are ported for `LocalDateTimeVector`, whose `of` takes the seven fields alone.
- `test_get_dates` and `test_getDOY` are ported in
  `PortedLocalDateTimeTest`, through `VChrono`, and in `PortedLocalDateTimeVectorTest`.
- The library has no such method: the fields and the other factories (`factory_of_*`, the other `test_get*`,
  `test_with*`, `test_from_*`, `test_query*`), a period or a larger unit (`test_plus_Period_*`,
  `test_plus_longPeriodUnit_*`, `test_minus_Period_*`, `test_minus_longPeriodUnit_*`), the other
  sums of a duration or a clock unit (`test_minus_adjuster`, `test_minus_adjuster_null`,
  `test_plusHours_*`, `test_plusMinutes_*`, `test_minusHours_*`, `test_minusMinutes_*`,
  `test_minusSeconds_*`, `test_minusNanos_*`), `now*`, text (`test_parse*`, `factory_parse_*`,
  `test_format_*`, `test_toString`) and comparisons (`test_comparisons`, `test_compareTo_*`,
  `test_isBefore*`, `test_isAfter*`, `compareToNon*`).
- They test the object: `test_equals*`, `test_hashCode`, `test_immutable`, `test_serialization*`.

From `TestLocalDate`:

- The library has no such method: `now*`, the other factories (`factory_of_intsMonth*`,
  `factory_ofYearDay_*`, `test_factory_CalendricalObject*`), `test_getLong_*`, `test_query*`,
  `test_isLeapYear`, `test_lengthOfYear`, `test_with*`, `test_atTime_*`, text
  (`factory_parse_*`, `test_toString`, `test_format_*`) and comparisons (`test_comparisons`,
  `test_compareTo_*`, `test_isBefore*`, `test_isAfter*`, `compareToNon*`).
- The library has no sum of a period or of a unit: `test_plus_Period_*`,
  `test_plus_longPeriodUnit_*`, `test_minus_Period_*` and `test_minus_longPeriodUnit_*`.
- It asks a field of the test's own: `test_get_TemporalField_invalidField`. `CalendarGetTest` has
  such fields.
- It expects an exception, and `atStartOfDay` takes no zone: `test_atStartOfDay_nullTimeZone`.
- They test the object: `test_equals*`, `test_hashCode`, `test_immutable`, `test_serialization`.

From `TestZonedDateTime`, besides the same kinds of test as from `TestLocalDateTime`:

- Ported in `test_plusSeconds`, whose rows they share: `test_plus_adjuster_Period_hours`,
  `test_plus_adjuster_Duration_hours`, `test_plus_longUnit_hours`, `test_plus_longUnit_minutes`,
  `test_plus_longUnit_seconds`, `test_plus_longUnit_nanos`, `test_plusHours`,
  `test_plusMinutes`, `test_plusNanos`.
- Ported in the test of the same data: `test_withLaterOffsetAtOverlap_atOverlap_noChange`, and for
  the forms `test_toEpochSecond_UTC`, `test_toEpochSecond_P0100` and `test_toEpochSecond_M0100`,
  which `PortedZonedDateTimeVectorTest` has under their names.
- `test_get`, `test_get_DateTimeField` and `test_get_DateTimeField_long` are ported for
  `ZonedDateTimeVector`, in `PortedZonedDateTimeVectorTest`. Of `test_get`, `getMonth`,
  `getDayOfWeek`, `toLocalDate`, `toLocalTime` and `toString` are not: the first two are read
  through `get`, and `ZonedDateTimeVector` has no date, time or text of its own.
- Their case is among the others here, at a fixed offset or away from a change:
  `test_withZoneLocked`, `test_with_WithAdjuster_Year`,
  `test_plusMinutes_minutes`, `test_plusSeconds_seconds`, `test_plusNanos_nanos`.
- They expect an exception, and the forms have a domain instead: `factory_ofInstant_maxInstant*`,
  `factory_ofInstant_tooBig`, `factory_ofInstant_tooLow`, `factory_ofInstant_Instant_nullZone` and
  `factory_of_LocalDateTime_nullZone` are ported for the types over arrays alone.
- They expect an exception, and the types over arrays have no such method:
  `factory_ofStrict_LDT_ZI_ZO_*`, `test_withZoneSameInstant_null`,
  `test_with_WithAdjuster_null`, `test_plus_longUnit_null`.
- The null is the object whose `atZone` would be called: `factory_ofInstant_Instant_nullInstant`,
  `factory_of_LocalDateTime_nullDateTime`.
- The library has no such method: `factory_from_*`, a period (`test_plus_adjuster`,
  `test_plus_adjuster_Period_days`, `test_plus_adjuster_Period_zero`), and every `test_minus*` of a
  clock unit or an amount of time.
- `ZonedDateTimeVector` has no such method, and the sum on its local time and then `toInstantKept`
  is not ported: `test_plusYears*`, `test_plusMonths*`, `test_plusWeeks*`, `test_plusDays`, and
  `test_minus*` of these units.

From `TestZoneId`:

- Ported in `PortedStandardZoneRulesTest`, whose tests of the same names have the same dates and
  offsets: `test_London_getOffset*`, `test_Paris_getOffset*`, `test_NewYork_getOffset*`. Each
  `*_getOffsetInfo_toDST` has also a local time half an hour inside the gap, and each
  `*_getOffsetInfo_fromDST` one half an hour inside the overlap. `PortedZoneIdTest` has these for
  the forms and for `LocalDateTimeVector.atZone`, but for the overlap of Paris, which
  `PortedZonedDateTimeTest` has for the forms.
- They test how a `ZoneId` is found or made, which the library leaves to `java.time`:
  `test_constant_*`, `test_systemDefault*`, `test_of_string_*`, `test_factory_CalendricalObject*`.
- They test the object: `test_London`, `test_Paris`, `test_NewYork`, `test_get_Tzdb*`,
  `test_equals*`, `test_toString`, `test_immutable`, `test_serialization*`.

Whole files of the package `zone`: `TestZoneOffsetTransition` and `TestZoneOffsetTransitionRule`
test classes that the library reads and does not mirror, `TestZoneRulesProvider` tests how rules are
found, and `TestZoneRulesBuilder` and `TestTzdbZoneRulesCompiler` test classes that `java.time`
does not make public.

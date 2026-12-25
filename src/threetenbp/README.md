# Tests ported from threetenbp

The files here are ported from the tests of
[threetenbp](https://github.com/ThreeTen/threetenbp), at commit
`01754f00b5edd3f8a9fe2c7c71477a91ec223852`, and stay under its licence (`LICENSE.txt`, BSD
3-clause). `PLAN.md`, "Testing", has the rules for a port.

A ported test keeps its name and its expected values. `PortedCases` holds each value to `java.time`
first, and then gives every case to each form of the method: by steps, by table and scalar, in the
three shapes, at each width, in each lane, live and not live.

## What the tests of `ZoneRules` become

| There | Here |
|---|---|
| `getOffset(Instant)` | `toLocal` |
| `getOffset(LocalDateTime)`, with one valid offset | `toInstant` under each rule, whatever offset is kept |
| the same in a gap | `toInstant`, `insideGap`, and `GAP_END` gives the instant of the change |
| the same in an overlap | `toInstant`; `KEPT` takes each valid offset and no other |

## What the tests of `Instant` become

`plus(Duration)`, `plus(long, TemporalUnit)`, `plusSeconds`, `plusMillis` and `plusNanos` are all
sums with a delta of two words, so their cases run through `plusNanos` and `plusNanosNano`. The
finer shapes take the cases that a long of theirs holds, and each test names how many.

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
- They expect an exception, and the forms have a domain instead: every `plus*_overflow*`.
- The library has no such method: `minus*`, `test_truncatedTo`, `test_toEpochMilli*`, `now*`,
  `factory_*`, `test_get*`, `test_query*`, `test_parse*`, and the comparisons (`test_comparisons`,
  `test_compareTo_*`, `test_isBefore_*`, `test_isAfter_*`, `compareToNonInstant`).
- They test the object: `constant_*`, `test_equals*`, `test_hashCode`, `test_toString`,
  `test_serialization*`.

Whole files of the package `zone`: `TestZoneOffsetTransition` and `TestZoneOffsetTransitionRule`
test classes that the library reads and does not mirror, `TestZoneRulesProvider` tests how rules are
found, and `TestZoneRulesBuilder` and `TestTzdbZoneRulesCompiler` test classes that `java.time`
does not make public.

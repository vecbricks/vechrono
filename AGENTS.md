# Working in vechrono, for agents and people alike

vechrono holds batch forms of `java.time` on the Java Vector API: each live lane equals what
`java.time` returns on the running JVM, to the nanosecond. `PLAN.md` is the plan and the rules;
read it before changing anything. The full plan, with every part's sheet, is Varka's row 679
(`sql/varka/plans/m9/VARKA-679.md` in `vecbricks/varka`).

## The rules that matter most

- **Licence.** Never copy or translate a line of OpenJDK's `java.time`, ThreeTen, Joda-Time or
  cctz, and never open those sources, a local copy of the JDK's source included. Read
  `java.time` through its Javadoc and its behaviour alone; call it from tests as the oracle. A
  fact about what `java.time` does is held by a test through the public API, never by a citation
  of its source.
- **The contract.** Each live lane of each function equals the result of the function's
  `java.time` definition on that lane's argument, with the running JVM's rules, to the
  nanosecond, inside the domain of the steps or the table it was given (`PLAN.md`, "The
  contract"). A lane that differs is a bug and a fix, never a breaking change.
- **The time-zone data.** The library ships no zone data: it reads the rules of the JVM it runs
  in. So no committed file holds an expected result (a hard-case file holds inputs only), no test
  asserts a count of the JDK's zones, rules or changes, and every test run, nightly run and
  results file names its JDK build and its tzdb version
  (`ZoneRulesProvider.getVersions("UTC").lastKey()`). A hard-case zone the running JVM does not
  have is skipped and counted; a file with more than a quarter of its lines skipped fails.
- **Nanoseconds first.** A value is two words, microseconds and the nanoseconds within the
  microsecond (0 to 999), both `LongVector`s of one species; each form also has a one-long arm,
  `micros * 1000 + nanos`, over the years 1677 to 2262. Every test of a form compares both words.
- **Not here:** no `java.time` object in a vector loop, no dependency but JUnit and JMH (both
  test scope), no Spark and no Varka class.

## Build and test

- `mvn -B verify` builds and runs the tests; `pom.xml` adds the Vector API module. It needs Java
  25 and Maven 3.9 or later.
- `-Dvechrono.test.jvmArgs=...` passes options to the test JVM: `-XX:MaxVectorSize=32` makes an
  AVX-512 host behave as an AVX2 one, and `=16` runs every case at 128 bits. CI runs four rows:
  x86 as drawn, x86 as AVX2, x86 at 128 bits and Arm at 128 bits.
- **Planted faults.** A fault is one line, `static final boolean X = Faults.is("<name>");`, read
  where the fault goes wrong, so an unplanted fault folds away. Each has a surefire execution
  `fault-<name>` that runs the tests tagged `fault` with `-Dvechrono.fault=<name>`, and a catcher
  that requires one named test case to fail by an assertion. The property and the fault names
  are no part of the API.
- `vfdlibm`'s `SKILLS.md` is the place to read about JMH, C2 and the Vector API (how to tell a
  boxed body from a vector one, which conversions lower at which width). Nothing of it is copied
  here; what a form teaches that is particular to this library is added to a `SKILLS.md` here.

## Measurements, not adjectives

- Any performance claim, in a comment, a document or a pull request, traces to a committed
  results file under `bench/results/`. "Faster" with no file behind it is not written.
- A results file is what the benchmark workflow wrote on GitHub's runners: the host, the commit,
  the run, the JDK build and its tzdb version, the CPU and its flags, the vector flags, the
  kernel, the load at start and end, the JMH options and the command, then JMH's output. The
  laptop's numbers are never quoted.
- A ratio under 1.3 is run again and compared by minimums, and both files are kept.

## Changes

Changes go through pull requests on branches, never straight to `main`; the founding commit and
the owner's release commits are the exceptions. Each form comes in its own pull request, paired
with the Varka pull request that lowers it (`PLAN.md`, "How it grows").

A pull request's title reads `[VECHRONO-<issue number>] <what the change achieves>` when it
belongs to an issue, and `[VECHRONO] <what it achieves>` when it belongs to none: under 80
characters, goal-oriented. Its description follows `.github/PULL_REQUEST_TEMPLATE`, fills all
five sections and explains the mechanism in prose. A change is under 1000 changed lines. Commit
messages and the last section of the description end with `Generated-by: <tool> (<model and
version>)` when AI tooling was used; no `Co-Authored-By`. Dependabot's pull requests keep its own
title after the `[VECHRONO] ` tag and its own body, and add no changelog line.

## Releases

vechrono is released to Maven Central as `io.github.vecbricks:vechrono`, the way vfdlibm and
jegg are. `CHANGELOG.md` is kept in the form of Keep a Changelog: a pull request that changes
what a client sees adds one line under `Unreleased`, in Added, Changed or Fixed.

- **While the version is 0.x,** a minor may break the public API and a patch may not. Adding a
  form is a patch. Changing which arm a form takes is a patch, since every arm gives the same
  lanes. 0.1.x supports JDK 25 only.
- **0.1.0** holds the first scope of `PLAN.md` and is cut when its parts have merged, the last
  night is green and the first benchmark results are committed.
- **The release is owner-run, from a tag,** on his machine with his key. No workflow publishes
  and the repository holds no secret.
- **Varka pins a released version and never a snapshot.**

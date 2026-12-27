# Working in vechrono, for agents and people alike

**To use vechrono in another project, read `docs/USING.md` instead.** This page is for changing it.

vechrono is `java.time`'s API over the Java Vector API: the same names and the same meaning,
value by value, so scalar code ports line for line, and each valid row equals what `java.time`
returns on the running JVM, to the nanosecond. `PLAN.md` is the plan and the rules;
read it before changing anything. The full plan, with every part's sheet, is Varka's row 679
(`sql/varka/plans/m9/VARKA-679.md` in `vecbricks/varka`).

## The rules that matter most

- **Licence.** Never copy or translate a line of OpenJDK's `java.time`, ThreeTen, Joda-Time or
  cctz, and never open those sources, a local copy of the JDK's source included. Read
  `java.time` through its Javadoc and its behaviour alone; call it from tests as the oracle. A
  fact about what `java.time` does is held by a test through the public API, never by a citation
  of its source. The one exception is the test files of ThreeTen's `threetenbp` (BSD 3-clause):
  they may be ported, with their notice (`PLAN.md`, "The rules"). The JDK's tests may not.
- **Two levels.** The base level (`VChrono`) takes one vector and checks nothing; the upper level
  (`InstantVector` and its like) takes whole arrays, with `java.time`'s names and exceptions. All
  arithmetic on lanes is in the base level (`PLAN.md`, "The API's two levels").
- **The contract.** Each valid row of each method of the upper level equals the result of the
  `java.time` method of the same name on that row's value, with the running JVM's rules, to the
  nanosecond, and a call throws what `java.time` throws when any valid row would (`PLAN.md`,
  "The contract"). The base level holds the same inside the domain it was given. A lane that
  differs is a bug and a fix, never a breaking change.
- **`java.time`'s names.** A method of the API takes the name, the argument order and the
  meaning of the `java.time` method it mirrors; a new form does too. A name with no `java.time`
  counterpart belongs to the base level, but for the few that `PLAN.md` lists.
- **The time-zone data.** The library ships no zone data: it reads the rules of the JVM it runs
  in. So no committed file holds an expected result (a hard-case file holds inputs only; the
  ported tests are the exception, `PLAN.md`, "Testing"), no test
  asserts a count of the JDK's zones, rules or changes, and every test run, nightly run and
  results file names its JDK build and its tzdb version
  (`ZoneRulesProvider.getVersions("UTC").lastKey()`). A hard-case zone the running JVM does not
  have is skipped and counted; a file with more than a quarter of its lines skipped fails.
- **The value is `java.time`'s:** the seconds since the epoch and the nanosecond of the second,
  `LongVector`s of one species in the base level and arrays in the upper one, over `java.time`'s
  whole range. Each form also has a micros arm (Spark's microseconds and the nanoseconds within
  them) and a one-long arm (nanoseconds, the years 1677 to 2262), each equal to the contract
  through its conversion. Every test of a form compares both words.
- **Not here:** no `java.time` object in a vector loop, no dependency but JUnit and JMH (both
  test scope), no Spark and no Varka class.

## Build and test

- `mvn -B verify` builds and runs the tests; `pom.xml` adds the Vector API module. It needs Java
  25 and Maven 3.9 or later.
- `-Dvechrono.test.jvmArgs=...` passes options to the test JVM: `-XX:MaxVectorSize=32` makes an
  AVX-512 host behave as an AVX2 one, and `=16` runs every case at 128 bits. CI runs four rows:
  x86 as drawn, x86 as AVX2, x86 at 128 bits and Arm at 128 bits.
- **Test names.** Every test has a `@DisplayName` that no other test of its class has: a sentence of
  what holds, in simple words, of at most about 90 characters, lower case at the start unless it
  starts with a name of code, with no final dot, that claims no more than the test checks.
- **Planted faults.** A fault is one line, `static final boolean X = Faults.is("<name>");`, read
  where the fault goes wrong, so an unplanted fault folds away. Each has a surefire execution
  `fault-<name>` that runs the tests tagged `fault` with `-Dvechrono.fault=<name>`, and a catcher
  that requires one named test case to fail by an assertion. The property and the fault names
  are no part of the API.
- **Mutants.** `dev/mutants.sh` changes the scalar code one step at a time, with PIT, and lists the
  changes that no test notices. Run it for the classes a change touches: on GitHub, by a dispatch
  of `mutants.yml` on the pull request's branch, and link the run there. A survivor gets a test,
  or, if no input can show it, a reason in `dev/mutants.txt`. Look for the input first: five of the
  first reasons written there were wrong, and each time the input was a zone nobody had made up.
- **The night.** `nightly.yml` runs `Sweep` over every form in the four settings of CI's rows, on
  every second around every change of every zone, in three shards a setting (the Javadoc of `Sweep`
  has the command for one form by hand). It also runs `Fuzz` for a fixed time with a new seed: every
  form on random ranges, values, masks and kept offsets, half of them of zones made up at random,
  and every method of the types over arrays on random lengths, bitmaps and results. A mismatch's
  line starts with the options that replay it; one of the types over arrays (`--part arrays`) also
  needs the `-XX` options of the first line of its file. A failure opens an issue labelled
  `nightly-failure` that counts the mismatches and shows the first ones. Each line names the form,
  the zone and the input: add the input to that form's test before fixing the form.
- `vfdlibm`'s `SKILLS.md` is the place to read about JMH, C2 and the Vector API (how to tell a
  boxed body from a vector one, which conversions lower at which width). Nothing of it is copied
  here; what a form teaches that is particular to this library is added to a `SKILLS.md` here.

- `dev/jar-check.sh` checks the jars as a consumer has them, after `mvn -B -Prelease
  -Dgpg.skip=true -DskipTests package`. A new public class or
  method goes into the list in its consumer.
- `dev/alloc-starts.sh <starts> [JVM options]` counts the JVM starts in which a test tagged `alone`
  fails. Run it when a change touches a loop or a form: what C2 inlines depends on which method it
  compiles first, so a loop may allocate in one start of a hundred. The night runs it at the three
  x86 settings.
- `dev/widths.sh` runs `verify` in the settings of CI's three x86 rows at once.

## Reviewed before it opens

- **Every pull request has a `/code-review high` before it opens**, however small, and so do the
  fixes of an open one. Name the clone, the branch and the branch below it in the stack: run bare,
  the review takes another directory's checkout and finds nothing. Another reader, or a review at
  another level, adds to it and does not replace it: of the first nineteen pull requests, fifteen
  had only such a reader and two had none, and the high review then found three defects in them.
- One round of fixes follows, then `dev/pr.sh reviewed high <base> '<findings>'` on the head it
  made, and `dev/pr.sh open <base> '<title>' <body file>`. The script refuses a branch with a
  commit no review read, a base that moved on, and a title, a description or a size out of the
  rules below. `dev/pr.sh push` updates an open pull request under the same rule. Do not push by hand.
- Beside what the review reads in the diff, look at the oracle (does it reach every branch of the
  form?), at the planted fault (is it caught by an assertion, and for its own reason?), and at a
  refused or empty input of each public method, the scalar forms included.
- A pull request is called ready only when its checks are green and its last commit is reviewed.

## Measurements, not adjectives

- Any performance claim, in a comment, a document or a pull request, traces to a committed
  results file under `bench/results/`. "Faster" with no file behind it is not written.
- A results file is what the benchmark workflow wrote on GitHub's runners: the host, the commit,
  the run, the JDK build and its tzdb version, the CPU and its flags, the vector flags, the
  kernel, the load at start and end, the JMH options and the command, then JMH's output. The
  laptop's numbers are never quoted.
- `gh workflow run benchmark.yml -f benchmarks=<regex>` makes the run and `bench/record.py save`
  the file, which is named after the CPU. Two files are compared only when they name the same one.
- A ratio under 1.3 is run again and compared by minimums, and both files are kept.

## Changes

Changes go through pull requests on branches, never straight to `main`. The exceptions are the
founding commit and the two commits of `dev/release.sh`, "Release" and "Start", which the owner
pushes. Each form comes in its own pull request, paired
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
- **The release is owner-run, from a tag,** on the owner's machine with their key.
  `docs/RELEASING.md` has every step. `dev/release.sh <version>` commits and tags it;
  `.github/workflows/release.yml` is a dry run, which builds, signs with a key of its own and
  checks, and publishes nothing; `dev/readme-check.sh` runs the README's code. The repository
  holds no secret.
- **Varka pins a released version and never a snapshot.**

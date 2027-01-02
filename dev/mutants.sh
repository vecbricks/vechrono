#!/bin/bash
#
# Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License. You may obtain a copy of the
# License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
# is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
# express or implied. See the License for the specific language governing permissions and
# limitations under the License.
#
# Changes the code one step at a time, and lists the changes that no test notices.
#
#   dev/mutants.sh [<class>...]            the scalar classes to change; the default is every one
#   dev/mutants.sh --vector [<class>...]   the same for the vector code, one token at a time
#   dev/mutants.sh --list                  the runs of one class that make up both, one a line
#
# On GitHub, .github/workflows/mutants.yml makes each of these runs in a job of its own.
#
# PIT makes the changes to the scalar code, and runs on each the tests that reach it. Mutants.java
# then runs every test on each that PIT calls a survivor (it says why), and on each change to the
# vector code. dev/mutants.txt and dev/mutants-vector.txt hold the reason for each change that no
# test can notice. The script fails on a survivor without one, and, for the classes it changed, on a
# reason without a survivor.
#
# PIT and its JUnit plugin come from Maven Central, outside the pom. The JVMs are capped at 128
# bits, where every form still runs. MUTANTS_THREADS is the number of JVMs at a time (default 4);
# with 6 on a laptop of 24 threads, all the classes take 80 minutes.
set -euo pipefail
cd "$(dirname "$0")/.."

PIT=1.30.0
PLUGIN=1.2.3
OUT=target/mutants
SCALAR=(CalendarUntil Form InstantVector LocalDateTimeVector LocalDateVector LocalSteps LocalTable
  Rows SumNanos ToInstant ToLocal TruncatedTo VChrono ZoneData ZoneInstants ZoneOffsets ZoneSteps
  ZoneTable ZonedDateTimeVector Zones)
VECTOR=(CalendarFields CalendarSums CalendarUntil ClockFields DateOf EpochUnits PlusNanos Rows
  SplitNanos SumNanos TableLookup ToInstant ToLocal TruncatedTo VChrono)
PACKAGE=io.github.vecbricks.vechrono
JUNIT=$(sed -n 's|.*<junit.version>\(.*\)</junit.version>.*|\1|p' pom.xml)

if [ "${1:-}" = --list ]; then
  printf '%s\n' "${SCALAR[@]}" "${VECTOR[@]/#/--vector }"
  exit
fi
vector=false
if [ "${1:-}" = --vector ]; then
  vector=true
  shift
  [ $# -gt 0 ] || set -- "${VECTOR[@]}"
fi
[ $# -gt 0 ] || set -- "${SCALAR[@]}"
for class in "$@"; do
  # PIT would change nothing for a class it does not find.
  if [ ! -f "src/main/java/${PACKAGE//.//}/$class.java" ]; then
    echo "no class $class" >&2
    exit 2
  fi
done
rm -rf target/mutants
mkdir -p "$OUT"
mvn -B -q --no-transfer-progress test-compile \
  org.apache.maven.plugins:maven-dependency-plugin:3.9.0:build-classpath \
  -DincludeScope=test "-Dmdep.outputFile=$OUT/classpath"
# A pom of its own resolves PIT, so that nothing of it is in the library's.
cat > "$OUT/pom.xml" <<XML
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>$PACKAGE</groupId><artifactId>mutants</artifactId><version>0</version>
  <dependencies>
    <dependency><groupId>org.pitest</groupId><artifactId>pitest-command-line</artifactId>
      <version>$PIT</version></dependency>
    <dependency><groupId>org.pitest</groupId><artifactId>pitest-junit5-plugin</artifactId>
      <version>$PLUGIN</version></dependency>
    <dependency><groupId>org.junit.platform</groupId>
      <artifactId>junit-platform-launcher</artifactId><version>$JUNIT</version></dependency>
  </dependencies>
</project>
XML
mvn -B -q --no-transfer-progress -f "$OUT/pom.xml" \
  org.apache.maven.plugins:maven-dependency-plugin:3.9.0:build-classpath \
  "-Dmdep.outputFile=$PWD/$OUT/pit"

# A heap of one size: Mutants.java takes a full one for a change that a test noticed.
jvm=(--add-modules jdk.incubator.vector -XX:MaxVectorSize=16 -Xmx2g
  -Djava.util.concurrent.ForkJoinPool.common.parallelism=3)
jars="$(cat "$OUT/pit"):$(cat "$OUT/classpath")"
threads="${MUTANTS_THREADS:-4}"
if $vector; then
  exec java -cp "$jars" dev/Mutants.java "--vector=$(IFS=,; echo "$*")" dev/mutants-vector.txt \
    "$threads" "${jvm[@]}"
fi

targets=()
for class in "$@"; do
  targets+=("$PACKAGE.$class" "$PACKAGE.$class\$*")
done
# A JVM a change: Zones keeps what it built, which a later change would not touch.
java -cp "$jars" org.pitest.mutationtest.commandline.MutationCoverageReport \
  --classPath "$PWD/target/test-classes,$PWD/target/classes,${jars//:/,}" \
  --mutableCodePaths "$PWD/target/classes" --sourceDirs src/main/java \
  --targetClasses "$(IFS=,; echo "${targets[*]}")" --targetTests "$PACKAGE.*Test" \
  --excludedGroups fault,alone --mutationUnitSize 1 --threads "$threads" --argLine "${jvm[*]}" \
  --features +EXPORT --outputFormats XML --timestampedReports false --reportDir "$OUT" \
  --timeoutConst 20000 --verbosity NO_SPINNER > "$OUT/log" 2>&1 \
  || { tail -20 "$OUT/log" >&2; exit 1; }
java -cp "$jars" dev/Mutants.java "$OUT" dev/mutants.txt "$threads" "${jvm[@]}"

#!/bin/bash
#
# Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License. You may obtain a copy of the
# License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
# is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
# express or implied. See the License for the specific language governing permissions and
# limitations under the License.
#
# Lists the scalar code that no test runs, with JaCoCo, fetched from Maven Central.
#
#   dev/coverage.sh            run the tests, then the list
#   dev/coverage.sh --report   the list of the last run
#
# It is a list of gaps and no measure of the tests. The vector bodies are left out: one reads as
# covered after one lane, and JaCoCo's counters slow them down. A line that names a planted fault
# is left out too, since the faults have JVMs of their own.
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION=0.8.16
ASM=9.11.1  # the one that this JaCoCo's pom names
TOOLS=target/coverage
JARS=()
AGENT=$TOOLS/org.jacoco.agent-$VERSION-runtime.jar

for jar in "org.jacoco:org.jacoco.agent:$VERSION:jar:runtime" \
    "org.jacoco:org.jacoco.core:$VERSION" "org.ow2.asm:asm:$ASM" "org.ow2.asm:asm-tree:$ASM" \
    "org.ow2.asm:asm-commons:$ASM"; do
  IFS=: read -r _ name version _ kind <<< "$jar"
  file=$TOOLS/$name-$version${kind:+-$kind}.jar
  JARS+=("$file")
  [ -f "$file" ] || mvn -B -q --no-transfer-progress \
    org.apache.maven.plugins:maven-dependency-plugin:3.9.0:copy "-Dartifact=$jar" \
    "-DoutputDirectory=$TOOLS"
done

if [ "${1:-}" != --report ]; then
  vectors=$(printf 'io.github.vecbricks.vechrono.%s*:' ToLocal ToInstant TableLookup PlusNanos)
  rm -f "$TOOLS/jacoco.exec"
  agent="-javaagent:$PWD/$AGENT=destfile=$PWD/$TOOLS/jacoco.exec"
  mvn -B -q --no-transfer-progress test -Dvechrono.fault.phase=none \
    "-Dvechrono.test.jvmArgs=$agent,includes=io.github.vecbricks.*,excludes=${vectors%:}"
fi
java -cp "$(IFS=:; echo "${JARS[*]}")" dev/Coverage.java \
  "$TOOLS/jacoco.exec" target/classes src/main/java \
  ToLocal ToInstant TableLookup PlusNanos Faults

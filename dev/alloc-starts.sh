#!/bin/bash
#
# Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License. You may obtain a copy of the
# License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
# is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
# express or implied. See the License for the specific language governing permissions and
# limitations under the License.
#
# Counts the JVM starts in which a test tagged `alone` fails, and fails if there is one. What C2
# inlines depends on which method it compiles first, so a loop may put its vectors on the heap in
# one start of a hundred, and a single run of the tests says little. Each start is a new JVM that
# runs what one `alone` execution of pom.xml runs: the classes that no execution includes by name
# together, in a random order, and each other class by itself, once for each order of its methods
# that pom.xml has.
#
#   dev/alloc-starts.sh <starts> [JVM options]     # <starts> of each execution
#   dev/alloc-starts.sh self-test                  # a planted fault is counted in every start
#
# ALLOC_JOBS is the number of JVMs at once, 2 if it is not set. The classes are compiled first.
set -euo pipefail
cd "$(dirname "$0")/.."

PACKAGE=io.github.vecbricks.vechrono
OUT=target/alloc-starts

# One start: a line with what failed, or nothing.
one() {
  local out code=0
  out=$(timeout 300 "$@" 2> /dev/null) || code=$?
  [ "$code" = 0 ] || printf '%s\n' "$(tr '\n' ' ' <<< "${out:-exit code $code}")"
}
export -f one

# Prints a line for each group with the starts that failed; false if there is one.
count() {
  local starts=$1 failed=0 group log bad words
  shift
  for group in "${groups[@]}"; do
    log=$OUT/$(tr -c 'A-Za-z0-9\n' _ <<< "$group")
    read -ra words <<< "$(command_of "$group")"
    seq "$starts" | xargs -r -P "${ALLOC_JOBS:-2}" -I{} bash -c 'one "$@"' _ java \
      --add-modules jdk.incubator.vector "$@" -cp "$CLASSES" "${words[@]}" > "$log"
    bad=$(wc -l < "$log")
    echo "$bad of $starts starts allocate: $group"
    cut -c 1-300 "$log" | sort | uniq -c | sort -rn | head -n 5
    [ "$bad" = 0 ] || failed=1
  done
  return "$failed"
}

# The end of a group's command. A group is its classes, after "order=<order>" where pom.xml has one.
command_of() {
  case "$1" in
    order=*) echo "-Dvechrono.test.${1%% *} $PACKAGE.AloneStart ${1#* }" ;;
    *) echo "$PACKAGE.AloneStart $1" ;;
  esac
}

case "${1:-}" in
  self-test | [1-9]*) ;;
  *) sed -n 's/^#   //p' "$0" >&2; exit 2 ;;
esac

rm -rf "$OUT"
mkdir -p "$OUT"
mvn -B -q --no-transfer-progress test-compile \
  org.apache.maven.plugins:maven-dependency-plugin:3.9.0:build-classpath \
  -DincludeScope=test "-Dmdep.outputFile=$OUT/classpath"
CLASSES=target/test-classes:target/classes:$(cat "$OUT/classpath")

mapfile -t alone < <(grep -rl '@Tag("alone")' src/test/java src/threetenbp/java \
  --include='*Test.java' | sed 's|.*/||; s|\.java$||' | sort)
together=()
groups=()
for class in "${alone[@]}"; do
  if ! grep -q "<include>\*\*/$class.java</include>" pom.xml; then
    together+=("$class")
  elif [ "$class" = ZonedCallsTest ]; then
    while read -r order; do
      groups+=("order=$order $class")
    done < <(sed -n 's/.*-Dvechrono\.test\.order=\([A-Za-z,]*\).*/\1/p' pom.xml)
  else
    groups+=("$class")
  fi
done
groups=("${together[*]}" "${groups[@]}")  # the first is one word

if [ "$1" = self-test ]; then
  groups=(OfInstantTest)
  if ! count 2; then
    echo "self-test: a start with no fault is counted" >&2
    exit 1
  fi
  if count 2 -Dvechrono.fault=zone.fillAllocates > "$OUT/report"; then
    echo "self-test: the planted fault is not counted" >&2
    exit 1
  fi
  cat "$OUT/report"
  grep -q '^2 of 2 starts allocate: OfInstantTest$' "$OUT/report" || exit 1
  grep -q '1000 calls allocated' "$OUT/report" || exit 1
  echo "self-test: passed"
  exit
fi
starts=$1
shift
count "$starts" "$@"

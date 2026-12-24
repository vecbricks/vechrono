#!/bin/bash
#
# Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License. You may obtain a copy of the
# License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
# is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
# express or implied. See the License for the specific language governing permissions and
# limitations under the License.
#
# Runs `mvn verify` in the settings of CI's three x86 rows at once, each in a copy of this
# checkout's files, uncommitted ones included, so that a red row shows before the push. It needs
# the memory of three test JVMs. The copies and the logs stay under target/widths.*, which
# `mvn clean` removes.
#
#   dev/widths.sh
set -euo pipefail
cd "$(dirname "$0")/.."

mkdir -p target
dir=$(mktemp -d "$PWD/target/widths.XXXXXX")

verify() {
  mkdir "$dir/$1"
  # A file deleted but not committed is still in git's list.
  git ls-files -co --exclude-standard -z \
    | while IFS= read -r -d '' f; do [ ! -e "$f" ] || printf '%s\0' "$f"; done \
    | tar --null -T - -cf - | tar -xf - -C "$dir/$1"
  (cd "$dir/$1" && mvn -B --no-transfer-progress verify "-Dvechrono.test.jvmArgs=$2") \
    > "$dir/$1.log" 2>&1
}

names=(drawn avx2 128)
args=("" "-XX:UseAVX=2 -XX:MaxVectorSize=32" "-XX:MaxVectorSize=16")
pids=()
for i in "${!names[@]}"; do
  verify "${names[$i]}" "${args[$i]}" &
  pids+=($!)
done
failed=0
for i in "${!names[@]}"; do
  if wait "${pids[$i]}"; then
    echo "${names[$i]}: passed"
  else
    failed=1
    echo "${names[$i]}: FAILED, see $dir/${names[$i]}.log"
    grep '^\[ERROR\]' "$dir/${names[$i]}.log" | head -n 10 | cut -c 1-300 || true
  fi
done
exit "$failed"

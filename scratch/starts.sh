#!/bin/bash
# Scratch: counts the starts that allocate, keeping C2's log of each of the first.
one() {  # label classes log? options... -- test
  local label=$1 classes=$2 keep=$3 n=$4 test=$5; shift 5
  local log=out/logs/$label.$n args=()
  if [ "$keep" -ge "$n" ]; then
    args=(-XX:+UnlockDiagnosticVMOptions -XX:+LogCompilation "-XX:LogFile=$log.xml")
  fi
  local code=0
  timeout 100 java --add-modules jdk.incubator.vector $JVM_ARGS "${args[@]}" "$@" \
    -cp "$classes/test-classes:$classes/classes:$(cat out/classpath)" \
    io.github.vecbricks.vechrono.AloneStart "$test" > "$log.txt" 2>&1 || code=$?
  echo "$label $n exit=$code $(grep -o '[0-9]* bytes in' "$log.txt" | head -1)" >> out/result.txt
  [ ! -f "$log.xml" ] || gzip -f "$log.xml"
}
export -f one
run() {  # label classes starts logs test options...
  local label=$1 classes=$2 starts=$3 keep=$4 test=$5; shift 5
  seq "$starts" | xargs -P 3 -I{} bash -c 'one "$@"' _ "$label" "$classes" "$keep" {} "$test" "$@"
  echo "== $label: $(grep "^$label " out/result.txt | grep -vc 'exit=0 ') of $starts starts fail;" \
    "$(grep "^$label " out/result.txt | grep -o '[0-9]* bytes' | sort | uniq -c | tr '\n' ',')"
}
: > out/result.txt
U=LocalDateTimeVectorUntilCallerTest
run old old 40 12 $U
run new new 40 12 $U
run old-small-20000 old 15 3 $U -XX:InlineSmallCode=20000
run old-small-1800 old 15 3 $U -XX:InlineSmallCode=1800
run new-small-1800 new 15 3 $U -XX:InlineSmallCode=1800
run one-vector old 20 6 CalendarUntilCallerTest
run sums old 20 6 LocalDateTimeVectorCallerTest

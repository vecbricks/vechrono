#!/bin/bash
# Scratch: no mismatch for several seeds, and with the fault each line of until is replayed.
set -u
fuzz() { java --add-modules jdk.incubator.vector $JVM_ARGS "$@" -cp target/classes:target/test-classes io.github.vecbricks.vechrono.Fuzz "${ARGS[@]}" 2>/dev/null; }
bad=0
for seed in 1 2 3 7 42 1001; do
  ARGS=(--seed $seed --seconds 15); fuzz > out/whole.$seed.txt
  echo "seed $seed: $(tail -1 out/whole.$seed.txt)"
  [ "$(tail -1 out/whole.$seed.txt)" = "0 mismatches" ] || bad=1
done
for seed in 1 2 3 7 42; do
  ARGS=(--seed $seed --cases 300); fuzz -Dvechrono.fault=local.countUnchecked > out/fault.$seed.txt
  n=0; same=0; bare=0
  while IFS= read -r line; do
    n=$((n + 1)); read -ra ARGS <<< "${line%%:*}"
    again=$(fuzz -Dvechrono.fault=local.countUnchecked)
    [[ "$again" == *"$line"* ]] && same=$((same + 1)) || echo "$line" >> out/differs.txt
  done < <(grep "^--seed.*LocalDateTimeVector.until, " out/fault.$seed.txt | head -12)
  echo "fault, seed $seed: $n lines, $same replayed the same"
  [ "$n" -gt 0 ] && [ "$n" = "$same" ] || bad=1
done
exit $bad

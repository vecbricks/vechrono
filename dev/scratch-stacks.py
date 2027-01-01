"""Scratch: the stacks that allocate vectors, from the text of `jfr print` on standard input."""
import collections, re, sys

seen = collections.Counter()
for event in sys.stdin.read().split("jdk.ObjectAllocationSample {")[1:]:
    if "Vector" not in event.split("stackTrace", 1)[0] and "long[]" not in event and "int[]" not in event:
        continue
    kind = re.search(r"objectClass = (\S+)", event)
    frames = re.findall(r"^\s+(\S.*?)\(.*?line: (\d+)", event, re.M)
    at = next((i for i, f in enumerate(frames) if "vechrono" in f[0]), None)
    if at is None:
        continue
    short = [f"{name.split('.')[-2]}.{name.split('.')[-1]}:{line}" for name, line in frames[max(0, at - 3):at + 8]]
    seen[(kind[1] if kind else "?") + " | " + " < ".join(short)] += 1
for stack, n in seen.most_common(40):
    print(n, stack)

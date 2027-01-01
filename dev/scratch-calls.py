"""Scratch: what C2 left as a call in the last compile of each method, and the size of our compiled code."""
import ast
import collections
import sys

compiles, calls = {}, collections.defaultdict(list)
for line in sys.stdin:
    kind, text = line.split(" ", 1)
    event = ast.literal_eval(text)
    if kind == "jdk.Compilation":
        compiles[event["compileId"]] = event
    elif kind == "jdk.CompilerInlining":
        calls[event["compileId"]].append(event)
short = lambda name: str(name).split("/")[-1]
callee = lambda c: short(c["type"]) + "." + str(c["name"]) if isinstance(c, dict) else str(c)
last = {}
for number, event in sorted(compiles.items()):
    if event["compileLevel"] == 4 and event["succeeded"] and "vechrono" in str(event["method"]):
        last[event["method"]] = (number, event)
for method, (number, event) in sorted(last.items(), key=lambda m: m[1][0]):
    print(f"{number} {short(method)}: {event['codeSize']} bytes of code, {event['inlinedBytes']} inlined,"
          f" osr {event['isOsr']}")
    for c in calls[number]:
        ours = "vechrono" in str(c["callee"]) or "vechrono" in str(c["caller"])
        if ours and not c["succeeded"]:
            print(f"    LEFT {callee(c['callee'])} in {short(c['caller'])} at {c['bci']}: {c['message']}")

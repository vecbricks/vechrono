#!/usr/bin/env python3
#
# Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License. You may obtain a copy of the
# License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
# is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
# express or implied. See the License for the specific language governing permissions and
# limitations under the License.
"""Write a benchmark run into bench/results/, with what is needed to read it.

    bench/record.py save <run id> <name> "<what and why, one sentence>"

downloads the artifact of a run of benchmark.yml, checks that it is whole, and writes
bench/results/<name>-<cpu>-<date>.txt: the sentence, then the artifact as it is. Nothing in a
results file is typed by hand. The workflow uses the other two commands:

    bench/record.py host                      the short name of this machine's CPU
    bench/record.py header --jmh=... --jvm-args=...     the lines above JMH's output
"""

import argparse
import datetime
import os
import platform
import re
import subprocess
import sys
import tempfile

RESULTS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "results")
# /proc/cpuinfo names no model on Arm, only the number of the core's design.
ARM_PARTS = {"0xd0c": "Neoverse-N1", "0xd40": "Neoverse-V1", "0xd49": "Neoverse-N2",
             "0xd4f": "Neoverse-V2"}
TZDB = 'System.out.println(java.time.zone.ZoneRulesProvider.getVersions("UTC").lastKey());'


def slug(model):
    """The CPU's name in a file name: its maker's family and its model number."""
    for family, pattern in (("epyc", r"EPYC (\w+)"), ("xeon", r"Xeon\S* .*?(\d{4}\w(?:-\w)?)\b")):
        found = re.search(pattern, model, re.IGNORECASE)
        if found:
            return family + found.group(1).lower().replace("-", "")
    return re.sub(r"[^a-z0-9]+", "-", model.lower()).strip("-") or "unknown"


def host():
    """The CPU's short name. GitHub's EPYC 9V74 comes with AVX-512 and, rarely, without."""
    name = slug(model())
    without = name == "epyc9v74" and "avx512f" not in cpuinfo("flags").split()
    return name + "-avx2" if without else name


def model():
    part = cpuinfo("CPU part")
    return cpuinfo("model name") or ARM_PARTS.get(part, f"Arm part {part}" if part else "")


def cpuinfo(field):
    with open("/proc/cpuinfo", encoding="utf-8") as f:
        return next((line.split(":", 1)[1].strip() for line in f if line.startswith(field)), "")


def output(*command, stdin=None, stderr=subprocess.STDOUT):
    done = subprocess.run(command, input=stdin, check=True, text=True, stdout=subprocess.PIPE,
                          stderr=stderr)
    return done.stdout.strip()


def tzdb():
    # The first jshell of a machine logs to stderr that it made its preferences.
    version = output("jshell", "-s", "-", stdin=TZDB, stderr=None)
    if not re.fullmatch(r"\d{4}[a-z]+", version):
        sys.exit(f"record.py: '{version}' is no tzdb version")
    return version


def header(jmh, jvm_args):
    flags = output("java", *jvm_args.split(), "-XX:+PrintFlagsFinal", "-version")
    vector = " ".join(f"{name}={value}" for name, value
                      in re.findall(r" (MaxVectorSize|UseAVX|UseSVE)\s+=\s+(\d+)", flags))
    extensions = cpuinfo("flags") or cpuinfo("Features")
    env = os.environ.get
    run = "/".join([env("GITHUB_SERVER_URL", ""), env("GITHUB_REPOSITORY", ""), "actions/runs",
                    env("GITHUB_RUN_ID", "")])
    now = datetime.datetime.now(datetime.timezone.utc)
    return "\n".join([
        f"# Date: {now:%Y-%m-%d %H:%M} UTC",
        f"# Host: {host()}",
        f"# CPU: {model()}, {os.cpu_count()} threads",
        "# CPU flags: " + " ".join(f for f in extensions.split()
                                    if f.startswith(("avx", "asimd", "sve"))),
        f"# Vectors: {vector}",
        f"# Commit: {env('GITHUB_SHA')} ({env('GITHUB_REF_NAME')})",
        f"# Run: {run}",
        f"# JDK: {output('java', '-version').splitlines()[-1]}",
        f"# tzdb: {tzdb()}",
        f"# Kernel: {platform.release()}",
        "# Load at start: " + " ".join(f"{load:.2f}" for load in os.getloadavg()),
        f"# Command: mvn -Pjmh test-compile exec:exec -Djmh.args='{jmh}'",
        "#"])


def save(run, name, why):
    if not re.fullmatch(r"[a-z0-9]+(-[a-z0-9]+)*", name):
        sys.exit(f"record.py: '{name}' is not a name in lower case with hyphens")
    with tempfile.TemporaryDirectory() as directory:
        subprocess.run(["gh", "run", "download", run, "-R", "vecbricks/vechrono", "-n",
                        "bench-results", "-D", directory], check=True)
        with open(os.path.join(directory, "bench-results.txt"), encoding="utf-8") as f:
            text = f.read()
    fields = dict(re.findall(r"^# ([^:\n]+): (.+)$", text, re.MULTILINE))
    missing = [field for field in ("Date", "Host", "CPU", "Vectors", "Commit", "Run", "JDK", "tzdb",
                                   "Command", "Load at end") if field not in fields]
    if missing or not re.search(r"^Benchmark +.*Mode +Cnt +Score", text, re.MULTILINE):
        sys.exit(f"record.py: not a whole run, it lacks {missing or 'the table of JMH'}")
    if not fields["Run"].endswith("/" + run):
        sys.exit(f"record.py: the artifact is of {fields['Run']}")
    base = os.path.join(RESULTS, f"{name}-{fields['Host']}-{fields['Date'][:10]}")
    path, copy = base + ".txt", 2
    while os.path.exists(path):
        path, copy = f"{base}-{copy}.txt", copy + 1
    os.makedirs(RESULTS, exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(f"# What and why: {why}\n{text}")
    print("wrote", os.path.relpath(path))


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("host")
    head = commands.add_parser("header")
    head.add_argument("--jmh", required=True)
    head.add_argument("--jvm-args", default="")
    keep = commands.add_parser("save")
    for argument in ("run", "name", "why"):
        keep.add_argument(argument)
    args = parser.parse_args()
    if args.command == "host":
        print(host())
    elif args.command == "header":
        print(header(args.jmh, args.jvm_args))
    else:
        save(args.run, args.name, args.why)


if __name__ == "__main__":
    main()

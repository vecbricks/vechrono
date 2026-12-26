#!/usr/bin/env python3
#
# Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License. You may obtain a copy of the
# License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
# is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
# express or implied. See the License for the specific language governing permissions and
# limitations under the License.
"""Writes the post's figures, img/*.svg, and prints its numbers.

    python3 docs/blog/figures.py                            the diagram, which holds no number
    python3 docs/blog/figures.py speed <512 bits>           the figure of speed
    python3 docs/blog/figures.py numbers <512 bits> <128 bits>      N1 to N9 of the post

The arguments are results files of JavaTimeBenchmark, as bench/record.py saves them, or several of
one CPU and one width with commas between. A time is the median over all JVM starts in the files,
each start by the median of its iterations: C2 compiles some rows well in most starts and not in
all, so the mean of two starts can be the time of neither. A row that is not there, another width
or another CPU ends the script: a number is right or it is not printed.
--out <directory> writes the figures elsewhere, for a trial. The class Fig is vfdlibm's
(docs/blog/figures.py there).
"""

import argparse
import datetime
import html
import pathlib
import re
import statistics
import sys
import zoneinfo

HERE = pathlib.Path(__file__).resolve().parent
OUT = HERE / "img"
W = 560
M = 24            # the margin
IW = W - 2 * M    # the inner width

SANS = "Inter, 'IBM Plex Sans', 'Segoe UI', Roboto, 'Helvetica Neue', Arial, sans-serif"
MONO = "'JetBrains Mono', 'IBM Plex Mono', Menlo, Consolas, 'Liberation Mono', monospace"
INK, GREY, LINE = "#1d1d1f", "#5a5a5a", "#d6d6d6"
BLUE_F, BLUE_S, BLUE_T = "#e8f0fb", "#4a7fd0", "#2f63b3"
ORANGE_F, ORANGE_S, ORANGE_T = "#fdf0e3", "#e08a2e", "#b5521d"


def esc(s):
    return html.escape(str(s), quote=True)


def width_of(s, size, mono=False):
    """A generous estimate of a text's width, so that a fallback font still fits."""
    return len(s) * size * (0.62 if mono else 0.57)


def wrap(s, size, maxw, mono=False):
    words, lines, cur = s.split(), [], ""
    for w in words:
        t = (cur + " " + w).strip()
        if cur and width_of(t, size, mono) > maxw:
            lines.append(cur)
            cur = w
        else:
            cur = t
    if cur:
        lines.append(cur)
    return lines


class Fig:
    def __init__(self, name, title, subtitle, desc):
        self.name, self.title, self.subtitle, self.desc = name, title, subtitle, desc
        self.parts = []
        self.out = OUT

    def add(self, s):
        self.parts.append(s)

    def text(self, x, y, s, size=17, weight=400, fill=INK, mono=False, anchor="start"):
        fam = MONO if mono else SANS
        st = ' style="white-space: pre" xml:space="preserve"' if mono else ""
        self.add(f'<text x="{x:.1f}" y="{y:.1f}" font-family="{esc(fam)}" font-size="{size}" '
                 f'font-weight="{weight}" fill="{fill}" text-anchor="{anchor}"{st}>{esc(s)}</text>')

    def para(self, x, y, s, size=17, maxw=IW, lh=None, **kw):
        """Wrapped text from baseline y; returns the last line's baseline."""
        lh = lh or round(size * 1.35)
        lines = wrap(s, size, maxw, kw.get("mono", False))
        for i, ln in enumerate(lines):
            self.text(x, y + i * lh, ln, size=size, **kw)
        return y + (len(lines) - 1) * lh

    def rect(self, x, y, w, h, fill, stroke, rx=12, dash=False, sw=2):
        d = ' stroke-dasharray="8 6"' if dash else ""
        self.add(f'<rect x="{x:.1f}" y="{y:.1f}" width="{w:.1f}" height="{h:.1f}" rx="{rx}" '
                 f'fill="{fill}" stroke="{stroke}" stroke-width="{sw}"{d}/>')

    def arrow(self, x1, y1, x2, y2):
        self.add(f'<path d="M{x1:.1f},{y1:.1f} L{x2:.1f},{y2:.1f}" stroke="#333" stroke-width="2" '
                 f'fill="none" marker-end="url(#arrow-{self.name})"/>')

    def pill(self, x, y, w, h, fill, s, size=17, color="#fff"):
        self.rect(x, y, w, h, fill, fill, rx=h / 2, sw=0)
        self.text(x + w / 2, y + h / 2 + size * 0.36, s, size=size, weight=700, fill=color, anchor="middle")

    def badge(self, cx, cy, s, fill):
        self.add(f'<circle cx="{cx:.1f}" cy="{cy:.1f}" r="15" fill="{fill}"/>')
        self.text(cx, cy + 6, s, size=16, weight=700, fill="#fff", anchor="middle")

    def header(self):
        y = self.para(M, 46, self.title, size=24, weight=700)
        return self.para(M, y + 30, self.subtitle, size=16, fill=GREY) + 28

    def caption(self, y, s):
        return self.para(M, y, s, size=15, fill=GREY, lh=20) + 22

    def write(self, height):
        body = "\n  ".join(self.parts)
        svg = f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {height:.0f}" width="{W}" height="{height:.0f}" role="img" aria-labelledby="t-{self.name} d-{self.name}">
  <title id="t-{self.name}">{esc(self.title)}</title>
  <desc id="d-{self.name}">{esc(self.desc)}</desc>
  <defs><marker id="arrow-{self.name}" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="8" markerHeight="8" orient="auto-start-reverse"><path d="M0,0 L10,5 L0,10 z" fill="#333"/></marker></defs>
  <rect x="1" y="1" width="{W - 2}" height="{height - 2:.0f}" rx="16" fill="#fbfbfa" stroke="{LINE}" stroke-width="2"/>
  {body}
</svg>
'''
        (self.out / f"{self.name}.svg").write_text(svg)


# The events of the diagram: 15 January 2027, UTC.
EVENTS = ("08:14", "09:02", "11:37", "12:45", "14:05", "15:58", "17:20", "19:41")


def in_new_york(utc):
    at = datetime.datetime.fromisoformat(f"2027-01-15T{utc}+00:00")
    return at.astimezone(zoneinfo.ZoneInfo("America/New_York")).strftime("%H:%M")


def one_or_eight(out):
    local = [in_new_york(e) for e in EVENTS]
    f = Fig("one-or-eight", "From UTC to New York time",
            "Eight events of one winter day, 512-bit vectors.",
            "The UTC times of eight events become New York times: "
            + ", ".join(f"{u} is {n}" for u, n in zip(EVENTS, local))
            + ". java.time converts them one after another, in eight calls. vechrono holds the "
            "eight side by side in one vector and converts them together.")
    f.out = out
    y = f.header()
    f.text(M, y + 6, "java.time: one event at a time, eight times", size=17, weight=700,
           fill=ORANGE_T)
    y += 22
    for i, (utc, there) in enumerate(zip(EVENTS, local)):
        x = M + i // 4 * (IW / 2 + 14)
        top = y + i % 4 * 46
        f.rect(x, top, 64, 36, "none", ORANGE_S, rx=8)
        f.text(x + 32, top + 24, utc, size=15, weight=700, anchor="middle")
        f.arrow(x + 72, top + 18, x + 166, top + 18)
        f.rect(x + 174, top, 64, 36, "none", ORANGE_S, rx=8)
        f.text(x + 206, top + 24, there, size=15, weight=700, anchor="middle")
    y += 46 * 4 + 30
    f.text(M, y, "vechrono: all eight at once", size=17, weight=700, fill=BLUE_T)
    y += 28
    cell = IW / 8
    for top, name, times in ((y, "UTC", EVENTS), (y + 94, "New York", local)):
        f.text(M, top, name, size=15, fill=GREY)
        f.rect(M, top + 8, IW, 42, "none", BLUE_S, rx=8)
        for i, time in enumerate(times):
            f.text(M + (i + 0.5) * cell, top + 35, time, size=15, weight=700, anchor="middle")
            if i:
                f.add(f'<path d="M{M + i * cell},{top + 8} v42" stroke="{BLUE_S}" '
                      f'stroke-width="1.5"/>')
    f.arrow(W / 2, y + 55, W / 2, y + 96)
    f.write(y + 94 + 50 + 24)


class Results:
    """The rows of JMH in results files of one CPU and one width, and the header lines they are
    read by."""

    def __init__(self, paths):
        self.path = paths
        self.fields = None
        self.starts = {}  # the median of each JVM start, in ns/op
        self.scores = {}  # the scores of the rows with another unit, one for each file
        for path in paths.split(","):
            try:
                text = pathlib.Path(path).read_text(encoding="utf-8")
            except OSError as e:
                sys.exit(f"figures.py: {e}")
            fields = dict(re.findall(r"^# ([^:\n]+): (.+)$", text, re.MULTILINE))
            for field in ("Host", "CPU", "Vectors"):
                if field not in fields:
                    sys.exit(f"figures.py: {path} has no line '# {field}: ...'")
                if self.fields and self.fields[field] != fields[field]:
                    sys.exit(f"figures.py: {path} is of another {field}: {fields[field]}")
            self.fields = self.fields or fields
            self.read_starts(path, text)
            self.read_scores(path, text)
        self.cpu = (self.fields["Host"], self.fields["CPU"])

    def read_starts(self, path, text):
        key, start = None, None
        for line in text.splitlines():
            if m := re.match(r"# Benchmark: \S*JavaTimeBenchmark\.(\w+)$", line):
                key = (m[1], frozenset())
            elif m := re.match(r"# Parameters: \((.*)\)$", line):
                params = (pair.split(" = ") for pair in m[1].split(", "))
                key = (key[0], frozenset((k, v) for k, v in params))
            elif re.match(r"# Fork: \d+ of \d+$", line):
                start = []
                self.starts.setdefault(key, []).append(start)
            elif m := re.match(r"Iteration +\d+: ([\d.]+) (\S+)$", line):
                if m[2] != "ns/op":
                    sys.exit(f"figures.py: {path}: {key[0]} is in {m[2]}")
                start.append(float(m[1]))
        if any(not start for starts in self.starts.values() for start in starts):
            sys.exit(f"figures.py: {path}: a JVM start with no iteration")

    def read_scores(self, path, text):
        params = None
        for line in text.splitlines():
            if re.match(r"Benchmark .*\bMode +Cnt +Score\b", line):
                params = re.findall(r"\((\w+)\)", line)
            elif params is not None and " avgt " in line and not line.endswith(" ns/op"):
                self.read_score(path, line.split(), params)

    def read_score(self, path, cells, params):
        # The name, a cell a parameter, "avgt", the count, the score, perhaps an error, the unit.
        # A score that rounds to zero is two cells: an almost-equal sign and a power of ten.
        name, mode = cells[0].removeprefix("JavaTimeBenchmark."), 1 + len(params)
        given = {k: v for k, v in zip(params, cells[1:mode]) if v != "N/A"}
        score = cells[mode + 2]
        try:
            value = 0.0 if score == "\u2248" else float(score)
        except ValueError:
            sys.exit(f"figures.py: {path}: no score in the row: {' '.join(cells)}")
        if cells[mode] != "avgt":
            sys.exit(f"figures.py: {path}: a row of another form: {' '.join(cells)}")
        self.scores.setdefault((name, frozenset(given.items())), []).append((value, cells[-1]))

    def need_bits(self, bits):
        if f"MaxVectorSize={bits // 8}" not in self.fields["Vectors"].split():
            sys.exit(f"figures.py: {self.path} is not a run at {bits} bits: "
                     f"{self.fields['Vectors']}")

    def get(self, name, unit="ns/op", **params):
        """The median of a row, which must be there and in this unit."""
        key = (name, frozenset((k, str(v)) for k, v in params.items()))
        if unit == "ns/op":
            values = [statistics.median(start) for start in self.starts.get(key, [])]
        else:
            values = [value for value, found in self.scores.get(key, []) if found == unit]
        if not values:
            sys.exit(f"figures.py: {self.path} has no row JavaTimeBenchmark.{name} with {params} "
                     f"in {unit}")
        return statistics.median(values)


def same_cpu(a, b):
    if a.cpu != b.cpu:
        sys.exit(f"figures.py: no ratio across two CPUs: {a.path} is of {a.cpu}, "
                 f"{b.path} of {b.cpu}")


def best_loop(results, size, inputs="year"):
    """The time and the name of the faster plain loop: the one that asks ZoneRules or the search."""
    rows = ("scalarLongsOfInstant", "scalarSearchOfInstant")
    return min((results.get(row, inputs=inputs, size=size), row) for row in rows)


def gain(slow, fast, size):
    """How many times less vechrono takes in one file than the best plain loop in the other, and
    the name of that loop."""
    same_cpu(slow, fast)
    loop, row = best_loop(slow, size)
    vector = fast.get("vechronoOfInstant", inputs="year", size=size)
    if not vector:
        sys.exit(f"figures.py: {fast.path}: vechronoOfInstant took no time, so no ratio")
    return loop / vector, row


def numbers(wide, narrow):
    """Prints N1 to N9, which the comment at the top of the post defines."""
    wide.need_bits(512)
    narrow.need_bits(128)
    # N4 and N7 stand side by side in the post, so both files must be of one CPU.
    same_cpu(wide, narrow)
    at = {"inputs": "year", "size": 4096}
    norm = ":gc.alloc.rate.norm"
    garbage = wide.get("vechronoOfInstant" + norm, unit="B/op", **at)
    loop, row = best_loop(wide, 4096)
    n4, _ = gain(wide, wide, 4096)
    n6, row6 = gain(wide, wide, 64)
    n7, row7 = gain(narrow, narrow, 4096)
    ten = {"inputs": "decade", "size": 4096}
    loop10, row10 = best_loop(wide, 4096, "decade")
    back = wide.get("vechronoAtZone", **ten)
    plain = min(wide.get(row, **ten) for row in ("scalarLongsAtZone", "scalarSearchAtZone"))
    lines = [
        ("N1", wide.get("vechronoOfInstant", **at), "ns a value, vechrono"),
        ("N2", wide.get("javaTimeOfInstant", **at), "ns a value, java.time over objects"),
        ("N3", loop, f"ns a value, the best plain loop: {row}"),
        ("N4", n4, "times, N3 / N1"),
        ("N5", wide.get("javaTimeOfInstant" + norm, unit="B/op", **at),
         f"bytes a value, java.time (vechrono: {garbage:.3g})"),
        ("N6", n6, f"times, as N4 at 64 values, over {row6}"),
        ("N7", n7, f"times, as N4 at 128 bits, over {row7}"),
        ("N8", loop10 / wide.get("vechronoOfInstant", **ten),
         f"times, as N4 over ten years, over {row10}"),
        ("N9", wide.get("javaTimeAtZone", **ten) / back,
         "times, atZone over ten years against java.time "
         f"(against the best plain loop: {plain / back:.3g})"),
    ]
    for name, value, what in lines:
        print(f"{name}  {value:8.3g}  {what}")


def speed(out, wide):
    wide.need_bits(512)
    at = {"inputs": "year", "size": 4096}
    _, loop = best_loop(wide, 4096)
    print(f"the best plain loop is {loop}")
    bars = [("java.time, over objects", "javaTimeOfInstant", ORANGE_S),
            ("the best plain loop, over longs", loop, GREY),
            ("vechrono", "vechronoOfInstant", BLUE_S)]
    values = [wide.get(row, **at) for _, row, _ in bars]
    f = Fig("speed", "From an instant to local time",
            "Nanoseconds a value, less is better. 4096 timestamps of one year, 512-bit vectors.",
            "; ".join(f"{label}: {v:.2g} ns" for (label, _, _), v in zip(bars, values)) + ".")
    f.out = out
    y = f.header() + 6
    # The lengths are true, on a line from 0: a bar too short to see well is the result.
    room = IW - 90
    for (label, _, color), v in zip(bars, values):
        w = room * v / max(values)
        f.text(M, y, label, size=17, weight=700)
        f.rect(M, y + 12, w, 24, color, color, rx=min(4, w / 2), sw=0)
        f.text(M + w + 10, y + 30, f"{v:.2g} ns", size=17, weight=700)
        y += 70
    cpu = re.sub(r", \d+ threads$", "", wide.fields["CPU"])
    y = f.caption(y + 4, f"America/New_York, one thread, {cpu}.")
    f.write(y + 4)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--out", type=pathlib.Path, default=OUT)
    commands = parser.add_subparsers(dest="command")
    commands.add_parser("speed").add_argument("wide", metavar="512-bits.txt[,...]")
    both = commands.add_parser("numbers")
    both.add_argument("wide", metavar="512-bits.txt[,...]")
    both.add_argument("narrow", metavar="128-bits.txt[,...]")
    args = parser.parse_args()
    if args.command == "numbers":
        numbers(Results(args.wide), Results(args.narrow))
        return
    args.out.mkdir(exist_ok=True)
    if args.command == "speed":
        speed(args.out, Results(args.wide))
    else:
        one_or_eight(args.out)


if __name__ == "__main__":
    main()

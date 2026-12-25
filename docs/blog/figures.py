#!/usr/bin/env python3
#
# Licensed to the vecbricks contributors under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License. You may obtain a copy of the
# License at http://www.apache.org/licenses/LICENSE-2.0. Software distributed under the License
# is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either
# express or implied. See the License for the specific language governing permissions and
# limitations under the License.
"""Writes the post's figures, img/*.svg.

    python3 docs/blog/figures.py

The class Fig is vfdlibm's (docs/blog/figures.py there). The two diagrams hold no measured number.
The figures of speed come with the release's results files, and read them.
"""

import html
import pathlib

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
        (OUT / f"{self.name}.svg").write_text(svg)



def two_comparisons():
    f = Fig("two-comparisons", "Eight answers from two comparisons",
            "A 512-bit register holds eight instants, here of 2025 in New York.",
            "Eight instants of 2025. Each is compared with the change of 9 March and with that of "
            "2 November, and the two answers give its offset, 4 or 5 hours behind UTC.")
    days = ["14 Jan", "4 Jul", "8 Mar", "3 Nov", "10 Mar", "1 Nov", "24 Dec", "30 Jun"]
    spring = [False, True, False, True, True, True, True, True]
    autumn = [False, False, False, True, False, False, True, False]
    cell = IW / 8
    y = f.header()

    def row(y, label, values, color):
        f.text(M, y + 4, label, size=16, weight=700, fill=color)
        for i, v in enumerate(values):
            f.rect(M + i * cell + 2, y + 16, cell - 4, 40, "none", color, rx=8)
            f.text(M + (i + 0.5) * cell, y + 42, v, size=15, anchor="middle")
        return y + 92

    y = row(y, "the instants", days, BLUE_S)
    y = row(y, "at or after 9 March, 07:00 UTC?", ["yes" if s else "no" for s in spring], GREY)
    y = row(y, "at or after 2 November, 06:00 UTC?", ["yes" if a else "no" for a in autumn], GREY)
    offsets = ["-4 h" if s and not a else "-5 h" for s, a in zip(spring, autumn)]
    y = row(y, "the offsets", offsets, ORANGE_S)
    f.write(f.caption(y, "Each row of boxes is one step of the loop, for all eight at once.") + 4)


def gap_and_overlap():
    f = Fig("gap-and-overlap", "02:30 never happened, 01:30 happened twice",
            "New York's clocks in 2025, and what java.time answers.",
            "On 9 March the clock goes from 02:00 to 03:00, and java.time moves 02:30 to 03:30. "
            "On 2 November 01:30 comes at UTC-4 and an hour later at UTC-5, and java.time takes "
            "the first.")
    y = f.header()
    hour = 116
    x0 = M + 24

    def axis(y, first):
        for i in range(5):
            x = x0 + i * hour
            f.add(f'<path d="M{x},{y - 6} V{y + 6}" stroke="{GREY}" stroke-width="2"/>')
            f.text(x, y + 26, f"{first + i:02d}:00", size=15, fill=GREY, anchor="middle")

    def bar(y, a, b, label, color):
        f.add(f'<path d="M{x0 + a * hour},{y} H{x0 + b * hour}" stroke="{color}" '
              f'stroke-width="6" stroke-linecap="round"/>')
        f.text(x0 + (a + b) / 2 * hour, y - 14, label, size=15, weight=700, fill=color,
               anchor="middle")

    def dot(x, y, taken):
        fill = ORANGE_S if taken else "#fff"
        f.add(f'<circle cx="{x}" cy="{y}" r="9" fill="{fill}" stroke="{ORANGE_S}" '
              f'stroke-width="3"/>')

    f.text(M, y + 4, "9 March: an hour is missing", size=17, weight=700)
    y += 78
    bar(y, 0, 1, "UTC-5", BLUE_S)
    bar(y, 2, 4, "UTC-4", BLUE_S)
    a, b = x0 + 1.5 * hour, x0 + 2.5 * hour
    dot(a, y, False)
    dot(b, y, True)
    f.add(f'<path d="M{a + 4},{y - 14} C{a + 30},{y - 58} {b - 30},{y - 58} {b - 4},{y - 14}" '
          f'stroke="#333" stroke-width="2" fill="none" marker-end="url(#arrow-{f.name})"/>')
    axis(y + 28, 1)
    y += 104
    f.text(M, y + 4, "2 November: an hour comes twice", size=17, weight=700)
    y += 48
    bar(y, 0, 2, "UTC-4", BLUE_S)
    dot(x0 + 1.5 * hour, y, True)
    y += 50
    bar(y, 1, 4, "UTC-5", BLUE_S)
    dot(x0 + 1.5 * hour, y, False)
    axis(y + 28, 0)
    y = f.caption(y + 92, "Hollow: the time you ask for, or the second time it comes. Full: "
                          "java.time's answer, and vechrono's.")
    f.write(y + 4)


if __name__ == "__main__":
    OUT.mkdir(exist_ok=True)
    two_comparisons()
    gap_and_overlap()

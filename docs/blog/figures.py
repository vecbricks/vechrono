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

The class Fig is vfdlibm's (docs/blog/figures.py there). The diagram holds no measured number.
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



def one_or_eight():
    f = Fig("one-or-eight", "One row at a time, or eight",
            "The same eight timestamps, on a CPU with 512-bit vectors.",
            "With java.time each of eight timestamps makes its own trip and gets its own answer. "
            "With vechrono the eight lie side by side in one vector and make one trip.")
    y = f.header()
    f.text(M, y + 6, "java.time: eight trips", size=17, weight=700, fill=ORANGE_T)
    y += 22
    for i in range(8):
        x = M + (i % 4) * (IW / 4)
        top = y + (i // 4) * 58
        f.rect(x + 2, top, 36, 40, "none", ORANGE_S, rx=8)
        f.text(x + 20, top + 26, str(i + 1), size=16, weight=700, anchor="middle")
        f.arrow(x + 44, top + 20, x + 74, top + 20)
        f.rect(x + 80, top, 36, 40, "none", ORANGE_S, rx=8)
        f.text(x + 98, top + 26, str(i + 1), size=16, weight=700, anchor="middle")
    y += 58 * 2 + 34
    f.text(M, y, "vechrono: one trip", size=17, weight=700, fill=BLUE_T)
    y += 16
    cell = IW / 8
    for top in (y, y + 84):
        f.rect(M, top, IW, 44, "none", BLUE_S, rx=8)
        for i in range(8):
            f.text(M + (i + 0.5) * cell, top + 28, str(i + 1), size=16, weight=700,
                   anchor="middle")
            if i:
                f.add(f'<path d="M{M + i * cell},{top} v44" stroke="{BLUE_S}" '
                      f'stroke-width="1.5"/>')
    f.arrow(W / 2, y + 50, W / 2, y + 78)
    y = f.caption(y + 160, "Above, a timestamp goes in and its local time comes out, eight times. "
                           "Below, all eight do at once.")
    f.write(y + 4)


if __name__ == "__main__":
    OUT.mkdir(exist_ok=True)
    one_or_eight()

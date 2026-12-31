#!/usr/bin/env python3
"""Generates the README's SVG figures.

    pip install fonttools uharfbuzz
    python docs/figures/generate.py GoogleSansFlex.ttf

The typeface is Google Sans Flex (OFL license, https://fonts.google.com/specimen/Google+Sans+Flex). Text becomes
paths because an SVG inside <img> cannot load fonts.

The colours come from res/values/colors.xml and res/values-night/colors.xml. The bubble repeats the proportions of
BubbleView.kt. Its lights are read from Light.kt and its icons from res/drawable. Without animation, each figure
shows its complete final state. That is what people who reduce motion on their device see.
"""
import math
import random
import re
import sys
from pathlib import Path

import uharfbuzz as hb
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen

OUT = Path(__file__).parent
APP = OUT.parent.parent / "android/app/src/main"
DRAWABLE = APP / "res/drawable"
LIGHT = (APP / "java/es/vidaqr/freeflow/service/Light.kt").read_text(encoding="utf-8")

THEMES = {
    "dark": dict(bg="#191A17", kb="#1D1E1B", key="#2C2E29", text="#E6E5E0", text2="#ACABA6", accent="#C4C8BA",
                 on_accent="#3D4237", card="#2B2D28", line="#55564F", touch="#FFFFFF"),
    "light": dict(bg="#F0EEE9", kb="#E0E0D8", key="#FFFFFF", text="#32332F", text2="#5F5F5B", accent="#5B6055",
                  on_accent="#F6F9EB", card="#FFFFFF", line="#B3B2AD", touch="#32332F"),
}

# The large figures carry both themes in one file. In the README, <picture> only chooses by width: when someone pins a
# theme in their account, GitHub drops the rest of the condition from sources that use prefers-color-scheme.
BOTH = {name: f"var(--{name})" for name in THEMES["light"]}
BOTH_CSS = ":root{%s}@media (prefers-color-scheme:dark){:root{%s}}" % tuple(
    ";".join(f"--{k}:{v}" for k, v in THEMES[theme].items()) for theme in ("light", "dark"))

EMPHASIZED = "cubic-bezier(.2,0,0,1)"


def n(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


# ---- Text -----------------------------------------------------------------------------------------------------------

class Type:
    def __init__(self, path):
        self.face = hb.Face(hb.Blob.from_file_path(str(path)))
        self.upem = self.face.upem

    def _shape(self, text, size, wght):
        font = hb.Font(self.face)
        font.set_variations({"wght": wght, "opsz": max(6, min(144, size)), "ROND": 100})
        buf = hb.Buffer()
        buf.add_str(text)
        buf.guess_segment_properties()
        hb.shape(font, buf, {"kern": True})
        return font, buf

    def width(self, text, size, wght=400):
        _, buf = self._shape(text, size, wght)
        return sum(p.x_advance for p in buf.glyph_positions) * size / self.upem

    def path(self, text, x, y, size, wght=400, anchor="start", attrs=""):
        font, buf = self._shape(text, size, wght)
        pen = SVGPathPen(None, ntos=lambda v: str(round(v)))
        cur = 0
        for info, pos in zip(buf.glyph_infos, buf.glyph_positions):
            font.draw_glyph_with_pen(info.codepoint, TransformPen(pen, (1, 0, 0, 1, cur + pos.x_offset, pos.y_offset)))
            cur += pos.x_advance
        s = size / self.upem
        x -= {"start": 0, "middle": .5, "end": 1}[anchor] * cur * s
        return f'<path {attrs} transform="translate({n(x)} {n(y)}) scale({s:.5f} -{s:.5f})" d="{pen.getCommands()}"/>'


# ---- Timeline -------------------------------------------------------------------------------------------------------

class Timeline:
    """All the animations of a figure share one duration, so they stay in step when they repeat."""

    def __init__(self, total):
        self.total = total
        self.css = []

    def add(self, name, frames, base=""):
        """frames = [(second, css, easing up to the next frame)]"""
        out = []
        for frame in frames:
            t, css, ease = (*frame, None)[:3]
            out.append(f"{n(100 * t / self.total)}%{{{css}{f';animation-timing-function:{ease}' if ease else ''}}}")
        self.css.append(f"@keyframes {name}{{{''.join(out)}}}")
        self.css.append(f".{name}{{{base}{';' if base else ''}animation:{name} {n(self.total)}s linear infinite both}}")

    def show(self, name, spans, fade=.12, hidden_base=True):
        """Visible only during the given spans."""
        frames, on_at_start = [], spans[0][0] <= 0
        frames.append((0, f"opacity:{int(on_at_start)}"))
        for a, b in spans:
            if a > 0:
                frames += [(a, "opacity:0"), (a + fade, "opacity:1")]
            if b < self.total:
                frames += [(b, "opacity:1"), (b + fade, "opacity:0")]
        frames.append((self.total, f"opacity:{int(spans[-1][1] >= self.total)}"))
        self.add(name, frames, "opacity:0" if hidden_base else "")


def svg(w, h, title, css, body):
    body = lights(body) + body
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {n(w)} {n(h)}" width="{n(w)}" height="{n(h)}" role="img">'
            f"<title>{title}</title><style>{css}"
            "@media (prefers-reduced-motion:reduce){*{animation:none!important}}</style>"
            f"{body}</svg>\n")


# ---- Bubble, with the measures of BubbleView.kt ---------------------------------------------------------------------

def argb(value):
    return f"#{value[2:]}", int(value[:2], 16) / 255


FALLOFF = [(float(at), float(k)) for at, k in zip(*(re.findall(r"([\d.]+)f", re.search(rf"val {name} = floatArrayOf\((.*?)\)", LIGHT)[1])
                                                   for name in ("FALLOFF_AT", "FALLOFF")))]
LAMPS = [(*map(float, lamp[:3]), *argb(lamp[3]))
         for lamp in re.findall(r"Lamp\((-?[\d.]+)f, ([\d.]+)f, ([\d.]+)f, 0x([0-9A-F]{8})", LIGHT.split("val GEMINI")[1].split("val TEAL")[0])]
PLAIN_LAMP = [(*map(float, lamp[:3]), *argb(lamp[3]))
              for lamp in re.findall(r"Glow\(color, Lamp\((-?[\d.]+)f, ([\d.]+)f, ([\d.]+)f, 0x([0-9A-F]{8})", LIGHT)]
BASE = {name.lower(): f"#{value}" for name, value in re.findall(r"val (TEAL|YELLOW|PINK|OFF) = plain\(0xFF([0-9A-F]{6})", LIGHT)}
BASE["gemini"] = "#" + re.search(r"val GEMINI = Glow\(\s*0xFF([0-9A-F]{6})", LIGHT)[1]
REST_ANGLE = -48
SHADE = "#1B3FC4"
INK = "#15201E"


def lights(body):
    """The gradients of Light.kt that the figure uses, in units of the disc's radius."""
    def gradient(name, r, stops, cx=0, cy=0):
        return (f'<radialGradient id="{name}" gradientUnits="userSpaceOnUse" cx="{n(cx)}" cy="{n(cy)}" r="{n(r)}">'
                + "".join(f'<stop offset="{n(at)}" stop-color="{c}" stop-opacity="{k:.3f}"/>' for at, c, k in stops) + "</radialGradient>")
    out = []
    for prefix, lamps in (("g", LAMPS), ("p", PLAIN_LAMP)):
        for i, (angle, distance, reach, color, k) in enumerate(lamps):
            if f"#{prefix}{i})" in body:
                a = math.radians(angle)
                out.append(gradient(f"{prefix}{i}", reach, [(at, color, k * f) for at, f in FALLOFF], distance * math.cos(a), distance * math.sin(a)))
    if "#shade)" in body:
        out.append(gradient("shade", .86, [(0, SHADE, .6), (.45, SHADE, .49), (1, SHADE, 0)]))
    if "#bloom)" in body:
        fall = [(0, .8), (.5, .8), (.62, .68), (.75, .37), (.88, .1), (1, 0)]
        out.append(gradient("fall", 1.5, [(at, "#fff", k) for at, k in fall]) + '<mask id="bloom" x="-1.5" y="-1.5" width="3" height="3" maskUnits="userSpaceOnUse"><circle r="1.5" fill="url(#fall)"/></mask>')
    return f'<defs>{"".join(out)}</defs>' if out else ""


def light(cx, cy, r, kind, reach=0, spin="", halo=""):
    """The disc with its lamps, over a bloom that fades out at [reach]. `spin` turns the light and `halo` scales the bloom."""
    prefix, lamps = ("g", LAMPS) if kind == "gemini" else ("p", PLAIN_LAMP)
    turned = f'<g transform="rotate({REST_ANGLE})">' if kind == "gemini" else "<g>"

    def paint(size):
        return (turned + (f'<g class="{spin}">' if spin else "<g>") + f'<circle r="{size}" fill="{BASE[kind]}"/>'
                + "".join(f'<circle r="{size}" fill="url(#{prefix}{i})"/>' for i in range(len(lamps))) + "</g></g>")
    bloom = ""
    if reach:
        bloom = f'<g transform="scale({reach / r / 1.5:.3f})"><g{f""" class="{halo}" """ if halo else ""}><g mask="url(#bloom)">{paint(1.5)}</g></g></g>'
    return f'<g transform="translate({n(cx)} {n(cy)}) scale({n(r)})">{bloom}{paint(1)}</g>'


def icon(name, cx, cy, size, color):
    d = re.search(r'pathData="([^"]+)"', (DRAWABLE / f"ic_{name}.xml").read_text(encoding="utf-8"))[1]
    return f'<path transform="translate({n(cx - size / 2)} {n(cy - size / 2)}) scale({size / 960:.5f})" fill="{color}" d="{d}"/>'


def stroked(d, color, width, attrs=""):
    return f'<path d="{d}" fill="none" stroke="{color}" stroke-width="{n(width)}" stroke-linecap="round" stroke-linejoin="round" {attrs}/>'


def bubble(state, cx, cy, d):
    r, size, rest = d / 2, d * .56, d / 2 + 6
    shade = f'<circle transform="translate({n(cx)} {n(cy)}) scale({n(r)})" r=".86" fill="url(#shade)"/>'
    if state == "ready":
        return light(cx, cy, r, "gemini", rest) + shade + icon("mic", cx, cy, size, "#fff")
    if state == "setup":
        return (light(cx, cy, r, "off") + icon("mic", cx, cy, size, "#fff")
                + f'<circle cx="{n(cx + r * .7)}" cy="{n(cy - r * .7)}" r="{n(d * .13)}" fill="{BASE["yellow"]}"/>')
    if state == "recording":
        k = min((r + 19) * .7071, r + 8)
        return (light(cx, cy, r, "gemini", r + 22, "turn", "halo") + shade + icon("stop", cx, cy, size, "#fff")
                + f'<circle cx="{n(cx - k)}" cy="{n(cy - k)}" r="12.5" fill="#1B1C19" stroke="#5C5D59"/>' + icon("close", cx - k, cy - k, 16, "#fff"))
    if state == "transcribing":
        return light(cx, cy, r, "gemini", rest, "fast")
    if state == "done":
        return light(cx, cy, r, "teal", rest) + icon("check", cx, cy, size, INK)
    if state == "no-speech":
        return light(cx, cy, r, "yellow", rest) + icon("alert", cx, cy, size, INK)
    return light(cx, cy, r, "pink", rest) + icon("alert", cx, cy, size, "#fff")


def grown(level, r):
    """Scale of the bloom while recording: 45 % of its 22 dp margin in silence, all of it at full volume."""
    return f"transform:scale({(r + 22 * (.45 + .55 * level)) / (r + 22):.3f})"


# 110 to 270 degrees per second while recording, depending on the voice, and 400 while transcribing
TURN = "@keyframes turn{to{transform:rotate(360deg)}}.turn{animation:turn 2.4s linear infinite}.fast{animation:turn .9s linear infinite}"


# ---- Figure 1: a dictation ------------------------------------------------------------------------------------------

# (spoken word, syllables, kept, final text, pause afterwards in seconds)
SPEECH = [
    ("can", "can", True, "Can", 0), ("you", "you", True, "you", 0), ("send", "SEND", True, "send", 0), ("the", "the", True, "the", 0),
    ("quote", "QUOTE", True, "quote", .06), ("tomorrow", "to-MOR-row", False, None, .42), ("no", "NO", False, None, .08),
    ("sorry", "SOR-ry", False, None, .34), ("on", "on", True, "on", 0), ("Friday", "FRI-day", True, "Friday", .05),
    ("morning", "MOR-ning", True, "morning", 0),
]


def loudness(syllables, u):
    """Volume (0..1) at position u (0..1) of a word, with one peak per syllable and a louder stressed one."""
    parts = syllables.split("-")
    total, pos, level = sum(map(len, parts)), 0, 0
    for p in parts:
        mid, half = (pos + len(p) / 2) / total, len(p) / total * .62
        level = max(level, (1 if p.isupper() else .58) * math.exp(-((u - mid) / half) ** 2 * 1.9))
        pos += len(p)
    return level


def dictation(font, t, cfg):
    W, H, M = cfg["w"], cfg["h"], cfg["margin"]
    tl = Timeline(16)
    REC, SPEAK, TAP = .95, 1.35, .15

    # When each word is spoken
    times, now = [], SPEAK
    for word, syl, _, _, pause in SPEECH:
        dur = .115 * len(syl.split("-")) + .035 * len(word) * .5
        times.append((now, now + dur))
        now += dur + .05 + pause
    STOP = now + .35
    CUT = STOP + .95
    FLY = CUT + .75

    raw_size, end_size = cfg["raw"], cfg["final"]
    space = font.width("n n", raw_size) - 2 * font.width("n", raw_size)
    rnd = random.Random(7)
    bars, raws, strikes, levels = [], [], [], []
    raw_pos = {}
    for row, idx in enumerate(cfg["raw_rows"]):
        base, mid, half = cfg["raw_y"][row], cfg["wave_y"][row], cfg["wave_h"] / 2
        x, cut = M, []
        for i in idx:
            word, syl, keep, _, pause = SPEECH[i]
            wd = font.width(word, raw_size)
            raw_pos[i] = (x, base)
            a, b = times[i]
            gap = space if i != idx[-1] else 0
            count = max(1, round((wd + gap) / cfg["pitch"]))
            step, marks = (wd + gap) / count, []
            for j in range(count):
                u = j * step / wd
                v = loudness(syl, u) * rnd.uniform(.72, 1) if u < 1 else 0
                h = max(.01, v * half)
                delay = min(9, round(10 * u * (b - a) / .05 / 10))
                marks.append(f'<path class="g{i}" style="animation-delay:{n(delay * .05)}s" d="M{n(x + j * step + 1.5)} {n(mid - h)}V{n(mid + h)}"/>')
            tl.add(f"g{i}", [(0, "transform:scaleY(0);opacity:0"), (a - .01, "transform:scaleY(0);opacity:0"),
                             (a, "transform:scaleY(0);opacity:1", EMPHASIZED), (a + .22, "transform:none;opacity:1"),
                             (15.4, "transform:none;opacity:1"), (15.5, "transform:scaleY(0);opacity:0"),
                             (16, "transform:scaleY(0);opacity:0")])
            dim = "" if keep else ' class="cut"'
            bars.append(f'<g{dim}><g style="transform-origin:0 {n(mid)}px" class="wave">{"".join(marks)}</g></g>')
            raws.append(f'<g{dim}>{font.path(word, x, base, raw_size, attrs=f"""class="w{i}" """)}</g>')
            tl.add(f"w{i}", [(0, "opacity:0"), (a, "opacity:0"), (a + .16, "opacity:1"), (16, "opacity:1")])
            if not keep:
                cut += [x, x + wd]
            x += wd + space
        if cut:
            y = base - raw_size * .27
            strikes.append((min(cut) - 2, max(cut) + 2, y))
    tl.add("cut", [(0, "opacity:1"), (CUT, "opacity:1", EMPHASIZED), (CUT + .45, "opacity:.6"), (16, "opacity:.6")], "opacity:.6")
    marks = []
    for k, (a, b, y) in enumerate(strikes):
        s = CUT + .22 * k
        marks.append(f'<path class="s{k}" pathLength="1" d="M{n(a)} {n(y)}H{n(b)}"/>')
        tl.add(f"s{k}", [(0, "stroke-dashoffset:1;opacity:0"), (s, "stroke-dashoffset:1;opacity:0"), (s + .01, "stroke-dashoffset:1;opacity:1", EMPHASIZED),
                         (s + .4, "stroke-dashoffset:0;opacity:1"), (16, "stroke-dashoffset:0;opacity:1")])

    # The words that stay move down to their place in the final text
    weight, k = 480, raw_size / end_size
    end_space = font.width("n n", end_size, weight) - 2 * font.width("n", end_size, weight)
    flights, order = [], 0
    for row, idx in enumerate(cfg["final_rows"]):
        x, y = M, cfg["final_y"][row]
        for i in idx:
            word, _, _, end, _ = SPEECH[i]
            rx, ry = raw_pos[i]
            at = FLY + order * .045
            order += 1
            start = f"transform:translate({n(rx - k * x)}px,{n(ry - k * y)}px) scale({k:.4f})"
            tl.add(f"f{i}", [(0, f"{start};opacity:0;fill:{t['text2']}"), (at - .01, f"{start};opacity:0;fill:{t['text2']}"),
                             (at, f"{start};opacity:1;fill:{t['text2']}", EMPHASIZED), (at + .8, f"transform:none;opacity:1;fill:{t['text']}"),
                             (16, f"transform:none;opacity:1;fill:{t['text']}")])
            wd = font.width(end, end_size, weight)
            inner = font.path(end, x, y, end_size, weight, attrs='class="cap"' if end != word else "")
            if end != word:
                inner += font.path(word, x, y, end_size, weight, attrs='class="low"')
            flights.append(f'<g class="f{i}">{inner}</g>')
            x += wd + end_space
        last = (x - end_space, y)
    WRITTEN = FLY + order * .045 + .55
    tl.add("cap", [(0, "opacity:0"), (FLY + .25, "opacity:0"), (FLY + .4, "opacity:1"), (16, "opacity:1")])
    tl.add("low", [(0, "opacity:1"), (FLY + .25, "opacity:1"), (FLY + .4, "opacity:0"), (16, "opacity:0")], "opacity:0")
    dot = font.path("?", last[0], last[1], end_size, weight, attrs=f'class="dot" fill="{t["text"]}"')
    tl.add("dot", [(0, "opacity:0"), (WRITTEN - .1, "opacity:0"), (WRITTEN, "opacity:1"), (16, "opacity:1")])
    tl.show("c0", [(0, FLY - .1)], .01)
    tl.add("c1", [(0, "opacity:0"), (WRITTEN, "opacity:0"), (WRITTEN + .01, "opacity:1"), (16, "opacity:1")])

    def caret(cls, x, y):
        return (f'<g class="{cls}"><rect class="blink" x="{n(x)}" y="{n(y - end_size * .84)}" width="2" height="{n(end_size * 1.08)}" rx="1" fill="{t["accent"]}"/></g>')
    carets = caret("c0", M, cfg["final_y"][0]) + caret("c1", last[0] + font.width("?", end_size, weight) + 3, last[1])

    # The bubble changes state with each tap
    d, (bx, by) = 56, cfg["bubble"]
    for lv in range(int((STOP - REC) * 10)):
        at, level = REC + lv / 10, 0
        for (a, b), (_, syl, *_r) in zip(times, SPEECH):
            if a <= at < b:
                level = loudness(syl, (at - a) / (b - a))
        levels.append((at, level))
    smooth, frames = 0, [(0, grown(0, d / 2))]
    for at, level in levels:
        smooth = level if level >= smooth else smooth * .6 + level * .4
        frames.append((at, grown(smooth, d / 2)))
    tl.add("halo", frames + [(STOP, grown(0, d / 2)), (16, grown(0, d / 2))], grown(.4, d / 2))
    DONE = WRITTEN + 1.1
    tl.add("b0", [(0, "opacity:1"), (REC, "opacity:1"), (REC + .08, "opacity:0"), (DONE, "opacity:0"), (DONE + .08, "opacity:1"), (16, "opacity:1")])
    tl.show("b1", [(REC, STOP)], .08)
    tl.show("b2", [(STOP, WRITTEN)], .08)
    tl.show("b3", [(WRITTEN, DONE)], .08)
    tl.add("tap", [(0, "opacity:0;transform:scale(.7)")] + [f for at in (REC, STOP) for f in (
        (at - TAP - .2, "opacity:0;transform:scale(1.25)", EMPHASIZED), (at - .03, "opacity:.34;transform:scale(.8)"),
        (at + .08, "opacity:.34;transform:scale(.8)", EMPHASIZED), (at + .42, "opacity:0;transform:scale(1.2)"))]
        + [(16, "opacity:0;transform:scale(.7)")], "opacity:0")
    bubbles = "".join(f'<g class="b{i}">{bubble(s, bx, by, d)}</g>'
                      for i, s in enumerate(("ready", "recording", "transcribing", "done")))
    bubbles += f'<circle class="tap" cx="{n(bx)}" cy="{n(by)}" r="25" fill="{t["touch"]}" style="transform-origin:{n(bx)}px {n(by)}px"/>'

    # Keyboard, cut by the lower edge. The bubble sits on its toolbar, where the keyboard has its own microphone
    top = cfg["kb_top"]
    strip = "".join(f"M{n(x)} {n(by - 11)}v22" for x in cfg["strip"])
    ky, kh, gap, side = cfg["kb_y"], cfg["key_h"], cfg["key_gap"], cfg["key_side"]
    kw = (W - 2 * side - 9 * gap) / 10
    keys, letters = [], []
    for r, row in enumerate(("qwertyuiop", "asdfghjkl")):
        for c, ch in enumerate(row):
            x, y = side + (c + (10 - len(row)) / 2) * (kw + gap), ky + 12 + r * (kh + gap + 2)
            keys.append(f'<rect x="{n(x)}" y="{n(y)}" width="{n(kw)}" height="{n(kh)}" rx="{cfg["key_r"]}"/>')
            letters.append(font.path(ch, x + kw / 2, y + kh / 2 + 6, 19, anchor="middle"))

    tl.add("all", [(0, "opacity:1"), (14.9, "opacity:1"), (15.35, "opacity:0"), (15.99, "opacity:0"), (16, "opacity:1")])
    css = (BOTH_CSS + TURN + "@keyframes blink{0%,49%{opacity:1}50%,to{opacity:0}}.blink{animation:blink 1.06s step-end infinite}"
           f".wave path{{fill:none;stroke:{t['accent']};stroke-width:3;stroke-linecap:round;transform-origin:inherit}}" + "".join(tl.css))
    return svg(W, H, "A dictation, from speech to typed text", css, (
        f'<clipPath id="p"><rect width="{W}" height="{H}" rx="{cfg["r"]}"/></clipPath><g clip-path="url(#p)">'
        f'<rect width="{W}" height="{H}" fill="{t["bg"]}"/><rect y="{top}" width="{W}" height="{H - top}" fill="{t["kb"]}"/>'
        f'<path d="{strip}" stroke="{t["key"]}" stroke-width="2" stroke-linecap="round"/>'
        f'<g fill="{t["key"]}">{"".join(keys)}</g><g fill="{t["text2"]}">{"".join(letters)}</g>'
        f'<g class="all">{"".join(bars)}<g fill="{t["text2"]}">{"".join(raws)}</g>'
        f'<g fill="none" stroke="{t["text2"]}" stroke-width="1.6" stroke-dasharray="1">{"".join(marks)}</g>'
        f'<g fill="{t["text"]}">{"".join(flights)}</g>{dot}{carets}</g>{bubbles}</g>'))


DICTATION = {
    "dictation": dict(w=880, h=404, margin=44, r=28, raw=25.4, final=33, pitch=6,
                      raw_rows=[range(11)], raw_y=[142], wave_y=[78], wave_h=64,
                      final_rows=[[0, 1, 2, 3, 4, 8, 9, 10]], final_y=[214],
                      bubble=(830, 274), kb_top=240, strip=(280, 530), kb_y=306, key_h=46, key_gap=8, key_side=16, key_r=9),
    "dictation-mobile": dict(w=360, h=432, margin=22, r=24, raw=18.6, final=27, pitch=5.4,
                             raw_rows=[range(0, 5), range(5, 11)], raw_y=[82, 158], wave_y=[42, 118], wave_h=38,
                             final_rows=[[0, 1, 2, 3, 4], [8, 9, 10]], final_y=[214, 250],
                             bubble=(326, 305), kb_top=273, strip=(100, 194), kb_y=336, key_h=44, key_gap=5, key_side=6, key_r=7),
}


# ---- Figure 2: the path of the audio --------------------------------------------------------------------------------

def tile(cx, cy, d, t, glyph, solid=False):
    if glyph == "mic":
        return bubble("ready", cx, cy, d)
    fill, ink = (t["accent"], t["on_accent"]) if solid else (t["card"], t["accent"])
    u = d / 56
    art = {
        "wave": lambda: stroked("".join(f"M{n(cx + x * u)} {n(cy - h * u)}v{n(2 * h * u)}" for x, h in ((-14, 3), (-7, 9), (0, 14), (7, 7), (14, 3))), ink, 3.6 * u),
        "refine": lambda: stroked(f"M{n(cx - 13 * u)} {n(cy - 9 * u)}h{n(26 * u)}M{n(cx - 13 * u)} {n(cy + 9 * u)}h{n(16 * u)}", ink, 3.6 * u)
        + stroked(f"M{n(cx - 13 * u)} {n(cy)}h{n(9 * u)}M{n(cx + 3 * u)} {n(cy)}h{n(10 * u)}", ink, 3.6 * u, 'opacity=".45"'),
        "field": lambda: stroked(f"M{n(cx - 6 * u)} {n(cy - 14 * u)}h{n(12 * u)}M{n(cx)} {n(cy - 14 * u)}v{n(28 * u)}M{n(cx - 6 * u)} {n(cy + 14 * u)}h{n(12 * u)}", ink, 3.6 * u),
    }[glyph]()
    return f'<circle cx="{n(cx)}" cy="{n(cy)}" r="{n(d / 2)}" fill="{fill}"/>{art}'


def journey(font, t, cfg):
    """Three possible routes, lit in turn on the same map."""
    W, H = cfg["w"], cfg["h"]
    tl = Timeline(15)
    rails = "".join(f'<path d="{d}"/>' for d in cfg["rails"])
    lit = []
    for i, d in enumerate(cfg["routes"]):
        a = .6 + 5 * i
        lit.append(f'<path class="r{i}" pathLength="1" d="{d}"/>')
        frames = [(a, "stroke-dashoffset:1;opacity:1", "cubic-bezier(.45,0,.25,1)"), (a + 2.4, "stroke-dashoffset:0;opacity:1"),
                  (a + 3.9, "stroke-dashoffset:0;opacity:1"), (a + 4.3, "stroke-dashoffset:0;opacity:0"), (15, "stroke-dashoffset:1;opacity:0")]
        tl.add(f"r{i}", [(0, "stroke-dashoffset:1;opacity:0"), (a - .01, "stroke-dashoffset:1;opacity:0")] + frames, "" if i == 0 else "opacity:0")
    tiles = "".join(tile(x, y, d, t, g, g == "field") for x, y, d, g in cfg["tiles"])
    text = "".join(font.path(s, x, y, size, 500 if strong else 400, anchor, f'fill="{t["text" if strong else "text2"]}"')
                   for s, x, y, size, strong, anchor in cfg["labels"])
    return svg(W, H, "The path of a dictation", BOTH_CSS + "".join(tl.css), (
        f'<rect width="{W}" height="{H}" rx="{cfg["r"]}" fill="{t["bg"]}"/>'
        f'<g fill="none" stroke="{t["line"]}" stroke-width="3" stroke-linecap="round" stroke-linejoin="round">{rails}</g>'
        f'<g fill="none" stroke="{t["accent"]}" stroke-width="5" stroke-linejoin="round" stroke-dasharray="1">{"".join(lit)}</g>'
        f"{tiles}{text}"))


def wide():
    y, xs = 196, (96, 316, 564, 784)
    a, b, c, d = xs
    up = 78
    turbo_out = f"M{b} {y}V{up}"
    turbo_in = f"H{b + 74}Q{b + 98} {up} {b + 98} {up + 24}V{y - 24}Q{b + 98} {y} {b + 122} {y}"
    skip = f"Q{c - 78} {y} {c - 78} {y - 24}V{up + 24 + 26}Q{c - 78} {up + 26} {c - 54} {up + 26}H{c + 54}Q{c + 78} {up + 26} {c + 78} {up + 50}V{y - 24}Q{c + 78} {y} {c + 102} {y}"
    return dict(w=880, h=300, r=28,
                rails=[f"M{a} {y}H{d}", turbo_out + turbo_in, f"M{c - 102} {y}" + skip],
                routes=[f"M{a} {y}H{d}", f"M{a} {y}H{b}V{up}{turbo_in}H{d}", f"M{a} {y}H{c - 102}{skip}H{d}"],
                tiles=[(a, y, 56, "mic"), (b, y, 56, "wave"), (b, up, 44, "wave"), (c, y, 56, "refine"), (d, y, 56, "field")],
                labels=[("Microphone", a, 250, 16, 1, "middle"), ("AAC, 16 kHz, mono", a, 271, 13.5, 0, "middle"),
                        ("Whisper large v3", b, 250, 16, 1, "middle"), ("transcribes the audio", b, 271, 13.5, 0, "middle"),
                        ("gpt-oss-20b", c, 250, 16, 1, "middle"), ("cleans up the text", c, 271, 13.5, 0, "middle"),
                        ("Text field", d, 250, 16, 1, "middle"), ("the result is typed", d, 271, 13.5, 0, "middle"),
                        ("Whisper large v3 turbo", b, 42, 16, 1, "middle"),
                        ("error 429,", b - 14, 134, 13.5, 0, "end"), ("404 or 5xx", b - 14, 151, 13.5, 0, "end"),
                        ("up to 4 words", c, up + 14, 13.5, 0, "middle")])


def tall():
    x, side, tx = 52, 116, 164
    a, b, u, c, d = 54, 178, 262, 390, 514
    turbo = f"V{b + 36}Q{x} {b + 52} {x + 16} {b + 52}H{side - 16}Q{side} {b + 52} {side} {b + 68}V{u + 34}Q{side} {u + 50} {side - 16} {u + 50}H{x + 16}Q{x} {u + 50} {x} {u + 66}"
    skip = f"V{c - 58}Q{x} {c - 42} {x + 16} {c - 42}H{side - 16}Q{side} {c - 42} {side} {c - 26}V{c + 42}Q{side} {c + 58} {side - 16} {c + 58}H{x + 16}Q{x} {c + 58} {x} {c + 74}"
    return dict(w=360, h=568, r=24,
                rails=[f"M{x} {a}V{d}", f"M{x} {b}" + turbo, f"M{x} {c - 60}" + skip],
                routes=[f"M{x} {a}V{d}", f"M{x} {a}{turbo}V{d}", f"M{x} {a}{skip}V{d}"],
                tiles=[(x, a, 52, "mic"), (x, b, 52, "wave"), (side, u, 40, "wave"), (x, c, 52, "refine"), (x, d, 52, "field")],
                labels=[("Microphone", tx, a - 2, 16.5, 1, "start"), ("AAC, 16 kHz, mono", tx, a + 18, 14, 0, "start"),
                        ("Whisper large v3", tx, b - 2, 16.5, 1, "start"), ("transcribes the audio", tx, b + 18, 14, 0, "start"),
                        ("Whisper large v3 turbo", tx, u - 2, 16.5, 1, "start"), ("on error 429, 404 or 5xx", tx, u + 18, 14, 0, "start"),
                        ("gpt-oss-20b", tx, c - 14, 16.5, 1, "start"), ("cleans up the text if it", tx, c + 6, 14, 0, "start"),
                        ("has more than 4 words", tx, c + 25, 14, 0, "start"),
                        ("Text field", tx, d - 2, 16.5, 1, "start"), ("the result is typed", tx, d + 18, 14, 0, "start")])


# ---- Bubble states --------------------------------------------------------------------------------------------------

STATES = {"ready": "Ready", "recording": "Recording", "transcribing": "Transcribing", "done": "Text typed",
          "no-speech": "No speech", "error": "Error", "setup": "Not set up"}


def state_icon(state):
    tl = Timeline(3.2)
    levels = [.1, .7, .35, .9, .5, .2, .75, .4, .05, .05, .6, .95, .55, .3, .8, .25]
    tl.add("halo", [(i * .2, grown(v, 28)) for i, v in enumerate(levels + levels[:1])], grown(.4, 28))
    css = {"recording": TURN + "".join(tl.css), "transcribing": TURN}.get(state, "")
    h = 104 if state == "recording" else 70  # only the bloom and the cross need the full height
    return svg(104, h, STATES[state], css, bubble(state, 52, h / 2, 56))


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    font = Type(sys.argv[1])
    files = {name: dictation(font, BOTH, cfg) for name, cfg in DICTATION.items()}
    files |= {"journey": journey(font, BOTH, wide()), "journey-mobile": journey(font, BOTH, tall())}
    files |= {f"bubble-{s}": state_icon(s) for s in STATES}
    for name, content in files.items():
        (OUT / f"{name}.svg").write_text(content, encoding="utf-8")
        print(f"{name}.svg  {len(content.encode()) / 1024:.1f} kB")


if __name__ == "__main__":
    main()

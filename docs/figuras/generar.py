#!/usr/bin/env python3
"""Genera las figuras SVG del README.

    pip install fonttools uharfbuzz
    python docs/figuras/generar.py GoogleSansFlex.ttf

La letra es Google Sans Flex (licencia OFL, https://fonts.google.com/specimen/Google+Sans+Flex). El texto se
convierte en trazados porque un SVG dentro de <img> no puede cargar tipografías.

Los colores salen de res/values/colors.xml y res/values-night/colors.xml. La burbuja repite las proporciones de
BubbleView.kt y las luces de Drop.kt, y sus iconos se leen de res/drawable. Sin animación, cada figura muestra su estado final completo. Eso es lo que ve quien tiene activada
la reducción de movimiento.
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
DRAWABLE = OUT.parent.parent / "android/app/src/main/res/drawable"

THEMES = {
    "oscuro": dict(bg="#191A17", kb="#1D1E1B", key="#2C2E29", text="#E6E5E0", text2="#ACABA6", accent="#C4C8BA",
                   on_accent="#3D4237", card="#2B2D28", rim="#000000", line="#55564F", rec="#DE3730", badge="#1B1C19",
                   amber="#E9B95C", warn="#ED7F64", touch="#FFFFFF"),
    "claro": dict(bg="#F0EEE9", kb="#E0E0D8", key="#FFFFFF", text="#32332F", text2="#5F5F5B", accent="#5B6055",
                  on_accent="#F6F9EB", card="#FFFFFF", rim="#FFFFFF", line="#B3B2AD", rec="#DE3730", badge="#1B1C19",
                  amber="#855300", warn="#9E422C", touch="#32332F"),
}



def luminance(color):
    c = [int(color[i:i + 2], 16) / 255 for i in (1, 3, 5)]
    return sum(k * (v / 12.92 if v <= .04045 else ((v + .055) / 1.055) ** 2.4) for k, v in zip((.2126, .7152, .0722), c))


for _t in THEMES.values():
    # Brillo de cada bola (el cristal oscuro refleja más, así que lleva menos) y relieve de cada icono.
    _t |= {f"s_{k}": f"{.45 + .55 * luminance(_t[k]):.2f}" for k in ("accent", "card", "rec", "badge", "amber")}
    _t |= {f"k_{k}": "rgba(0,0,0,.35)" if luminance(_t[k]) > .4 else "rgba(255,255,255,.45)" for k in ("on_accent", "accent", "amber", "warn")}

# Las figuras grandes llevan los dos temas en el mismo archivo. En el README, <picture> elige solo por ancho, porque
# cuando alguien fija el tema en su cuenta GitHub anula el resto de la condición de las fuentes con prefers-color-scheme.
BOTH = {name: f"var(--{name})" for name in THEMES["claro"]}
BOTH_CSS = ":root{%s}@media (prefers-color-scheme:dark){:root{%s}}" % tuple(
    ";".join(f"--{k}:{v}" for k, v in THEMES[theme].items()) for theme in ("claro", "oscuro"))

EMPHASIZED = "cubic-bezier(.2,0,0,1)"


def n(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


# ---- Texto --------------------------------------------------------------------------------------------------------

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


# ---- Línea de tiempo ----------------------------------------------------------------------------------------------

class Timeline:
    """Todas las animaciones de una figura comparten duración, así que no se desincronizan al repetirse."""

    def __init__(self, total):
        self.total = total
        self.css = []

    def add(self, name, frames, base=""):
        """frames = [(segundo, css, curva hasta el fotograma siguiente)]"""
        out = []
        for frame in frames:
            t, css, ease = (*frame, None)[:3]
            out.append(f"{n(100 * t / self.total)}%{{{css}{f';animation-timing-function:{ease}' if ease else ''}}}")
        self.css.append(f"@keyframes {name}{{{''.join(out)}}}")
        self.css.append(f".{name}{{{base}{';' if base else ''}animation:{name} {n(self.total)}s linear infinite both}}")

    def show(self, name, spans, fade=.12, hidden_base=True):
        """Visible solo en los intervalos indicados."""
        frames, on_at_start = [], spans[0][0] <= 0
        frames.append((0, f"opacity:{int(on_at_start)}"))
        for a, b in spans:
            if a > 0:
                frames += [(a, "opacity:0"), (a + fade, "opacity:1")]
            if b < self.total:
                frames += [(b, "opacity:1"), (b + fade, "opacity:0")]
        frames.append((self.total, f"opacity:{int(spans[-1][1] >= self.total)}"))
        self.add(name, frames, "opacity:0" if hidden_base else "")


def svg(w, h, title, css, body, t):
    body = lights(sorted(set(re.findall(r"#b-(\w+)", body))), t) + body
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {n(w)} {n(h)}" width="{n(w)}" height="{n(h)}" role="img">'
            f"<title>{title}</title><style>{css}"
            "@media (prefers-reduced-motion:reduce){*{animation:none!important}}</style>"
            f"{body}</svg>\n")


# ---- Burbuja, con las medidas de BubbleView.kt ----------------------------------------------------------------------

def arc(cx, cy, r, start, sweep):
    p = [(cx + r * math.cos(math.radians(a)), cy + r * math.sin(math.radians(a))) for a in (start, start + sweep)]
    return f"M{n(p[0][0])} {n(p[0][1])}A{n(r)} {n(r)} 0 {int(sweep > 180)} 1 {n(p[1][0])} {n(p[1][1])}"


def crescent():
    """Lo que queda del círculo de radio 0,86 al quitarle otro de 0,88 desplazado abajo y a la derecha."""
    r1, r2, dx, dy = .86, .88, .09, .17
    q = math.hypot(dx, dy)
    a = (r1 ** 2 - r2 ** 2 + q ** 2) / (2 * q)
    h = math.sqrt(r1 ** 2 - a ** 2)
    ux, uy = dx / q, dy / q
    p = [(a * ux - s * h * uy, a * uy + s * h * ux) for s in (1, -1)]
    return f"M{p[0][0]:.3f} {p[0][1]:.3f}A{r1} {r1} 0 1 1 {p[1][0]:.3f} {p[1][1]:.3f}A{r2} {r2} 0 0 0 {p[0][0]:.3f} {p[0][1]:.3f}z"


CRESCENT = crescent()


def lights(keys, t):
    """Degradados y desenfoques de Drop.kt, en unidades del radio de la bola."""
    if not keys:
        return ""
    def stop(at, color, k, shine=""):
        return f'<stop offset="{at}" stop-color="{color}" style="stop-opacity:{f"calc({k}*{shine})" if shine else k}"/>'
    units = 'gradientUnits="userSpaceOnUse"'
    out = [f'<radialGradient id="g" {units} cx=".3" cy=".86" r=".95">{stop(0, "#fff", .19)}{stop(1, "#fff", 0)}</radialGradient>'
           '<filter id="sh" x="-.3" y="-.3" width="1.6" height="1.6"><feGaussianBlur stdDeviation=".075"/></filter>'
           '<filter id="so" x="-.3" y="-.3" width="1.6" height="1.6"><feGaussianBlur stdDeviation=".045"/></filter>']
    for k in keys:
        s = t[f"s_{k}"]
        out.append(f'<radialGradient id="b-{k}" {units} cx="-.34" cy="-.46" r="1.75">{stop(0, "#fff", .52, s)}{stop(.5, "#fff", 0)}{stop(.5, "#000", 0)}{stop(1, "#000", .4)}</radialGradient>'
                   f'<linearGradient id="e-{k}" {units} x1="-.5" y1="-1" x2=".5" y2="1">{stop(0, "#fff", .95, s)}{stop(.38, "#fff", .1)}{stop(.66, "#fff", .03)}{stop(1, "#fff", .45, s)}</linearGradient>'
                   f'<linearGradient id="m-{k}" {units} x1="-.45" y1="-1" x2=".1" y2=".1">{stop(0, "#fff", .75, s)}{stop(1, "#fff", 0)}</linearGradient>')
    return f'<defs>{"".join(out)}</defs>'


def drop(cx, cy, r, key, t, outline):
    w = .9 / r
    return (f'<g transform="translate({n(cx)} {n(cy)}) scale({n(r)})"><circle cy="{1.6 / r:.3f}" r="{1 - .5 / r:.3f}" fill-opacity=".44" filter="url(#sh)"/>'
            f'<circle r="{1 + .8 / r:.3f}" fill="{outline}" fill-opacity=".55"/><circle r="1" fill="{t[key]}"/><circle r="1" fill="url(#b-{key})"/>'
            f'<circle r="1" fill="url(#g)"/><circle r="{1 - w / 2:.3f}" fill="none" stroke="url(#e-{key})" stroke-width="{w:.3f}"/>'
            f'<path d="{CRESCENT}" fill="url(#m-{key})" filter="url(#so)"/></g>')


def icon(name, cx, cy, size, color, relief):
    d = re.search(r'pathData="([^"]+)"', (DRAWABLE / f"ic_{name}.xml").read_text(encoding="utf-8"))[1]
    return "".join(f'<path transform="translate({n(cx - size / 2)} {n(cy - size / 2 + dy)}) scale({size / 960:.5f})" fill="{c}" d="{d}"/>'
                   for dy, c in ((.7, relief), (0, color)))


def stroked(d, color, width, attrs=""):
    return f'<path d="{d}" fill="none" stroke="{color}" stroke-width="{n(width)}" stroke-linecap="round" stroke-linejoin="round" {attrs}/>'


def bubble(state, cx, cy, d, t, spin="", halo=""):
    r, g, size = d / 2, d * .075, d * .56
    if state == "lista":
        return drop(cx, cy, r, "accent", t, t["rim"]) + icon("mic", cx, cy, size, t["on_accent"], t["k_on_accent"])
    if state == "configurar":
        return (drop(cx, cy, r, "card", t, t["accent"]) + icon("mic", cx, cy, size, t["accent"], t["k_accent"])
                + drop(cx + r * .7, cy - r * .7, d * .13, "amber", t, t["card"]))
    if state == "grabando":
        k = min((r + 19) * .7071, r + 8)
        dark = "rgba(0,0,0,.35)"
        return (f'<circle class="{halo}" cx="{n(cx)}" cy="{n(cy)}" r="{n(r + 20)}" fill="{t["rec"]}" fill-opacity=".28" style="transform-origin:{n(cx)}px {n(cy)}px"/>'
                + drop(cx, cy, r, "rec", t, "#fff") + icon("stop", cx, cy, size, "#fff", dark)
                + drop(cx - k, cy - k, 13, "badge", t, "#fff") + icon("close", cx - k, cy - k, 16, "#fff", dark))
    if state == "transcribiendo":
        return (drop(cx, cy, r, "card", t, t["accent"])
                + f'<circle cx="{n(cx)}" cy="{n(cy)}" r="{n(r * .46)}" fill="none" stroke="{t["accent"]}" stroke-opacity=".22" stroke-width="{n(g)}"/>'
                + stroked(arc(cx, cy, r * .46, 0, 100), t["accent"], g, f'class="{spin}" style="transform-origin:{n(cx)}px {n(cy)}px"'))
    if state == "escrito":
        return drop(cx, cy, r, "accent", t, t["rim"]) + icon("check", cx, cy, size, t["on_accent"], t["k_on_accent"])
    c = "amber" if state == "sin-voz" else "warn"
    return drop(cx, cy, r, "card", t, t[c]) + icon("alert", cx, cy, size, t[c], t[f"k_{c}"])


SPIN = "@keyframes spin{to{transform:rotate(360deg)}}.spin{animation:spin .96s steps(12) infinite}"  # 30° cada 80 ms


# ---- Figura 1: un dictado -------------------------------------------------------------------------------------------

# (palabra hablada, sílabas, se queda, texto final, pausa posterior en segundos)
SPEECH = [
    ("te", "te", True, "Te", 0), ("mando", "man-DO", True, "mando", 0), ("el", "el", True, "el", 0),
    ("presupuesto", "pre-su-PUES-to", True, "presupuesto", .06), ("mañana", "ma-ÑA-na", False, None, .42),
    ("no", "NO", False, None, .08), ("perdón", "per-DÓN", False, None, .34), ("pasado", "pa-SA-do", True, "pasado", 0),
    ("mañana", "ma-ÑA-na", True, "mañana", .05), ("a", "a", True, "a", 0), ("primera", "pri-ME-ra", True, "primera", 0),
    ("hora", "HO-ra", True, "hora", 0),
]


def loudness(syllables, u):
    """Volumen (0..1) en la posición u (0..1) de una palabra, con un pico por sílaba y más fuerte en la tónica."""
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

    # Cuándo se dice cada palabra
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

    # Las palabras que se quedan bajan a su sitio en el texto final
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
    dot = font.path(".", last[0], last[1], end_size, weight, attrs=f'class="dot" fill="{t["text"]}"')
    tl.add("dot", [(0, "opacity:0"), (WRITTEN - .1, "opacity:0"), (WRITTEN, "opacity:1"), (16, "opacity:1")])
    tl.show("c0", [(0, FLY - .1)], .01)
    tl.add("c1", [(0, "opacity:0"), (WRITTEN, "opacity:0"), (WRITTEN + .01, "opacity:1"), (16, "opacity:1")])

    def caret(cls, x, y):
        return (f'<g class="{cls}"><rect class="blink" x="{n(x)}" y="{n(y - end_size * .84)}" width="2" height="{n(end_size * 1.08)}" rx="1" fill="{t["accent"]}"/></g>')
    carets = caret("c0", M, cfg["final_y"][0]) + caret("c1", last[0] + font.width(".", end_size, weight) + 3, last[1])

    # La burbuja cambia de estado con cada toque
    d, (bx, by) = 56, cfg["bubble"]
    for lv in range(int((STOP - REC) * 10)):
        at, level = REC + lv / 10, 0
        for (a, b), (_, syl, *_r) in zip(times, SPEECH):
            if a <= at < b:
                level = loudness(syl, (at - a) / (b - a))
        levels.append((at, level))
    smooth, frames, peak = 0, [(0, "transform:scale(.6)")], d / 2 + 20
    for at, level in levels:
        smooth = level if level >= smooth else smooth * .6 + level * .4
        frames.append((at, f"transform:scale({(d / 2 + 4 + smooth * 16) / peak:.3f})"))
    tl.add("halo", frames + [(STOP, "transform:scale(.6)"), (16, "transform:scale(.6)")], "transform:scale(.8)")
    DONE = WRITTEN + 1.1
    tl.add("b0", [(0, "opacity:1"), (REC, "opacity:1"), (REC + .08, "opacity:0"), (DONE, "opacity:0"), (DONE + .08, "opacity:1"), (16, "opacity:1")])
    tl.show("b1", [(REC, STOP)], .08)
    tl.show("b2", [(STOP, WRITTEN)], .08)
    tl.show("b3", [(WRITTEN, DONE)], .08)
    tl.add("tap", [(0, "opacity:0;transform:scale(.7)")] + [f for at in (REC, STOP) for f in (
        (at - TAP - .2, "opacity:0;transform:scale(1.25)", EMPHASIZED), (at - .03, "opacity:.34;transform:scale(.8)"),
        (at + .08, "opacity:.34;transform:scale(.8)", EMPHASIZED), (at + .42, "opacity:0;transform:scale(1.2)"))]
        + [(16, "opacity:0;transform:scale(.7)")], "opacity:0")
    bubbles = "".join(f'<g class="b{i}">{bubble(s, bx, by, d, t, "spin", "halo")}</g>'
                      for i, s in enumerate(("lista", "grabando", "transcribiendo", "escrito")))
    bubbles += f'<circle class="tap" cx="{n(bx)}" cy="{n(by)}" r="25" fill="{t["touch"]}" style="transform-origin:{n(bx)}px {n(by)}px"/>'

    # Teclado, cortado por el borde inferior
    ky, kh, gap, side = cfg["kb_y"], cfg["key_h"], cfg["key_gap"], cfg["key_side"]
    kw = (W - 2 * side - 9 * gap) / 10
    keys, letters = [], []
    for r, row in enumerate(("qwertyuiop", "asdfghjklñ")):
        for c, ch in enumerate(row):
            x, y = side + c * (kw + gap), ky + 12 + r * (kh + gap + 2)
            keys.append(f'<rect x="{n(x)}" y="{n(y)}" width="{n(kw)}" height="{n(kh)}" rx="{cfg["key_r"]}"/>')
            letters.append(font.path(ch, x + kw / 2, y + kh / 2 + 6, 19, anchor="middle"))

    tl.add("all", [(0, "opacity:1"), (14.9, "opacity:1"), (15.35, "opacity:0"), (15.99, "opacity:0"), (16, "opacity:1")])
    css = (BOTH_CSS + SPIN + "@keyframes blink{0%,49%{opacity:1}50%,to{opacity:0}}.blink{animation:blink 1.06s step-end infinite}"
           f".wave path{{fill:none;stroke:{t['accent']};stroke-width:3;stroke-linecap:round;transform-origin:inherit}}" + "".join(tl.css))
    return svg(W, H, "Un dictado, de la voz al texto escrito", css, (
        f'<clipPath id="p"><rect width="{W}" height="{H}" rx="{cfg["r"]}"/></clipPath><g clip-path="url(#p)">'
        f'<rect width="{W}" height="{H}" fill="{t["bg"]}"/><rect y="{ky}" width="{W}" height="{H - ky}" fill="{t["kb"]}"/>'
        f'<g fill="{t["key"]}">{"".join(keys)}</g><g fill="{t["text2"]}">{"".join(letters)}</g>'
        f'<g class="all">{"".join(bars)}<g fill="{t["text2"]}">{"".join(raws)}</g>'
        f'<g fill="none" stroke="{t["text2"]}" stroke-width="1.6" stroke-dasharray="1">{"".join(marks)}</g>'
        f'<g fill="{t["text"]}">{"".join(flights)}</g>{dot}{carets}</g>{bubbles}</g>'), t)


DICTATION = {
    "dictado": dict(w=880, h=404, margin=44, r=28, raw=23.4, final=30.3, pitch=6,
                    raw_rows=[range(12)], raw_y=[142], wave_y=[78], wave_h=64,
                    final_rows=[[0, 1, 2, 3, 7, 8, 9, 10, 11]], final_y=[212],
                    bubble=(808, 262), kb_y=306, key_h=46, key_gap=8, key_side=16, key_r=9),
    "dictado-movil": dict(w=360, h=452, margin=22, r=24, raw=18.2, final=26, pitch=5.4,
                          raw_rows=[range(0, 6), range(6, 12)], raw_y=[82, 158], wave_y=[42, 118], wave_h=38,
                          final_rows=[[0, 1, 2, 3], [7, 8, 9, 10], [11]], final_y=[212, 246, 280],
                          bubble=(312, 312), kb_y=356, key_h=44, key_gap=5, key_side=6, key_r=7),
}


# ---- Figura 2: recorrido del audio ----------------------------------------------------------------------------------

def tile(cx, cy, d, t, glyph, solid=False):
    if glyph == "mic":
        return bubble("lista", cx, cy, d, t)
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
    """Tres recorridos posibles, iluminados por turnos sobre el mismo plano."""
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
    return svg(W, H, "Recorrido de un dictado", BOTH_CSS + "".join(tl.css), (
        f'<rect width="{W}" height="{H}" rx="{cfg["r"]}" fill="{t["bg"]}"/>'
        f'<g fill="none" stroke="{t["line"]}" stroke-width="3" stroke-linecap="round" stroke-linejoin="round">{rails}</g>'
        f'<g fill="none" stroke="{t["accent"]}" stroke-width="5" stroke-linejoin="round" stroke-dasharray="1">{"".join(lit)}</g>'
        f"{tiles}{text}"), t)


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
                labels=[("Micrófono", a, 250, 16, 1, "middle"), ("AAC, 16 kHz, mono", a, 271, 13.5, 0, "middle"),
                        ("Whisper large v3", b, 250, 16, 1, "middle"), ("transcribe el audio", b, 271, 13.5, 0, "middle"),
                        ("gpt-oss-20b", c, 250, 16, 1, "middle"), ("refina el texto", c, 271, 13.5, 0, "middle"),
                        ("Campo de texto", d, 250, 16, 1, "middle"), ("se escribe el resultado", d, 271, 13.5, 0, "middle"),
                        ("Whisper large v3 turbo", b, 42, 16, 1, "middle"),
                        ("error 429,", b - 14, 134, 13.5, 0, "end"), ("404 o 5xx", b - 14, 151, 13.5, 0, "end"),
                        ("hasta 4 palabras", c, up + 14, 13.5, 0, "middle")])


def tall():
    x, side, tx = 52, 116, 164
    a, b, u, c, d = 54, 178, 262, 390, 514
    turbo = f"V{b + 36}Q{x} {b + 52} {x + 16} {b + 52}H{side - 16}Q{side} {b + 52} {side} {b + 68}V{u + 34}Q{side} {u + 50} {side - 16} {u + 50}H{x + 16}Q{x} {u + 50} {x} {u + 66}"
    skip = f"V{c - 58}Q{x} {c - 42} {x + 16} {c - 42}H{side - 16}Q{side} {c - 42} {side} {c - 26}V{c + 42}Q{side} {c + 58} {side - 16} {c + 58}H{x + 16}Q{x} {c + 58} {x} {c + 74}"
    return dict(w=360, h=568, r=24,
                rails=[f"M{x} {a}V{d}", f"M{x} {b}" + turbo, f"M{x} {c - 60}" + skip],
                routes=[f"M{x} {a}V{d}", f"M{x} {a}{turbo}V{d}", f"M{x} {a}{skip}V{d}"],
                tiles=[(x, a, 52, "mic"), (x, b, 52, "wave"), (side, u, 40, "wave"), (x, c, 52, "refine"), (x, d, 52, "field")],
                labels=[("Micrófono", tx, a - 2, 16.5, 1, "start"), ("AAC, 16 kHz, mono", tx, a + 18, 14, 0, "start"),
                        ("Whisper large v3", tx, b - 2, 16.5, 1, "start"), ("transcribe el audio", tx, b + 18, 14, 0, "start"),
                        ("Whisper large v3 turbo", tx, u - 2, 16.5, 1, "start"), ("si hay error 429, 404 o 5xx", tx, u + 18, 14, 0, "start"),
                        ("gpt-oss-20b", tx, c - 14, 16.5, 1, "start"), ("refina el texto si tiene", tx, c + 6, 14, 0, "start"),
                        ("más de 4 palabras", tx, c + 25, 14, 0, "start"),
                        ("Campo de texto", tx, d - 2, 16.5, 1, "start"), ("se escribe el resultado", tx, d + 18, 14, 0, "start")])


# ---- Estados de la burbuja ------------------------------------------------------------------------------------------

STATES = {"lista": "Lista", "grabando": "Grabando", "transcribiendo": "Transcribiendo", "escrito": "Texto escrito",
          "sin-voz": "Sin voz", "error": "Error", "configurar": "Falta configurar"}


def state_icon(state, t):
    tl = Timeline(3.2)
    levels = [.1, .7, .35, .9, .5, .2, .75, .4, .05, .05, .6, .95, .55, .3, .8, .25]
    tl.add("halo", [(i * .2, f"transform:scale({(32 + v * 16) / 48:.3f})") for i, v in enumerate(levels + levels[:1])], "transform:scale(.86)")
    css = {"grabando": "".join(tl.css), "transcribiendo": SPIN}.get(state, "")
    h = 104 if state == "grabando" else 68  # solo el halo y el aspa necesitan el alto completo
    return svg(104, h, STATES[state], css, bubble(state, 52, h / 2, 56, t, "spin", "halo"), t)


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    font = Type(sys.argv[1])
    files = {name: dictation(font, BOTH, cfg) for name, cfg in DICTATION.items()}
    files |= {"recorrido": journey(font, BOTH, wide()), "recorrido-movil": journey(font, BOTH, tall())}
    files |= {f"burbuja-{s}-{theme}": state_icon(s, t) for s in STATES for theme, t in THEMES.items()}
    for name, content in files.items():
        (OUT / f"{name}.svg").write_text(content, encoding="utf-8")
        print(f"{name}.svg  {len(content.encode()) / 1024:.1f} kB")


if __name__ == "__main__":
    main()

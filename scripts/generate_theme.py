"""Generates the complete iD-like map style for JOSM from iD's own sources.

Reproduces iD's drawing: colors, widths, casings, dashes, textures, layer order,
preset icons, arrows and selection.

Usage: python3 generate_theme.py <.sources folder> <plugin resources folder>

Output:
  <resources>/idesque/idesque.mapcss   the style
  <resources>/images/idesque/...       the textures and icons it uses
"""
import json
import re
import struct
import sys
import zlib
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
from id_css import (  # noqa: E402
    FILES, LIFECYCLE, PATH_HIGHWAYS, PAVED, PRIMARIES, SECONDARIES, SEMIPAVED,
    num, parse_color, rx, strip_comments, top_level_rules)

# ---------------------------------------------------------------- utilities

KEYS = sorted(set(PRIMARIES) | set(SECONDARIES), key=len, reverse=True)
CSS_KEY = {k.replace(":", "_"): k for k in KEYS}


def fmt(x):
    return "%g" % round(x, 3)


def q(s):
    return '"' + s.replace("\\", "\\\\").replace('"', '\\"') + '"'


def pclass(key):
    return "P_" + re.sub(r"\W", "_", key)


def hexa(c):
    return "#%02x%02x%02x" % c[:3]


# ---------------------------------------------------------------- PNG (no dependencies)

def read_png(path):
    """Reads a 32x32 PNG (RGBA or palette) and returns a list of RGBA pixels."""
    data, pos = path.read_bytes(), 8
    idat, plte, trns = b"", b"", b""
    while pos < len(data):
        size, kind = struct.unpack(">I4s", data[pos:pos + 8])
        body = data[pos + 8:pos + 8 + size]
        if kind == b"IHDR":
            w, h, depth, ctype = struct.unpack(">IIBB", body[:10])
        elif kind == b"PLTE":
            plte = body
        elif kind == b"tRNS":
            trns = body
        elif kind == b"IDAT":
            idat += body
        pos += size + 12
    assert ctype in (3, 6) and (ctype == 3 or depth == 8), path
    raw = zlib.decompress(idat)
    channels = 4 if ctype == 6 else 1
    stride = (w * channels * depth + 7) // 8
    bpp = max(1, channels * depth // 8)
    prev, rows, i = bytearray(stride), [], 0
    for _ in range(h):
        f, line = raw[i], bytearray(raw[i + 1:i + 1 + stride])
        i += stride + 1
        for x in range(stride):
            a = line[x - bpp] if x >= bpp else 0
            b = prev[x]
            c = prev[x - bpp] if x >= bpp else 0
            if f == 1:
                line[x] = (line[x] + a) & 255
            elif f == 2:
                line[x] = (line[x] + b) & 255
            elif f == 3:
                line[x] = (line[x] + (a + b) // 2) & 255
            elif f == 4:
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                line[x] = (line[x] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
        rows.append(line)
        prev = line
    out = []
    for line in rows:
        for x in range(w):
            if ctype == 6:
                out.append(tuple(line[x * 4:x * 4 + 4]))
            else:
                byte = line[x * depth // 8]
                idx = (byte >> (8 - depth - (x * depth) % 8)) & ((1 << depth) - 1)
                out.append((*plte[idx * 3:idx * 3 + 3], trns[idx] if idx < len(trns) else 255))
    return out


def write_if_changed(path, data):
    """Leaves identical files alone: there are hundreds of images and Gradle would copy them all again."""
    if not path.exists() or path.read_bytes() != data:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)


def write_png(path, pixels, w=32, h=32):
    raw = b"".join(b"\0" + b"".join(bytes(p) for p in pixels[y * w:(y + 1) * w]) for y in range(h))

    def chunk(kind, body):
        return struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body))
    write_if_changed(path, b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
                     + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))


def over(top, base):
    """Normal compositing of two RGBA pixels (base with alpha from 0 to 1)."""
    ta, ba = top[3] / 255, base[3]
    a = ta + ba * (1 - ta)
    if a == 0:
        return (0, 0, 0, 0)
    rgb = [round((top[i] * ta + base[i] * ba * (1 - ta)) / a) for i in range(3)]
    return (*rgb, round(a * 255))


# ---------------------------------------------------------------- iD selectors

def tag_condition(token):
    """Translates an iD tag-* class into MapCSS conditions: (list, list for the negation)."""
    rest = token[4:]
    if rest == "status":
        return [".ST"], ["!.ST"]
    if rest.startswith("status-"):
        return [f".ST_{rest[7:]}"], [f"!.ST_{rest[7:]}"]
    if rest in ("paved", "semipaved", "unpaved", "ungraded"):
        return [f".SF_{rest}"], [f"!.SF_{rest}"]
    for css in sorted(CSS_KEY, key=len, reverse=True):
        key = CSS_KEY[css]
        only_primary = key in PRIMARIES and key not in SECONDARIES
        if rest == css:
            if only_primary:
                # boundary may come from the relation: class only, without requiring the tag on the way
                return (["." + pclass(key)] if key == "boundary" else [f"[{q(key)}]", "." + pclass(key)],
                        ["!." + pclass(key)])
            return [f"[{q(key)}][{q(key)}!=no]"], [f"[!{q(key)}]"]
        if rest.startswith(css + "-"):
            val = rest[len(css) + 1:]
            conds = [f"[{q(key)}={q(val)}]"]
            if only_primary:
                conds.append("." + pclass(key))
            return conds, [f"[{q(key)}!={q(val)}]"]
    return None


def parse_selector(sel):
    """Returns (zoom, kind, part, conditions, specificity), or None if irrelevant to JOSM."""
    sel, zoom, spec = re.sub(r"\s+", " ", sel.strip()), "", 0
    if sel.startswith(".low-zoom "):
        sel, zoom, spec = sel[10:].strip(), "|z-17", 1
    elif sel.startswith("svg:not(.low-zoom) "):
        sel, zoom, spec = sel[19:].strip(), "|z18-", 1
    if not re.fullmatch(r"path(\.[\w-]+|:not\(\.[\w-]+\))+", sel):
        return None
    kind = part = None
    conds = []
    for neg, pos in re.findall(r":not\(\.([\w-]+)\)|\.([\w-]+)", sel):
        spec += 1
        name = neg or pos
        if name.startswith("tag-"):
            c = tag_condition(name)
            if c is None:
                return None
            conds += c[1] if neg else c[0]
        elif neg:
            return None
        elif name in ("line", "area"):
            kind = name
        elif name in ("stroke", "casing", "fill", "shadow"):
            part = name
        else:
            return None
    if part is None:
        return None
    # tag conditions first: JOSM indexes the rules by them
    conds.sort(key=lambda c: not c.startswith("["))
    return zoom, kind, part, "".join(dict.fromkeys(conds)), spec


def split_body(body):
    """Splits normal declarations from those marked !important."""
    normal, important = {}, {}
    for line in body.split(";"):
        if ":" in line:
            prop, val = (x.strip() for x in line.split(":", 1))
            target = important if "!important" in val else normal
            target[prop.lower()] = val.replace("!important", "").strip()
    return normal, important


def line_declarations(d):
    out = []
    if "stroke" in d:
        c = parse_color(d["stroke"])
        if d["stroke"].lower() == "none":
            out.append("vis: 0")
        elif c:
            out += ["vis: 1", f"color: {hexa(c)}"]
            if c[3] < 1 and "stroke-opacity" not in d:
                out.append(f"opacity: {fmt(c[3])}")
    if d.get("display") == "none" or d.get("visibility") == "hidden":
        out.append("vis: 0")
    if num(d.get("stroke-width", "")) is not None:
        out.append(f"width: {fmt(num(d['stroke-width']))}")
    if num(d.get("stroke-opacity", "")) is not None:
        out.append(f"opacity: {fmt(num(d['stroke-opacity']))}")
    total = 0
    if "stroke-dasharray" in d:
        vals = [float(x.replace("px", "")) for x in re.split(r"[\s,]+", d["stroke-dasharray"]) if x and x != "none"]
        if len(vals) % 2:
            vals *= 2
        total = sum(vals)
        out.append("dashes: " + (",".join(fmt(v) for v in vals) if vals else "none"))
        if "stroke-dashoffset" not in d:
            out.append("dashes-offset: 0")
    if "stroke-dashoffset" in d:
        off = num(d["stroke-dashoffset"])
        out.append(f"dashes-offset: {fmt(off % total if total else max(off, 0))}")
    if "stroke-linecap" in d:
        cap = d["stroke-linecap"].lower()
        out.append(f"linecap: {'none' if cap == 'butt' else cap}")
    return out


class Theme:
    def __init__(self, sources, out):
        self.sources, self.out = sources, out
        self.images = out / "images" / "idesque"
        self.parts = []
        self.written = set()
        self.tiles = {}
        self.icons = {}

    def add(self, *text):
        self.parts += text

    def rule(self, selectors, decls):
        if selectors and decls:
            self.add(",\n".join(dict.fromkeys(selectors)) + " {\n" + "".join(f"    {d};\n" for d in decls) + "}\n")

    def section(self, title):
        self.add(f"\n/* ===== {title} ===== */\n")

    # ------------------------------------------------------------ images

    def tile(self, color, pattern=None):
        """Fill tile: iD's color with the texture on top.

        The fill uses an image instead of fill-color because JOSM paints every
        selected area that has a plain color red.
        """
        name = "%02x%02x%02x%02x" % (*color[:3], round(color[3] * 255)) + (f"-{pattern}" if pattern else "")
        if name not in self.tiles:
            base = [(0, 0, 0, 0)] * 1024
            if pattern:
                base = read_png(self.sources / "iD/dist/img/pattern" / f"{pattern}.png")
            path = self.images / "fill" / f"{name}.png"
            self.written.add(path)
            write_png(path, [over(p, color) for p in base])
            self.tiles[name] = True
        return f'"idesque/fill/{name}.png"'

    def icon_source(self, name):
        prefix, _, rest = name.partition("-")
        npm = self.sources / "npm"
        options = {
            "maki": [npm / "_mapbox_maki_8/package/icons" / f"{rest}.svg"],
            "temaki": [npm / "_rapideditor_temaki_5/package/icons" / f"{rest}.svg"],
            "roentgen": [npm / "_enzet_roentgen_0.16/package/icons" / f"{rest}.svg"],
            "pinhead": [npm / "pinhead/package/dist/icons" / f"{rest}.svg"],
            "iD": list((self.sources / "iD/svg/iD-sprite").rglob(f"{rest}.svg"))
                  + list((self.sources / "iD/svg/iD-sprite").rglob(f"{name}.svg")),
        }.get(prefix, [self.sources / "iD/svg/fontawesome" / f"{name}.svg"])
        return next((p for p in options if p.exists()), None)

    def icon(self, name, shape):
        """Generates an icon for a pin, a vertex or an area. Returns False if it does not exist."""
        if (name, shape) in self.icons:
            return self.icons[name, shape]
        src = self.icon_source(name)
        body = None
        if src:
            text = re.sub(r"<\?xml.*?\?>|<!--.*?-->|<!DOCTYPE.*?>", "", src.read_text(encoding="utf-8"), flags=re.S)
            m = re.search(r"<svg([^>]*)>(.*)</svg>", text, re.S)
            if m:
                box = re.search(r'viewBox="([^"]+)"', m[1])
                size = [num(re.search(rf'\b{a}="([^"]+)"', m[1])[1]) for a in ("width", "height")] if not box else None
                x, y, w, h = [float(v) for v in re.split(r"[\s,]+", box[1].strip())] if box else (0, 0, *size)
                inner = m[2].replace("currentColor", "#333").strip()
                inner = re.sub(r"<title>.*?</title>|<desc>.*?</desc>", "", inner, flags=re.S)

                def body(cx, cy, side, color):
                    s = side / max(w, h)
                    return (f'<g fill="{color}" transform="translate({fmt(cx - (x + w / 2) * s)},'
                            f'{fmt(cy - (y + h / 2) * s)}) scale({s:.5f})">{inner}</g>')
        if body and shape == "pin":
            self.write_svg(f"pin/{name}", 19, 26, PIN + body(8.5, 9, 12, "#333"), "-1 -1.5 19 26")
        elif body and shape == "vertex":
            self.write_svg(f"vertex/{name}", 18, 18, VERTEX + body(0, 0, 12, "#333"), "-9 -9 18 18")
        elif body:
            self.write_svg(f"area/{name}", 17, 17, body(0, 0, 17, "#222"), "-8.5 -8.5 17 17")
        self.icons[name, shape] = bool(body)
        return bool(body)

    def write_svg(self, name, w, h, body, box=None):
        path = self.images / f"{name}.svg"
        self.written.add(path)
        text = (f'<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" '
                f'width="{fmt(w)}" height="{fmt(h)}" viewBox="{box or f"0 0 {fmt(w)} {fmt(h)}"}">{body}</svg>\n')
        write_if_changed(path, text.encode())

    # ------------------------------------------------------------ classes

    def classes(self, presets):
        self.add("\n/* Creates the layers before anything else: a layer that does not exist yet cannot see the classes of ::*. */\n")
        self.rule(["way", "relation[type=multipolygon]"], ["vis: 1"])
        self.rule([f"way::{x}" for x in ("casing", "shadow", "oneway", "sided", "label")]
                  + ["relation[type=multipolygon]::shadow"], ["modifier: true"])
        self.section("Classification: area or line, primary tag, lifecycle status and surface")
        area_keys, exclude = {}, {"barrier", "highway", "footway", "railway", "junction", "type"}
        for p in presets.values():
            key = next(iter(p["tags"]), None)
            if key and "area" in p["geometry"] and key not in exclude:
                area_keys.setdefault(key, set())
        for p in presets.values():
            key = next(iter(p["tags"]), None)
            if key in area_keys and "line" in p["geometry"] and p["tags"][key] != "*":
                area_keys[key].add(p["tags"][key])
        area_keys.setdefault("emergency", set()).update(["yes", "no", "private", "designated", "destination", "official"])
        sels = ["relation[type=multipolygon]::*", "way:closed[area=yes]::*"]
        for key, skip in sorted(area_keys.items()):
            if key.startswith("addr:") or key == "area":
                continue
            cond = f"[{q(key)}!~/{rx(sorted(skip))}/]" if skip else ""
            sels.append(f"way:closed[{q(key)}]{cond}[area!=no]::*")
        # osmAreaKeysExceptions, in modules/osm/tags.ts
        for key, vals in {"aerialway": "station", "highway": "elevator|rest_area|services",
                          "public_transport": "platform", "waterway": "dam", "amenity": "bicycle_parking",
                          "railway": "platform|roundhouse|station|traverser|turntable|wash|ventilation_shaft"}.items():
            sels.append(f"way:closed[{key}=~/^({vals})$/][area!=no]::*")
        self.rule(sels, ["set A"])

        # only one primary tag per object, in iD's order
        for base in ("way", "relation[type=multipolygon]"):
            for key in PRIMARIES:
                self.rule([f"{base}[{q(key)}][{q(key)}!=no]!.P::*"], ["set P", f"set {pclass(key)}"])
        self.rule(["relation[type=boundary][boundary] > way!.P::*"], ["set P", "set P_boundary"])

        every = "|".join(PRIMARIES)
        for base in ("way", "relation[type=multipolygon]"):
            for s in LIFECYCLE:
                sels = [f"{base}[{q(k)}={s}].{pclass(k)}!.ST::*" for k in PRIMARIES]
                sels += [f"{base}[{s}=yes]!.ST::*"]
                sels += [f"{base}[{s}={q(k)}].{pclass(k)}!.ST::*" for k in PRIMARIES]
                sels += [f"{base}[/^{s}:({every})$/]!.P!.ST::*"]
                self.rule(sels, ["set ST", f"set ST_{s}"])

        roads = [f"[highway][highway!~/{rx(PATH_HIGHWAYS + ['track'])}/].P_highway", "[aeroway].P_aeroway"]
        self.rule([f"way{r}[surface][surface!~/{rx(PAVED + SEMIPAVED)}/]::*" for r in roads], ["set SF_unpaved"])
        self.rule([f"way{r}[surface=~/{rx(SEMIPAVED)}/]::*" for r in roads], ["set SF_semipaved"])
        self.rule(["way[highway=track][tracktype!~/^grade[1-5]$/].P_highway::*"], ["set SF_ungraded"])

        self.section("Layer order (layer() in modules/osm/way.ts)")
        self.rule(["way::*"], ["lay: 0", "rank: 0"])
        for cond, lay in [("[boundary]", -10), (".P_boundary", -10), ("[man_made=pipeline]", -10), ("[waterway]", -1),
                          ("[waterway=dam]", 0), ("[tunnel][tunnel!=no]", -1), ("[cutting][cutting!=no]", -1),
                          ("[bridge][bridge!=no]", 1), ("[aerialway]", 10), ("[power=~/^(minor_)?line$/]", 10),
                          ("[location=underwater]", -10), ("[location=underground]", -1),
                          ("[location=overground]", 1), ("[covered=yes]", -1)]:
            self.rule([f"way{cond}::*"], [f"lay: {lay}"])
        self.rule(["way[layer=~/^-?[0-9]+$/]::*"], ["lay: max(-10, min(10, to_float(tag(layer))))"])
        stack = ["motorway", "motorway_link", "trunk", "trunk_link", "primary", "primary_link", "secondary",
                 "tertiary", "unclassified", "residential", "service", "busway", "footway"]
        for i, v in enumerate(stack):
            self.rule([f"way[highway={v}]::*"], [f"rank: {len(stack) - i}"])

    # ------------------------------------------------------------ lines and areas

    def base(self):
        self.section("iD defaults")
        self.rule(["relation[type=multipolygon] > way!:tagged::*"], ["set MP"])
        common = ["vis: 1", "linecap: round", "linejoin: round", "opacity: 1"]
        self.rule(["way!.A!.MP"], common + ["width: 2", "color: #ffffff", "modifier: true"])
        self.rule(["way!.A!.MP::casing"], common + ["width: 4", "color: #000000", "modifier: true", "vis: 0"])
        self.rule(["area.A"], common + ["width: 1", "color: #aaaaaa"])
        self.rule(["way!.MP::shadow"], common + ["width: 16", "color: #f6634f", "opacity: 0.7", "modifier: true"])
        # multipolygon holes: JOSM does not pass the relation's color on to them
        inner = [("", "#aaaaaa"), ("[landuse=forest]", "#8cd05f"), ("[natural=wood]", "#8cd05f"),
                 ("[natural=water]", "#77d3de"), ("[building]", "#e06e5f")]
        for cond, color in inner:
            self.rule([f'relation[type=multipolygon]{cond} >[role="inner"] way!:tagged'],
                      common + ["width: 1", f"color: {color}", "major-z-index: 1"])

    def css_rules(self):
        self.section("Rules from iD's CSS, in order of precedence")
        rules, fills, order = [], [], 0
        for name in FILES:
            text = strip_comments((self.sources / "iD/css" / name).read_text(encoding="utf-8"))
            for head, body in top_level_rules(text):
                parts = split_body(body)
                # iD's CSS has no commas inside :not()
                for sel in head.split(","):
                    parsed = parse_selector(sel)
                    order += 1
                    if not parsed:
                        continue
                    zoom, kind, part, conds, spec = parsed
                    for i, d in enumerate(parts):
                        if part == "fill":
                            c = parse_color(d.get("fill", ""))
                            if c and kind != "line":
                                fills.append((spec + 100 * i, order, f"area{zoom}{conds}.A", c))
                            continue
                        decls = tuple(line_declarations(d))
                        if not decls:
                            continue
                        layer = "" if part == "stroke" else f"::{part}"
                        sels = []
                        if kind != "area":
                            sels.append(f"way{zoom}{conds}!.A!.MP{layer}")
                            if part == "stroke":  # the outline of closed barriers uses the line rules
                                sels.append(f"area{zoom}{conds}[barrier][barrier!=no].A")
                        if kind != "line" and part != "casing":
                            sels.append(f"area{zoom}{conds}.A{layer}")
                        rules.append((spec + 100 * i, order, sels, decls))
        rules.sort(key=lambda r: r[:2])
        i = 0
        while i < len(rules):  # joins neighbouring rules with the same declarations
            sels, j = [], i
            while j < len(rules) and rules[j][0] == rules[i][0] and rules[j][3] == rules[i][3]:
                sels += rules[j][2]
                j += 1
            self.rule(sels, rules[i][3])
            i = j
        return sorted(fills, key=lambda f: f[:2])

    def fills(self, fills):
        self.section("Area fills: color and texture")
        for _, _, sel, color in fills:
            self.rule([sel], [f"fill-image: {self.tile(color)}" if color[3] > 0 else "fill-image: none"])

        css = strip_comments((self.sources / "iD/css/25_areas.css").read_text(encoding="utf-8"))
        colors = {}
        for head, body in top_level_rules(css):
            for name in re.findall(r"\.pattern-color-([\w-]+)", head):
                colors[name] = parse_color(split_body(body)[0]["fill"])
        defs = (self.sources / "iD/modules/svg/defs.ts").read_text(encoding="utf-8")
        files = dict(re.findall(r"\['(\w+)', '(\w+)'\]", defs[defs.index("pattern name, pattern image name"):]))

        ts = (self.sources / "iD/modules/svg/tag_pattern.ts").read_text(encoding="utf-8")
        table = re.sub(r"//.*", "", ts[ts.index("= {") + 2:ts.index("\n};") + 2])
        table = re.sub(r"([{,]\s*)(\w+):", r'\1"\2":', table).replace("'", '"')
        table = json.loads(re.sub(r",(\s*[}\]])", r"\1", table))
        found = []
        for key, values in table.items():
            for value, rules in values.items():
                for r in ([{"pattern": rules}] if isinstance(rules, str) else rules):
                    extra = "".join(f"[{k}={v}]" for k, v in r.items() if k != "pattern")
                    found.append((f"area[{key}={value}]{extra}[!building].A", r["pattern"]))
        for sel, pattern in reversed(found):  # in iD the first one wins; in MapCSS, the last
            self.rule([sel], [f"fill-image: {self.tile(colors[pattern], files[pattern])}"])

        # from afar the border would cover almost the whole area, and computing it is the costliest part of drawing
        self.rule(['area|z17-.A[setting("partial_fill")]'], ["fill-extent: 30"])
        for cond, ext in [('["building:part"]', 20), ("[cemetery=sector]", 20), ("[indoor]", 10),
                          ("[amenity=parking_space]", 15)]:
            self.rule([f'area|z17-{cond}.A[setting("partial_fill")]'], [f"fill-extent: {ext}"])

    def arrows(self):
        self.section("Way direction and sides (modules/svg/defs.ts)")
        # LineMarker.kt draws these as vectors and only understands simple paths: no transforms or arcs.
        points = [(6, 3), (0, 3), (0, 2), (6, 2), (5, 0), (10, 2.5), (5, 5)]

        def arrow(place):
            return "M " + " L ".join(f"{fmt(place(x))},{fmt(y)}" for x, y in points) + " z"
        for name, color in (("black", "#333"), ("white", "#fff"), ("gray", "#eee")):
            p = f'<path d="{arrow(lambda x: x)}" fill="{color}"/>'
            back = f'<path d="{arrow(lambda x: 10 - x)}" fill="{color}"/>'
            far = f'<path d="{arrow(lambda x: 40 - x)}" fill="{color}"/>'
            self.write_svg(f"oneway/{name}", 12, 6, p, "0 0 10 5")
            self.write_svg(f"oneway/{name}-back", 12, 6, back, "0 0 10 5")
            self.write_svg(f"oneway/{name}-both", 48, 6, p + far, "0 0 40 5")
        ts = (self.sources / "iD/modules/osm/tags.ts").read_text(encoding="utf-8")

        def table(name):
            body = ts[ts.index(f"export const {name}:"):]
            body = body[:body.index("\n};")]
            return [(k, re.findall(r"'([^']+)':\s*true", v))
                    for k, v in re.findall(r"^    '([^']+)': \{(.*?)^    \}", body, re.S | re.M)]
        for name, suffix in (("osmOneWayForwardTags", ""), ("osmOneWayBackwardTags", "-back"),
                             ("osmOneWayBiDirectionalTags", "-both")):
            sels = [f"way|z15-[{q(k)}=~/{rx(v)}/][oneway!=no]!.A::oneway" for k, v in table(name)]
            self.rule(sels, ["modifier: true", f'repeat-image: "idesque/oneway/black{suffix}.svg"',
                             "repeat-image-align: center", f"repeat-image-spacing: {0 if suffix == '-both' else 24}",
                             "repeat-image-phase: 12"])
            for color, cond in (("gray", "[railway][!highway]"), ("gray", "[highway=pedestrian]"),
                                ("white", "[aeroway=runway]"), ("white", "[highway=construction][bridge]")):
                tags = [(k, v) for k, v in table(name) if k in ("oneway", "conveying")]
                self.rule([f"way|z15-[{q(k)}=~/{rx(v)}/]{cond}!.A::oneway" for k, v in tags],
                          [f'repeat-image: "idesque/oneway/{color}{suffix}.svg"'])

        def sided(name, sels, color, shapes, stroke=None):
            extra = f' stroke="{stroke}" stroke-width="0.1"' if stroke else ""
            half = max(max(abs(y0), abs(y1)) for _, y0, y1 in shapes) + 0.1
            body = "".join(f'<path d="{d}" fill="{color}"{extra}/>' for d, _, _ in shapes)
            self.write_svg(f"sided/{name}", 9, 9 * half, body, f"0 {fmt(-half)} 2 {fmt(2 * half)}")
            self.rule([f"way|z16-{s}[two_sided!=yes]::sided" for s in sels],
                      ["modifier: true", f'repeat-image: "idesque/sided/{name}.svg"', "repeat-image-align: center",
                       "repeat-image-spacing: 21", "repeat-image-phase: 15"])

        def down(y):
            return (f"M 0,{y} l 1,1 l 1,-1 z", y, y + 1)

        def up(y):
            return (f"M 0,{y + 1} l 1,-1 l 1,1 z", y, y + 1)
        gray, dark = "#c8c8c8", "#444"
        sided("natural", ["[natural=cliff]"], "#aaaaaa", [down(0)])
        sided("water", ["[natural=coastline]", "[waterway=weir]"], "#77dede", [down(1)])
        sided("barrier", ["[barrier=~/^(retaining_wall|kerb|city_wall)$/]"], "#dddddd", [down(1)])
        sided("guard_rail", ["[barrier=guard_rail]"], "#dddddd",
              [("M 0.5,-1 c 0,0.276 0.224,0.5 0.5,0.5 c 0.276,0 0.5,-0.224 0.5,-0.5 "
                "c 0,-0.276 -0.224,-0.5 -0.5,-0.5 c -0.276,0 -0.5,0.224 -0.5,0.5 z", -1.5, -0.5)])
        sided("quay", ["[man_made=quay]"], "#ffffff", [down(0)])
        sided("embankment-man_made", ["[man_made=embankment]"], gray, [down(1)], dark)
        sided("embankment", ["[embankment=~/^(yes|dyke|both)$/]"], gray, [down(1.5), up(-2.5)], dark)
        sided("embankment-right", ["[embankment=right]"], gray, [down(1.5)], dark)
        sided("embankment-left", ["[embankment=left]"], gray, [up(-2.5)], dark)
        sided("cutting", ["[cutting=~/^(yes|both)$/]"], gray, [up(1.5), down(-2.5)], dark)
        sided("cutting-right", ["[cutting=right]"], gray, [up(1.5)], dark)
        sided("cutting-left", ["[cutting=left]"], gray, [down(-2.5)], dark)

    # ------------------------------------------------------------ points, vertices and icons

    def nodes(self, presets):
        self.section("Points and vertices")
        # Hidden but present: without a symbol JOSM would not let the node be clicked.
        # An outlineless square because it is the cheapest to draw, and there are thousands.
        self.rule(["node"], ["symbol-shape: square", "symbol-size: 7", "symbol-fill-color: #ffffff",
                             "symbol-fill-opacity: 0"])
        self.rule(["node:connection"], ["symbol-fill-color: #bbbbbb"])
        self.add("/* As in iD, only these show: tagged nodes, line ends and nodes connecting a line to another way.\n"
                 "   Keep in sync with VertexRules.kt, which shows the others on selection. */\n")
        self.rule(["node|z16-:tagged", "node|z16-:unconnected",
                   "way!:closed:tagged > node|z16-:connection",
                   "way:closed[/^(highway|railway|waterway|barrier|aeroway)$/][area!=yes] > node|z16-:connection"], SHOW_VERTEX)
        # loose ends are slightly larger
        self.rule(["way!:closed:tagged >[index=1] node|z16-", "way!:closed:tagged >[index=-1] node|z16-"], SHOW_VERTEX)
        self.rule(["way!:closed:tagged >[index=1] node|z16-!:connection",
                   "way!:closed:tagged >[index=-1] node|z16-!:connection"], ["symbol-size: 10"])
        self.rule(["node|z-16!:unconnected"], ["symbol-size: 5"])
        self.rule(["node|z16-:tagged!:unconnected::dot"],
                  ["modifier: true", "symbol-shape: circle", "symbol-size: 3", "symbol-fill-color: #000000", "z-index: 1"])
        self.rule(["node|z13-15:tagged:unconnected"], SHOW_VERTEX + ["symbol-size: 5"])

        self.write_svg("pin/_", 19, 26, PIN, "-1 -1.5 19 26")
        self.write_svg("vertex/_", 18, 18, DOT, "-9 -9 18 18")
        self.write_svg("pin/_address", 28, 16, '<path d="M 24 .5 a 3.5 3.5 0 0 0 3.5 3.5 l 0 8 a 3.5 3.5 0 0 0 -3.5 3.5 '
                       'l -20 0 a 3.5 3.5 0 0 0 -3.5 -3.5 l 0 -8 a 3.5 3.5 0 0 0 3.5 -3.5 z" fill="#fff" stroke="#444"/>')
        pin = ["icon-offset-y: -11.5", "icon-offset-x: 0"]  # the tip sits on the node's position
        self.rule(["node|z16-:unconnected"], ['icon-image: "idesque/pin/_.svg"'] + pin)

        self.section("Preset icons (id-tagging-schema), from the most generic to the most specific")
        ranked = []
        for pid, p in presets.items():
            tags, icon = p["tags"], p.get("icon")
            if not tags or not icon or any("*" in k for k in tags):
                continue
            # presets limited to certain countries: only those for Brazil are included
            places = p.get("locationSet", {}).get("include")
            if places and not {"br", "001", "BR"} & {str(x) for x in places}:
                continue
            weight = p.get("matchScore", 1)
            score = sum(weight / 2 if v == "*" else weight for v in tags.values())
            ranked.append((score, pid, tags, icon, p["geometry"]))
        # on a tie iD keeps the first one; here the last rule wins
        ranked.sort(key=lambda r: r[0])
        for _, pid, tags, icon, geometry in ranked:
            cond = "".join(f"[{q(k)}][{q(k)}!=no]" if v == "*" else f"[{q(k)}={q(v)}]" for k, v in tags.items())
            if "point" in geometry and self.icon(icon, "pin"):
                self.icon(icon, "vertex")  # for points with a direction
                self.rule([f"node|z16-{cond}:unconnected"], [f'icon-image: "idesque/pin/{icon}.svg"'])
            if "vertex" in geometry and self.icon(icon, "vertex"):
                self.rule([f"node|z17-{cond}!:unconnected"], [f'icon-image: "idesque/vertex/{icon}.svg"'])
            if "area" in geometry:
                skip = any(s in pid for s in ("building", "landuse", "natural"))
                if not skip and not self.icon(icon, "area"):
                    continue
                self.rule([f"area|z16-{cond}.A"],
                          ["icon-image: none" if skip else f'icon-image: "idesque/area/{icon}.svg"'])
        self.add("/* The small dot of tagged nodes goes away when there is an icon, as in iD. */\n")
        self.rule(['node|z17-!:unconnected[is_prop_set("icon-image", "default")]::dot'], ["symbol-fill-opacity: 0"])
        self.rule(["area.A"], ["icon-position: inside", "icon-opacity: 0.8"])

    def labels(self, presets):
        self.section("Labels")
        poi = sorted({next(iter(p["tags"])) for p in presets.values()
                      if p["tags"] and "point" in p["geometry"]} - {"addr:*", "addr:housenumber", "addr:interpolation"})
        poi = [k for k in poi if "*" not in k]
        text = ["font-size: 12", "font-weight: bold", "text-color: #333333", "text-halo-color: #ffffff",
                "text-halo-opacity: 0.7", "text-halo-radius: 2.5"]
        self.rule(["node", "way", "area"], text + ['text: ""'])  # without this JOSM writes ref and house numbers on its own
        self.add("/* Line names have their own layer so that they stay above the direction arrows. */\n")
        self.rule(["way::label"], text)
        self.rule(["way|z15-[name]!.A::label"], ["text: name", "text-position: line"])
        self.rule(["way|z15-[!name][ref]!.A::label"], ["text: ref", "text-position: line"])
        self.rule(["way|z12-14[name][highway=~/^(motorway|trunk|primary|secondary)$/]!.A::label"],
                  ["text: name", "text-position: line", "font-size: 10"])
        # Reference numbers of areas are left out on purpose.
        self.rule(["area|z16-[name].A"], ["text: name", "text-position: inside"])
        self.rule(["area|z16-[name][is_prop_set(icon-image)].A"], ["text-position: center", "text-offset-y: -19"])
        self.rule(["node|z16-[name]:unconnected", "node|z17-[name]!:unconnected"],
                  ["text: name", "font-size: 10", "text-anchor-horizontal: right", "text-anchor-vertical: center",
                   "text-offset-x: 3"])
        self.rule(["node|z16-[name]:unconnected"], ["text-offset-y: 11"])  # next to the pin
        self.add("/* Up close, iD draws points with a direction as circles instead of pins. The plugin adds the cone\n"
                 "   (Directions.kt), which on a standalone point can only come from a number or a cardinal point. */\n")
        angle = r"/(?i)(^|;)\s*([+-]?[0-9.]+|[nsew]|[ns][ew]|nn[ew]|ss[ew]|e[ns]e|w[ns]w" \
                r"|(north|south|east|west)+)\s*(;|$)/"
        self.rule([f"node|z18-[direction=~{angle}]:unconnected", f"node|z18-[/:direction$/=~{angle}]:unconnected"],
                  ["set DIR"])
        self.rule(["node|z18-:unconnected.DIR"],
                  # prop() gives an icon reference, with the file name somewhere in its text
                  ['icon-image: concat("idesque/vertex/", get(regexp_match(".*/pin/(.+[.]svg).*", prop("icon-image")), 1))', "icon-offset-y: 0", "text-offset-y: 0"])
        no_poi = f"[!/{rx(poi)}/]"
        for tag in ("addr:housename", "addr:housenumber"):
            self.rule([f"node|z17-[{q(tag)}]{no_poi}[!name]:unconnected"],
                      ['icon-image: "idesque/pin/_address.svg"', "icon-offset-y: 0", "icon-offset-x: 0",
                       f"text: {q(tag)}", "font-size: 10", "text-halo-radius: 0",
                       "text-anchor-horizontal: center", "text-anchor-vertical: center", "text-offset-x: 0",
                       "text-offset-y: 0"])

    def finish(self):
        self.section("Far zoom: iD only edits up close, so here lines get thinner to keep the map readable")
        self.rule(["way|z-14!.A"], ["width: prop(width) * 0.6"])
        self.rule(["way|z-14!.A::casing"], ["width: prop(width) * 0.6"])
        self.rule(["way|z-12!.A::casing"], ["vis: 0"])
        self.section("Drawing order and selection")
        major = "major-z-index: cond(prop(lay) < 0, 0.5, 3)"
        self.rule(["way!.A!.MP"], [major, "z-index: prop(lay) * 100 + 30 + prop(rank)", "width: prop(width) * prop(vis)"])
        self.rule(["way!.A!.MP::casing"], [major, "z-index: prop(lay) * 100 + 10", "width: prop(width) * prop(vis)"])
        for layer in ("oneway", "sided"):
            self.rule([f"way::{layer}"], [major, "z-index: prop(lay) * 100 + 60"])
        self.rule(["way::label"], ["major-z-index: 3.5"])  # above lines and arrows, below nodes
        self.rule(["area.A"], ["major-z-index: 1", "width: prop(width) * prop(vis)"])
        self.rule(["way!.A::shadow"], [major, "z-index: prop(lay) * 100"])
        self.rule(["area.A::shadow"], ["major-z-index: 1", "z-index: -1", "icon-image: none", "fill-image: none"])
        self.add("/* Mentioning :selected in each layer turns off the red and the arrows JOSM would add on selection. */\n")
        self.rule(["way::shadow"], ["width: 0", "opacity: 0.7"])
        self.rule(["way:selected!.MP::shadow"], ["width: 16"])
        self.rule(["way[highway]:selected::shadow", "way[waterway=river]:selected::shadow"], ["width: 20"])
        for layer in ("", "::casing", "::shadow"):
            self.rule([f"way:selected{layer}"], ["way-direction-arrows: false"])
        self.rule(["area:selected.A"], ["way-direction-arrows: false"])
        self.rule(["node:selected"], SHOW_VERTEX)
        self.add("/* JOSM puts a red rectangle around selected icons. So on selection the icon becomes a custom\n"
                 "   property and the plugin draws it (ThemeLook.kt), with iD's halo.\n"
                 "   The halo of vertices also belongs to the plugin: JOSM would paint it red. */\n")
        self.rule(["node:selected[is_prop_set(icon-image)]"],
                  ["idesque-icon: prop(icon-image)", "icon-image: none", "symbol-shape: square", "symbol-size: 19",
                   "symbol-fill-opacity: 0", "symbol-stroke-width: 0", "symbol-stroke-opacity: 0"])
        self.rule(["node:selected:unconnected[!name][is_prop_set(idesque-icon)]"], ['text: ""'])

    def build(self):
        presets = json.loads((self.sources / "npm/_openstreetmap_id-tagging-schema_7/package/dist/presets.json")
                             .read_text(encoding="utf-8"))
        presets = {k: v for k, v in presets.items() if not v.get("replacement")}
        self.add(HEADER)
        self.classes(presets)
        self.base()
        fills = self.css_rules()
        self.fills(fills)
        self.arrows()
        self.nodes(presets)
        self.labels(presets)
        self.finish()
        style = self.out / "idesque" / "idesque.mapcss"
        style.parent.mkdir(parents=True, exist_ok=True)
        style.write_text("".join(self.parts), encoding="utf-8", newline="\n")
        for stale in set(p for p in self.images.rglob("*") if p.is_file()) - self.written:
            stale.unlink()  # leftovers from a previous run
        missing = sorted(k for k, ok in self.icons.items() if not ok)
        print(f"{sum(p.endswith('}' + chr(10)) for p in self.parts)} rules, {len(self.tiles)} textures, "
              f"{sum(self.icons.values())} icons; missing icons: {missing}")


SHOW_VERTEX = ["symbol-shape: circle", "symbol-fill-opacity: 1", "symbol-stroke-width: 1",
               "symbol-stroke-color: #666666"]
PIN_PATH = "M 17,8 C 17,13 11,21 8.5,23.5 C 6,21 0,13 0,8 C 0,4 4,-0.5 8.5,-0.5 C 13,-0.5 17,4 17,8 z"
PIN = f'<path d="{PIN_PATH}" fill="#fff" stroke="#444" stroke-width="1"/>'
VERTEX = '<circle cx="0" cy="0" r="8" fill="#fff" stroke="#666" stroke-width="1"/>'
DOT = '<circle cx="0" cy="0" r="3.5" fill="#fff" stroke="#666" stroke-width="1"/><circle cx="0" cy="0" r="1.5"/>'

HEADER = """/*
 * iDesque, an iD-like map style for JOSM. GENERATED by scripts/generate_theme.py: do not edit by hand.
 *
 * Design translated from the iD editor (https://github.com/openstreetmap/iD, ISC, (c) iD Contributors).
 * Icons: Maki and Temaki (CC0), Pinhead (CC0), Roentgen (CC BY 4.0), Font Awesome Free (CC BY 4.0).
 */
meta {
    title: "iDesque";
    description: tr("The JOSM map with the look of the iD editor.");
    version: "1.0";
    author: "Gustavo Soares; original design: iD Contributors";
    link: "https://github.com/openstreetmap/iD";
}
setting::partial_fill {
    type: boolean;
    label: tr("Fill only the border of areas, as in iD");
    default: true;
}
canvas {
    fill-color: #5b5b5b;
    default-lines: false;
}
"""

if __name__ == "__main__":
    Theme(Path(sys.argv[1]), Path(sys.argv[2])).build()

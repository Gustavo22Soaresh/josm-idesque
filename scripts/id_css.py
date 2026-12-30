"""Reads the CSS that iD draws its map with, and holds the tag lists it is based on.

The lists are copied from modules/svg/tag_classes.ts and modules/osm/tags.ts in iD.
"""
import re

FILES = [
    "20_map.css", "25_areas.css", "30_highways.css", "35_aeroways.css",
    "40_railways.css", "45_waterways.css", "50_misc.css",
]

PRIMARIES = ["building", "highway", "railway", "waterway", "aeroway", "aerialway",
    "piste:type", "boundary", "power", "amenity", "natural", "landuse",
    "leisure", "military", "place", "man_made", "route", "attraction",
    "roller_coaster", "building:part", "indoor", "climbing", "cemetery", "playground"]
SECONDARIES = ["oneway", "bridge", "tunnel", "ford", "barrier", "surface", "tracktype",
    "footway", "crossing", "service", "sport", "public_transport", "location", "parking",
    "golf", "type", "leisure", "man_made", "indoor", "construction", "proposed", "bicycle", "foot"]
PATH_HIGHWAYS = ["path", "footway", "cycleway", "bridleway", "pedestrian", "corridor", "steps", "ladder"]
LIFECYCLE = ["proposed", "planned", "construction", "disused", "abandoned", "was",
    "dismantled", "razed", "demolished", "destroyed", "removed", "intermittent"]
PAVED = ["paved", "asphalt", "concrete", "chipseal", "concrete:lanes", "concrete:plates", "metal", "tiles"]
SEMIPAVED = ["bricks", "cobblestone", "unhewn_cobblestone", "sett", "paving_stones",
    "grass_paver", "metal_grid", "fibre_reinforced_polymer_grate", "wood"]

NAMED = {"white": (255, 255, 255, 1.0), "black": (0, 0, 0, 1.0)}


def strip_comments(text):
    return re.sub(r"/\*.*?\*/", "", text, flags=re.S)


def top_level_rules(text):
    """Returns (selectors, body) of the top-level rules, skipping @ blocks."""
    rules, i, n = [], 0, len(text)
    while i < n:
        j = text.find("{", i)
        if j < 0:
            break
        head = text[i:j].strip()
        depth, k = 1, j + 1
        while k < n and depth:
            if text[k] == "{":
                depth += 1
            elif text[k] == "}":
                depth -= 1
            k += 1
        body = text[j + 1:k - 1]
        if not head.startswith("@") and "{" not in body:
            rules.append((head, body))
        i = k
    return rules


def parse_color(value):
    v = value.strip().lower().replace("!important", "").strip()
    if v in NAMED:
        return NAMED[v]
    m = re.fullmatch(r"#([0-9a-f]{3,8})", v)
    if m:
        h = m.group(1)
        if len(h) in (3, 4):
            h = "".join(c * 2 for c in h)
        r, g, b = int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16)
        a = int(h[6:8], 16) / 255 if len(h) == 8 else 1.0
        return (r, g, b, a)
    m = re.fullmatch(r"rgba?\(([^)]*)\)", v)
    if m:
        parts = [p.strip() for p in m.group(1).split(",")]
        r, g, b = (int(float(p)) for p in parts[:3])
        a = float(parts[3]) if len(parts) > 3 else 1.0
        return (r, g, b, a)
    return None


def num(value):
    m = re.match(r"\s*(-?[0-9.]+)", value)
    return float(m.group(1)) if m else None


def rx(values):
    return "^(" + "|".join(values) + ")$"

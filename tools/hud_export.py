"""HUD art + layout export from ZGame.swf.

Pipeline (all cached under reference/export_cache/hud):
  1. ffdec -swf2xml ZGame.swf -> ZGame.xml (exact tag data: placements, matrices, text fields).
  2. Strip every dynamic text placement plus the per-panel hidden layers, write two variants:
       parts.swf  - texts/hidden removed (buttons are rendered from this one)
       bg.swf     - parts + the panel's buttons removed (panel backgrounds)
  3. ffdec renders each panel background / button at 2x (PNG) and as SVG (to read the origin offset).
  4. Text fields become live Godot labels using the fonts embedded in the SWF.

Panel coordinates are flash stage pixels. "at" is where the panel's bounding box top-left goes,
relative to its screen anchor (negative x/y for right/bottom anchors), measured from
reference/flash/home_island_start_1920x1080.png (flash stage was scaled 1.2x in that capture).
"""
import copy
import hashlib
import html
import json
import re
import shutil
import subprocess
import xml.etree.ElementTree as ET
from pathlib import Path

FFDEC = Path(r"C:\Program Files (x86)\FFDec\ffdec-cli.exe")
ZOOM = 2

# panels shown in the alpha HUD. ids are DefineSprite character ids in ZGame.109338.swf.
PANELS = [
    {"id": "coins", "sprite": 153, "anchor": "top_left", "at": [3, 7],
     "hide": ["alert_mc"], "buttons": {"add_bt": "buy_coins"},
     "text": {"label_tf": "5000"}},
    {"id": "cash", "sprite": 134, "anchor": "top_left", "at": [0, 44],
     "hide": ["alert_mc"], "buttons": {"getmore_bt": "buy_cash"},
     "text": {"label_tf": "15"}},
    {"id": "energy", "sprite": 62, "anchor": "top_right", "at": [-390, 0],
     "hide": ["alert_mc"], "buttons": {},
     "text": {"label_tf": "22", "more_tf": {"text": "More in 04:43", "font_size": 10}}},
    {"id": "xp", "sprite": 40, "anchor": "top_right", "at": [-130, 2],
     "hide": ["icon_mc2", "icon_mc3"], "buttons": {},
     "text": {"label_tf": "3", "level_tf": "1"}},
    {"id": "settings", "sprite": 784, "anchor": "top_right", "at": [-40, 71],
     "hide": ["graphics_bt"],
     "buttons": {"settings_bt": "settings", "sfxToggle_bt": "sfx", "musicToggle_bt": "music",
                 "fullScreen_bt": "fullscreen", "zoomout_bt": "zoomout", "zoomin_bt": "zoomin"},
     "text": {}},
    {"id": "newtask", "sprite": 1111, "anchor": "bottom_left", "at": [104, -242],
     "hide": ["timer_mc", "goldStar_mc", "questIcon_campV2", "arrowRt_bt"],
     "buttons": {"task_arrow_mc": "quests"},
     "text": {"task_arrow_mc/arrow_mc/task_arrow_tf": "NEW TASK"}},
    # fullscreen layout measured on the 1364x766 video (5:00): friend bar 185..945, tools 945..1180, both on
    # the stage bottom; the bar shows 9 friend slots (FriendBar fills the wider fullscreen stage)
    {"id": "friends", "sprite": 739, "anchor": "bottom_center", "at": [-497, -187],
     "hide": ["messageTab_mc", "viralNotificationHolder_mc", "AQFlag_mc", "AQFlagIcon_mc",
              "alliancesClose_btn", "alliancesOpen_btn", "count_tf", "shield_bt/icon",
              "floatR_mc", "#99",
              "grid_mc/arrowSingleLtVarient_bt", "grid_mc/arrowLtVarient_bt",
              "grid_mc/maskVarient_mc", "grid_mc/mask_mc", "grid_mc/slot_7", "grid_mc/slot_0"],
     # dtab_mc caps: UsersBarUIItem.updateTabWidth stretches mcap to the empire name at runtime
     "buttons": {"dtab_mc/lcap_mc": "", "dtab_mc/mcap_mc": "", "dtab_mc/rcap_mc": "", "info_bt": "info",
                 "grid_mc/arrowSingleLt_bt": "friends_prev", "grid_mc/arrowLt_bt": "friends_first",
                 "grid_mc/arrowSingleRt_bt": "friends_next", "grid_mc/arrowRt_bt": "friends_last"},
     # FriendBar slots are created at runtime; show empty "?" friend cards between the arrows
     "repeat": [{"sprite": 1298, "from": [70, 66], "to": [640, 66], "count": 9,
                 "hide": ["sizer_mc", "neighborVisitSlot_mc", "newFriendSlot_mc", "survivalModeCard_mc",
                          "MafiaCard_mc", "ChroniclesCard_mc", "CastleCard_mc", "BingoCard_mc", "SlingoCard_mc",
                          "BubbleSafari_mc", "TheVille_mc", "ChefVille_mc", "Farmville2_mc", "Cityville2_mc",
                          "CoasterVille_mc", "MafiaWars_mc", "profileloader_mc", "tendEnergy_mc", "rareloader_mc",
                          "level_mc", "pvploader_mc", "ore_mc", "bond_mc", "crewRemind_mc", "highlightSelect_mc"]}],
     "text": {"title_mc": {"text": "Rising Empire", "face": "CCSmash", "font_size": 15,
                           "color": "#d4872e", "outline": 2, "outline_color": "#663300"},
              "population_tf": {"text": "Population: 40/200", "width": 160}}},
    {"id": "tools", "sprite": 455, "anchor": "bottom_center", "at": [267, -156],
     # icons the client loads at runtime (gamesettings DominationBattleButtonIcon,
     # SurvivalModeButtonIcon, campaign buttonIcon)
     "icons": [
         # "box": UILoader content is fitted to its 100x100 box; otherwise native size
         {"swf": "game/GeneralAssetGroup_UI.swf", "symbol": "DominanceGlobe_62.png",
          "at": "battleButtons_mc/battle01_bt/battle01_icon", "box": 100},
         {"swf": "game/GeneralAssetGroup_UI.swf", "symbol": "SurvivorMode_62.png",
          "at": "battleButtons_mc/battle02_bt/battle01_icon", "box": 100},
         {"swf": "game/GeneralAssetGroup_UI.swf", "symbol": "Campaign01_BattleMap_79.png",
          "at": "battleButtons_mc/battle03_bt/strategicMap_bt/iconContainer_mc"}],
     "hide": ["masteryHelp_bt", "badge_mc",
              "battleButtons_mc/battle01_bt/mapChooser_mc", "battleButtons_mc/battle01_bt/DominanceGlobe_mc",
              "battleButtons_mc/battle01_bt/battleBase01_icon", "battleButtons_mc/battle01_bt/battle01_icon",
              "battleButtons_mc/battle01_bt/battleBlitz_bt", "battleButtons_mc/battle01_bt/badge_mc",
              "battleButtons_mc/battle01_bt/mapChooser_btn_close", "battleButtons_mc/battle01_bt/bond_mc",
              "battleButtons_mc/battle02_bt/battleBase01_icon", "battleButtons_mc/battle02_bt/battle01_icon",
              "battleButtons_mc/battle02_bt/bond_mc",
              "battleButtons_mc/battle03_bt/mapChooser_mc", "battleButtons_mc/battle03_bt/home_bt",
              "battleButtons_mc/battle03_bt/exclamation_mc", "battleButtons_mc/battle03_bt/mapChooser_btn_close",
              "battleButtons_mc/battle03_bt/bond_mc"],
     "buttons": {"store_bt": "store", "inventory_bt": "inventory", "leaderboard_mc": "leaderboard",
                 "edit_bt": "move", "exit_bt": "cancel",
                 "battleButtons_mc/battle01_bt": "fleets", "battleButtons_mc/battle02_bt": "battle",
                 "battleButtons_mc/battle03_bt": "map"},
     "text": {"battleButtons_mc/battle02_bt/label_tf": "NEW"}},
]

ALIGN = {"0": "left", "1": "right", "2": "center", "3": "left"}


def log(msg):
    print(f"[hud] {msg}", flush=True)


def ffdec(*args):
    r = subprocess.run([str(FFDEC), *map(str, args)], capture_output=True, text=True, encoding="utf-8", errors="replace")
    if r.returncode != 0 or "FAIL" in (r.stdout or ""):
        print((r.stdout or "")[-3000:], (r.stderr or "")[-3000:])
        raise SystemExit(f"ffdec {args[0]} failed")
    return r


# ---------------------------------------------------------------- swf xml model

class Swf:
    def __init__(self, xml_path: Path):
        self.tree = ET.parse(xml_path)
        tags = self.tree.getroot().find("tags")
        self.sprites, self.texts, self.fonts, self.kind = {}, {}, {}, {}
        for t in tags:
            typ = t.get("type", "")
            cid = t.get("spriteId") or t.get("characterID") or t.get("shapeId") or t.get("buttonId") or t.get("fontID") or t.get("fontId")
            if cid is None:
                continue
            cid = int(cid)
            self.kind[cid] = typ
            if typ.startswith("DefineShape"):
                self.shapes = getattr(self, "shapes", {})
                self.shapes[cid] = t
            if typ == "DefineSpriteTag":
                self.sprites[cid] = t
            elif typ == "DefineEditTextTag":
                self.texts[cid] = t
            elif typ.startswith("DefineFont"):
                self.fonts[cid] = (t.get("fontName") or "").replace("\\u0000", "").strip()

    def char_bounds(self, cid, depth=0):
        """local bounds (x0, y0, x1, y1) in px of a shape, or of a sprite's frame-1 children."""
        sh = getattr(self, "shapes", {}).get(cid)
        if sh is not None:
            b = sh.find("shapeBounds")
            if b is not None:
                return (int(b.get("Xmin")) / 20, int(b.get("Ymin")) / 20, int(b.get("Xmax")) / 20, int(b.get("Ymax")) / 20)
        if cid in self.sprites and depth < 6:
            box = None
            for _, t in self.frame1(cid).items():
                cb = self.char_bounds(int(t.get("characterId")), depth + 1)
                if cb is None:
                    continue
                m = tag_matrix(t)
                pts = [apply(m, x, y) for x, y in ((cb[0], cb[1]), (cb[2], cb[1]), (cb[0], cb[3]), (cb[2], cb[3]))]
                r = (min(p[0] for p in pts), min(p[1] for p in pts), max(p[0] for p in pts), max(p[1] for p in pts))
                box = r if box is None else (min(box[0], r[0]), min(box[1], r[1]), max(box[2], r[2]), max(box[3], r[3]))
            return box
        return None

    def mask_rect(self, root, path):
        """union-free intersection of every flash mask layer (clipDepth) above the instance at path, in root px."""
        parent, m, rect = root, IDENTITY, None
        for name in path.split("/"):
            depth, tag = self.find_child(parent, name)
            for d, t in self.frame1(parent).items():
                cd = t.get("clipDepth")
                if t.get("placeFlagHasClipDepth") == "true" and cd and d < depth <= int(cd):
                    cb = self.char_bounds(int(t.get("characterId")))
                    if cb is None:
                        continue
                    mm = mat_mul(m, tag_matrix(t))
                    pts = [apply(mm, x, y) for x, y in ((cb[0], cb[1]), (cb[2], cb[1]), (cb[0], cb[3]), (cb[2], cb[3]))]
                    r = (min(p[0] for p in pts), min(p[1] for p in pts), max(p[0] for p in pts), max(p[1] for p in pts))
                    rect = r if rect is None else (max(rect[0], r[0]), max(rect[1], r[1]), min(rect[2], r[2]), min(rect[3], r[3]))
            m = mat_mul(m, tag_matrix(tag))
            parent = int(tag.get("characterId"))
        return rect

    def frame1(self, sprite_id):
        """PlaceObject tags of frame 1 (depth -> tag)."""
        out = {}
        sub = self.sprites[sprite_id].find("subTags")
        for t in sub:
            typ = t.get("type")
            if typ == "ShowFrameTag":
                break
            if typ.startswith("PlaceObject") and t.get("placeFlagHasCharacter") == "true":
                out[int(t.get("depth"))] = t
        return out

    def find_child(self, sprite_id, name):
        """name is an instance name, or '#<depth>' for unnamed placements."""
        for depth, t in self.frame1(sprite_id).items():
            if t.get("name") == name or name == f"#{depth}":
                return depth, t
        raise KeyError(f"{name} not found in sprite {sprite_id}")

    def resolve(self, root_sprite, path):
        """'a/b' -> (parent_sprite_id, depth, placeobject, matrix-from-root)."""
        parent, m = root_sprite, IDENTITY
        parts = path.split("/")
        for i, name in enumerate(parts):
            depth, tag = self.find_child(parent, name)
            m = mat_mul(m, tag_matrix(tag))
            if i == len(parts) - 1:
                return parent, depth, tag, m
            parent = int(tag.get("characterId"))
        raise KeyError(path)


IDENTITY = (1.0, 0.0, 0.0, 1.0, 0.0, 0.0)


def tag_matrix(tag):
    m = tag.find("matrix")
    if m is None:
        return IDENTITY
    a = float(m.get("scaleX", 1)) if m.get("hasScale") == "true" else 1.0
    d = float(m.get("scaleY", 1)) if m.get("hasScale") == "true" else 1.0
    b = float(m.get("rotateSkew0", 0)) if m.get("hasRotate") == "true" else 0.0
    c = float(m.get("rotateSkew1", 0)) if m.get("hasRotate") == "true" else 0.0
    return (a, b, c, d, float(m.get("translateX", 0)) / 20, float(m.get("translateY", 0)) / 20)


def mat_mul(p, q):
    """p then q in child space: result maps child coords -> p's parent coords."""
    a1, b1, c1, d1, tx1, ty1 = p
    a2, b2, c2, d2, tx2, ty2 = q
    return (a1 * a2 + c1 * b2, b1 * a2 + d1 * b2, a1 * c2 + c1 * d2, b1 * c2 + d1 * d2,
            a1 * tx2 + c1 * ty2 + tx1, b1 * tx2 + d1 * ty2 + ty1)


def apply(m, x, y):
    a, b, c, d, tx, ty = m
    return a * x + c * y + tx, b * x + d * y + ty


# ---------------------------------------------------------------- stripping

def remove_depth(swf: Swf, sprite_id: int, depth: int):
    """Drop a display-list depth from a sprite: its placement plus later moves/removes."""
    sub = swf.sprites[sprite_id].find("subTags")
    for t in list(sub):
        typ = t.get("type", "")
        if (typ.startswith("PlaceObject") or typ.startswith("RemoveObject")) and t.get("depth") == str(depth):
            sub.remove(t)


def strip_texts(swf: Swf):
    for sid in list(swf.sprites):
        sub = swf.sprites[sid].find("subTags")
        for t in list(sub):
            if t.get("type", "").startswith("PlaceObject") and t.get("characterId") and int(t.get("characterId")) in swf.texts:
                remove_depth(swf, sid, int(t.get("depth")))


# ---------------------------------------------------------------- rendering

def svg_origin(svg_path: Path):
    """jpexs svg: <svg width height><g transform="matrix(1,0,0,1,ox,oy)"> -> bounds.min = (-ox, -oy)."""
    s = svg_path.read_text(encoding="utf-8")
    w = float(re.search(r'width="([\d.]+)px"', s).group(1))
    h = float(re.search(r'height="([\d.]+)px"', s).group(1))
    m = re.search(r'<g transform="matrix\(([^)]*)\)"', s)
    ox, oy = (float(v) for v in m.group(1).split(",")[4:6]) if m else (0.0, 0.0)
    return -ox, -oy, w, h


def render(swf_path: Path, ids, kinds, out: Path, frame: int = 1):
    """Render one frame (default 1) of each character id -> {id: (png, minx, miny, w, h)}."""
    out.mkdir(parents=True, exist_ok=True)
    sprite_ids = [i for i in ids if kinds[i] == "DefineSpriteTag"]
    button_ids = [i for i in ids if kinds[i].startswith("DefineButton")]
    result = {}
    for itemtype, group in (("sprite", sprite_ids), ("button", button_ids)):
        if not group:
            continue
        sel = ",".join(map(str, sorted(set(group))))
        frames = ",".join(f"{i}:{frame}" for i in sorted(set(group)))
        pre = ["-selectid", sel] + (["-select", frames] if itemtype == "sprite" else [])
        ffdec("-zoom", ZOOM, "-format", f"{itemtype}:png", *pre, "-export", itemtype, out / "png", swf_path)
        ffdec("-format", f"{itemtype}:svg", *pre, "-export", itemtype, out / "svg", swf_path)
    if not (out / "png").exists():
        return result
    for d in (out / "png").iterdir():
        m = re.match(r"Define\w+?_(\d+)", d.name)
        if not m:
            continue
        cid = int(m.group(1))
        png = (d / f"{frame}.png" if (d / f"{frame}.png").exists() else d / "1.png") if d.is_dir() else d
        if d.is_dir() and not png.exists():
            pngs = sorted(d.glob("*.png"))
            png = pngs[0] if pngs else None
        svg_dir = out / "svg" / d.name
        svgs = sorted(svg_dir.glob("*.svg")) if svg_dir.is_dir() else sorted((out / "svg").glob(d.stem + "*.svg"))
        if png is None or not svgs:
            continue
        result[cid] = (png, *svg_origin(svgs[0]))
    return result


# ---------------------------------------------------------------- labels / fonts

def label_style(swf: Swf, text_id: int):
    t = swf.texts[text_id]
    b = t.find("bounds")
    xmin, ymin = int(b.get("Xmin")) / 20, int(b.get("Ymin")) / 20
    xmax, ymax = int(b.get("Xmax")) / 20, int(b.get("Ymax")) / 20
    init = html.unescape(t.get("initialText", ""))
    face = re.search(r'face="([^"]+)"', init)
    color = re.search(r'color="(#[0-9a-fA-F]{6})"', init)
    if not color and t.find("textColor") is not None:
        c = t.find("textColor")
        color_hex = "#%02x%02x%02x" % (int(c.get("red")), int(c.get("green")), int(c.get("blue")))
    else:
        color_hex = color.group(1) if color else "#ffffff"
    font_id = int(t.get("fontId", -1))
    return {
        "rect": (xmin + 2, ymin + 2, xmax - xmin - 4, ymax - ymin - 4),
        "font_size": int(t.get("fontHeight", 240)) / 20,
        "color": color_hex,
        "align": ALIGN.get(t.get("align", "0"), "left"),
        "face": face.group(1) if face else swf.fonts.get(font_id, ""),
        "font_id": font_id,
    }


def glow_outlines(tag):
    """every GlowFilter on a text placement, outermost last -> [(outline px, color)]."""
    out = []
    for f in tag.iter("item"):
        if f.get("type") == "GLOWFILTER" and f.get("innerGlow") != "true":
            c = f.find("glowColor")
            col = "#%02x%02x%02x" % (int(c.get("red")), int(c.get("green")), int(c.get("blue"))) if c is not None else "#000000"
            out.append((max(1, round(float(f.get("blurX", 2)) / 2)), col))
    return out


def glow_outline(tag):
    """GlowFilter on a text placement -> (outline px, color)."""
    for f in tag.iter("item"):
        if f.get("type") == "GLOWFILTER":
            c = f.find("glowColor")
            col = "#%02x%02x%02x" % (int(c.get("red")), int(c.get("green")), int(c.get("blue"))) if c is not None else "#000000"
            return max(1, round(float(f.get("blurX", 2)) / 2)), col
    return 0, "#000000"


# text fields reference device fonts (no glyphs); the client maps faces onto these embedded fonts
# (resources.FontMapperLatin_*). keys are matched against the lowercased face name.
EMBEDDED_FONTS = [
    ("ccsmash", "CCSmashEmbed"),
    ("heavy", "FuturaStdHeavyEmbed"),
    ("condensed", "FuturaStdCondExtraBdEmbed"),
    ("extbd", "FuturaStdCondExtraBdEmbed"),
    ("", "FuturaStdMediumEmbed"),
]


def export_fonts(zgame_swf: Path, cache: Path, project: Path, res_path):
    """-> {embedded font name: res path}; only fonts with outlines are written by jpexs."""
    out = cache / "fonts"
    if not any(out.glob("*.ttf")):
        out.mkdir(parents=True, exist_ok=True)
        ffdec("-format", "font:ttf", "-export", "font", out, zgame_swf)
    dest = project / "art" / "hud" / "fonts"
    dest.mkdir(parents=True, exist_ok=True)
    mapping = {}
    for ttf in out.glob("*.ttf"):
        name = ttf.stem.rsplit("_", 1)[-1]
        target = dest / f"{name}.ttf"
        shutil.copyfile(ttf, target)
        mapping[name] = res_path(target)
    return mapping


def font_for_face(face: str, fonts: dict):
    f = face.lower()
    for key, name in EMBEDDED_FONTS:
        if key in f and name in fonts:
            return fonts[name]
    return None


def png_size(path: Path):
    import struct
    with open(path, "rb") as f:
        head = f.read(24)
    if head[:8] == b"\x89PNG\r\n\x1a\n":
        return struct.unpack(">II", head[16:24])
    raise ValueError(f"not a png: {path}")


def icon_file(ffdec_export, swf_rel: str, symbol: str):
    """Bitmap symbol from a runtime asset SWF (assets/<swf_rel>)."""
    root = Path(__file__).resolve().parent.parent
    swf = root / "assets" / "sol_assets_octdict" / "assets" / swf_rel
    out = ffdec_export(swf, "image,symbolClass", "img_" + swf_rel.replace("/", "_").removesuffix(".swf"))
    ids = {}
    for csv_path in out.rglob("*.csv"):
        for line in csv_path.read_text(encoding="utf-8").splitlines():
            cid, _, name = line.partition(";")
            ids[name.strip('"')] = cid
    cid = ids.get(symbol)
    if cid is None:
        return None
    for f in (out / "images").glob(f"{cid}_*"):
        if f.suffix == ".png":
            return f
    return None


# ---------------------------------------------------------------- main entry

def export_hud(zgame_swf: Path, project: Path, ffdec_export, res_path):
    root = Path(__file__).resolve().parent.parent
    cache = root / "reference" / "export_cache" / "hud"
    cache.mkdir(parents=True, exist_ok=True)
    xml_path = cache / "ZGame.xml"
    if not xml_path.exists():
        log("swf2xml (one-time, ~15s)")
        ffdec("-swf2xml", zgame_swf, xml_path)

    key = hashlib.sha1((json.dumps(PANELS, sort_keys=True) + str(zgame_swf.stat().st_mtime_ns)
                        + Path(__file__).read_text(encoding="utf-8")).encode()).hexdigest()
    stamp = cache / "layout.json"
    if stamp.exists():
        cached = json.loads(stamp.read_text(encoding="utf-8"))
        if cached.get("key") == key and all((project / p.removeprefix("res://")).exists() for p in cached.get("files", [])):
            log("cached")
            return cached["hud"]

    swf = Swf(xml_path)
    labels_src, buttons_src, fonts_used = {}, {}, set()

    # collect labels/buttons on the pristine model, then strip
    repeats_src, icons_src = {}, {}
    for p in PANELS:
        labels_src[p["id"]] = []
        for path, spec in p["text"].items():
            spec = spec if isinstance(spec, dict) else {"text": spec}
            parent, depth, tag, m = swf.resolve(p["sprite"], path)
            tid = int(tag.get("characterId"))
            st = label_style(swf, tid)
            fonts_used.add(st["font_id"])
            outline = (spec["outline"], spec.get("outline_color", "#000000")) if "outline" in spec else glow_outline(tag)
            labels_src[p["id"]].append((m, st, spec, outline, path))
        buttons_src[p["id"]] = []
        for path, action in p["buttons"].items():
            parent, depth, tag, m = swf.resolve(p["sprite"], path)
            buttons_src[p["id"]].append((path, action, int(tag.get("characterId")), m, parent, depth))
        repeats_src[p["id"]] = []
        for r in p.get("repeat", []):
            def pt(v):
                return v if isinstance(v, list) else swf.resolve(p["sprite"], v)[3][4:6]
            (x0, y0), (x1, y1) = pt(r["from"]), pt(r["to"])
            for i in range(r["count"]):
                k = i / max(r["count"] - 1, 1)
                repeats_src[p["id"]].append((r["sprite"], (1, 0, 0, 1, x0 + (x1 - x0) * k, y0 + (y1 - y0) * k)))
        icons_src[p["id"]] = [(ic, swf.resolve(p["sprite"], ic["at"])[3]) for ic in p.get("icons", [])]

    hidden = [swf.resolve(p["sprite"], path)[:2] for p in PANELS for path in p["hide"]]
    hidden += [swf.resolve(r["sprite"], path)[:2] for p in PANELS for r in p.get("repeat", []) for path in r.get("hide", [])]
    strip_texts(swf)
    for parent, depth in hidden:
        remove_depth(swf, parent, depth)
    parts_xml = cache / "parts.xml"
    swf.tree.write(parts_xml, encoding="utf-8", xml_declaration=True)
    for p in PANELS:
        for _, _, _, _, parent, depth in buttons_src[p["id"]]:
            remove_depth(swf, parent, depth)
    bg_xml = cache / "bg.xml"
    swf.tree.write(bg_xml, encoding="utf-8", xml_declaration=True)

    log("xml2swf (2 variants)")
    ffdec("-xml2swf", parts_xml, cache / "parts.swf")
    ffdec("-xml2swf", bg_xml, cache / "bg.swf")

    log("rendering panels and buttons")
    for d in ("render_bg", "render_parts"):
        shutil.rmtree(cache / d, ignore_errors=True)
    bg = render(cache / "bg.swf", [p["sprite"] for p in PANELS], swf.kind, cache / "render_bg")
    btn_ids = [b[2] for p in PANELS for b in buttons_src[p["id"]]] + [r[0] for p in PANELS for r in repeats_src[p["id"]]]
    parts = render(cache / "parts.swf", btn_ids, swf.kind, cache / "render_parts") if btn_ids else {}

    font_paths = export_fonts(zgame_swf, cache, project, res_path)
    art = project / "art" / "hud"
    art.mkdir(parents=True, exist_ok=True)
    files = list(font_paths.values())

    def copy_png(src: Path, name: str) -> str:
        target = art / f"{name}.png"
        shutil.copyfile(src, target)
        files.append(res_path(target))
        return res_path(target)

    panels_out = []
    for p in PANELS:
        items = []
        png, minx, miny, w, h = bg[p["sprite"]]
        items.append({"type": "image", "tex": copy_png(png, f"{p['id']}_bg"), "pos": [minx, miny], "size": [w, h]})
        for path, action, cid, m, _, _ in buttons_src[p["id"]]:
            if cid not in parts:
                log(f"warning: no render for {p['id']}/{path} ({cid})")
                continue
            bpng, bx, by, bw, bh = parts[cid]
            x0, y0 = apply(m, bx, by)
            items.append({"type": "image", "tex": copy_png(bpng, f"{p['id']}_{path.replace('/', '_')}"),
                          "pos": [x0, y0], "size": [bw * m[0], bh * m[3]], "action": action})
        for i, (cid, m) in enumerate(repeats_src[p["id"]]):
            if cid not in parts:
                continue
            rpng, rx, ry, rw, rh = parts[cid]
            x0, y0 = apply(m, rx, ry)
            items.append({"type": "image", "tex": copy_png(rpng, f"{p['id']}_repeat_{cid}"), "pos": [x0, y0], "size": [rw, rh]})
        for ic, m in icons_src[p["id"]]:
            src = icon_file(ffdec_export, ic["swf"], ic["symbol"])
            if src is None:
                log(f"warning: icon {ic['symbol']} not found")
                continue
            w, h = (ic["box"], ic["box"]) if "box" in ic else png_size(src)  # bitmaps are 1x
            items.append({"type": "image", "tex": copy_png(src, f"{p['id']}_icon_{Path(ic['symbol']).stem}"),
                          "pos": [m[4], m[5]], "size": [w * m[0], h * m[3]]})
        for m, st, spec, (outline, ocol), lpath in labels_src[p["id"]]:
            rx, ry, rw, rh = st["rect"]
            rw = spec.get("width", rw)
            x0, y0 = apply(m, rx, ry)
            item = {"type": "label", "path": lpath, "text": spec["text"], "pos": [x0, y0], "size": [rw * m[0], rh * m[3]],
                    "font_size": round(spec.get("font_size", st["font_size"]) * m[3], 1),
                    "color": spec.get("color", st["color"]), "align": spec.get("align", st["align"])}
            font = font_for_face(spec.get("face", st["face"]), font_paths)
            if font:
                item["font"] = font
            if outline:
                item["outline"], item["outline_color"] = outline, ocol
            items.append(item)
        # normalise so the panel bounding box starts at (0, 0)
        boxes = [(i["pos"][0], i["pos"][1], i["pos"][0] + i["size"][0], i["pos"][1] + i["size"][1]) for i in items if i["type"] == "image"]
        bx0 = min(b[0] for b in boxes)
        by0 = min(b[1] for b in boxes)
        for i in items:
            i["pos"] = [round(i["pos"][0] - bx0, 2), round(i["pos"][1] - by0, 2)]
            i["size"] = [round(i["size"][0], 2), round(i["size"][1], 2)]
        panels_out.append({"id": p["id"], "anchor": p["anchor"], "offset": p["at"], "items": items})

    hud = {"scale": 1.0, "panels": panels_out}
    stamp.write_text(json.dumps({"key": key, "hud": hud, "files": files}, indent=1), encoding="utf-8")
    log(f"{len(panels_out)} panels, {len(files)} files")
    return hud

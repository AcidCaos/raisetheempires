"""Dump the display hierarchy of UI SWFs (root timeline frame 1 + exported symbols) to a text file.

    python tools/ui_probe.py displays/dialogs/PU_LevelUp.swf [more.swf ...] > reference/ui_tree.txt
    python tools/ui_probe.py --zgame GS_Store            # exported ZGame symbols whose class matches

Used to write the screen configs in tools/ui_export.py (instance paths, text fields, buttons).
"""
import html
import re
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import hud_export as h  # noqa: E402

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "assets" / "sol_assets_octdict" / "assets"
CACHE = ROOT / "reference" / "export_cache" / "ui_xml"


def xml_for(swf: Path) -> Path:
    CACHE.mkdir(parents=True, exist_ok=True)
    out = CACHE / (swf.stem + ".xml")
    if not out.exists() or out.stat().st_mtime < swf.stat().st_mtime:
        subprocess.run([str(h.FFDEC), "-swf2xml", str(swf), str(out)], capture_output=True)
    return out


def text_of(swf, cid):
    raw = html.unescape(swf.texts[cid].get("initialText", ""))
    return re.sub(r"<[^>]+>", "", raw).strip()[:50]


def walk(swf, sid, depth, max_depth, out):
    for d, t in sorted(swf.frame1(sid).items()):
        cid = int(t.get("characterId"))
        k = swf.kind.get(cid, "?").replace("Define", "").replace("Tag", "")
        extra = ""
        if cid in swf.texts:
            st = h.label_style(swf, cid)
            extra = f"  TEXT {st['face']} {st['font_size']} \"{text_of(swf, cid)}\""
        out.append("  " * depth + f"{t.get('name') or '#' + str(d)} [{k} {cid}]{extra}")
        if k == "Sprite" and depth < max_depth:
            walk(swf, cid, depth + 1, max_depth, out)


def root_frame1(swf):
    out = {}
    for t in swf.tree.getroot().find("tags"):
        typ = t.get("type", "")
        if typ == "ShowFrameTag":
            break
        if typ.startswith("PlaceObject") and t.get("characterId"):
            out[int(t.get("depth"))] = t
    return out


def symbols(swf):
    for t in swf.tree.getroot().find("tags"):
        if t.get("type") == "SymbolClassTag":
            return list(zip([int(x.text) for x in t.find("tags")], [x.text for x in t.find("names")]))
    return []


def main():
    args = sys.argv[1:]
    out = []
    if args and args[0] == "--zgame":
        swf = h.Swf(ROOT / "reference" / "export_cache" / "hud" / "ZGame.xml")
        for cid, name in symbols(swf):
            if any(a.lower() in name.lower() for a in args[1:]) and cid in swf.sprites:
                out.append(f"== ZGame {name} ({cid})")
                walk(swf, cid, 1, 3, out)
    else:
        for a in args:
            swf_path = ASSETS / a
            swf = h.Swf(xml_for(swf_path))
            out.append(f"== {a}")
            for d, t in sorted(root_frame1(swf).items()):
                cid = int(t.get("characterId"))
                out.append(f"  ROOT {t.get('name') or '#' + str(d)} [{swf.kind.get(cid)} {cid}]")
                if cid in swf.sprites:
                    walk(swf, cid, 2, 4, out)
    print("\n".join(out))


if __name__ == "__main__":
    main()

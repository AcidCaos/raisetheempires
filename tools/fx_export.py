"""Combat FX movieclips (gamesettings animations with -movie="1": Weapon_FX.swf, Consumables.swf ...).

The firing / hit / miss / death FX of every unit and weapon are flash timelines, not sprite sheets.
Each one is exported with tools/swf_timeline.py and played by scripts/world/flash_clip.gd
(FireAndForgetAnimation: plays once, then removes itself).
Output: data/fx_clips.json {"libs": {swf: lib}, "anims": {anim name: [swf, cid]}}, art/fx/*.png
"""
import json
import shutil
from pathlib import Path

import swf_timeline
import ui_export
import ui_probe

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "assets" / "sol_assets_octdict"
CACHE = ROOT / "reference" / "export_cache" / "fx"


def log(msg):
    print(f"[fx] {msg}", flush=True)


def export_fx(catalog: dict, project: Path, res_path) -> dict:
    want = {}   # swf rel path -> {anim name: symbol name}
    for f in catalog.get("fx", {}).values():
        if f and f.get("movie"):
            rel, sym = f["movie"].split(".swf/")
            want.setdefault(rel + ".swf", {})[f["anim"]] = sym
    key = json.dumps(want, sort_keys=True) + Path(__file__).read_text(encoding="utf-8")
    stamp = CACHE / "fx.json"
    art = project / "art" / "fx"
    if stamp.exists():
        cached = json.loads(stamp.read_text(encoding="utf-8"))
        if cached.get("key") == key and all((project / f.removeprefix("res://")).exists() for f in cached["files"]):
            log("cached")
            return cached["data"]
    shutil.rmtree(CACHE, ignore_errors=True)
    CACHE.mkdir(parents=True)
    shutil.rmtree(art, ignore_errors=True)
    art.mkdir(parents=True)
    files = []
    out = {"libs": {}, "anims": {}}
    for rel, anims in sorted(want.items()):
        swf_path = ASSETS / rel
        if not swf_path.exists():
            log(f"missing {rel}")
            continue
        swf = ui_export.Model(ui_export.swf_xml(swf_path))
        by_name = {n: c for c, n in ui_probe.symbols(swf)}
        roots = {a: by_name[s] for a, s in anims.items() if s in by_name}
        missing = sorted(set(anims) - set(roots))
        if missing:
            log(f"{rel}: no symbol for {missing[:8]}")
        tag = Path(rel).stem

        def put(png, name, tag=tag):
            dest = art / f"{tag}_{name}.png"
            shutil.copyfile(png, dest)
            files.append(res_path(dest))
            return res_path(dest)

        lib = swf_timeline.export(swf_path, swf, roots, CACHE / tag, put)
        out["libs"][tag] = lib
        for a, cid in roots.items():
            out["anims"][a] = [tag, str(cid)]
        log(f"{rel}: {len(roots)} fx, {len(lib['clips'])} clips, {len(lib['images'])} images, {len(lib['baked'])} baked")
    stamp.write_text(json.dumps({"key": key, "data": out, "files": files}), encoding="utf-8")
    return out


def _root_timeline(swf):
    """main timeline display lists (swf_timeline.timeline for the root tag list)."""
    class _Root:
        pass
    fake = _Root()
    fake.sprites = {"root": swf.tree.getroot().find("tags")}
    # swf_timeline.timeline reads swf.sprites[sid].find("subTags"): wrap the root tag list
    import xml.etree.ElementTree as ET
    wrap = ET.Element("item")
    sub = ET.SubElement(wrap, "subTags")
    for t in swf.tree.getroot().find("tags"):
        sub.append(t)
    fake.sprites = {"root": wrap}
    return swf_timeline.timeline(fake, "root")


def export_villain_victories(settings: dict, project: Path, res_path) -> dict:
    """villain items' "victory" image (assets/game/villains/victories/Boss_NN_win.swf): BattleSelectPopup plays the
    movie in clipAnchor_mc at the image's -fps. Exported as a flash timeline (transparent, played by FlashClip)."""
    out = {}
    art = project / "art" / "villain_victory"
    shutil.rmtree(art, ignore_errors=True)
    art.mkdir(parents=True, exist_ok=True)
    for it in settings["items"]["item"]:
        if it.get("-type") != "villain":
            continue
        ims = it.get("image") if isinstance(it.get("image"), list) else [it.get("image") or {}]
        v = next((i for i in ims if i.get("-name") == "victory"), None)
        if not v:
            continue
        src = ASSETS / v["-url"]
        if not src.exists():
            continue
        swf = ui_export.Model(ui_export.swf_xml(src))
        frames = _root_timeline(swf)
        used = {e[0] for f in frames for e in f.values()}
        sprites = {f"s{c}": c for c in used if swf.kind.get(c) == "DefineSpriteTag"}
        tag = src.stem

        def put(png, name, tag=tag):
            dest = art / f"{tag}_{name}.png"
            shutil.copyfile(png, dest)
            return res_path(dest)

        lib = swf_timeline.export(src, swf, sprites, CACHE / "victory" / tag, put) if sprites else             {"roots": {}, "images": {}, "clips": {}, "baked": {}}
        shapes = [c for c in used if swf.kind.get(c, "").startswith(("DefineShape", "DefineBits")) and str(c) not in lib["images"]]
        rs = swf_timeline.render_shapes(src, shapes, CACHE / "victory" / tag / "root_shapes")
        for c, (png, x, y, w, hh) in rs.items():
            lib["images"][str(c)] = {"tex": put(png, f"shape_{c}"), "pos": [round(x, 2), round(y, 2)], "size": [round(w, 2), round(hh, 2)]}
        lib["clips"]["root"] = [[[d, str(e[0]), *[round(x, 4) for x in e[1:7]], round(e[7], 3), e[8]]
                                 for d, e in sorted(f.items())] for f in frames]
        out[it["-code"]] = {"lib": lib, "fps": float(v.get("-fps", 15))}
    log(f"villain victory clips: {len(out)}")
    return out

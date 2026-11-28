"""Battle + strategic map art (M5).

battle:    CombatBackgroundDefault.swf {Land,Sea,Air}{Top,Bottom}{Background,Foreground}, CombatUI.swf
           CombatMaskA/B + SplitScreenLine. Stage is 760x640 flash px (BattleRendererComponent).
strategic: StrategicMap_v3.swf background, chapter regions (normal/done states + anchor) per island group
           (root placement "C000_C003_C004" -> region1=C000, region2=C003, region3=C004), path lines.
Output: data/battle.json, art/battle/*.png
"""
import json
import shutil
from pathlib import Path

import hud_export as h
import swf_timeline
import ui_export
import ui_probe

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "assets" / "sol_assets_octdict" / "assets"
CACHE = ROOT / "reference" / "export_cache" / "battle"


def log(msg):
    print(f"[battle] {msg}", flush=True)


def _model(rel):
    return ui_export.Model(ui_export.swf_xml(ASSETS / rel))


def export_battle(project: Path, res_path) -> dict:
    stamp = CACHE / "battle.json"
    src_key = Path(__file__).read_text(encoding="utf-8")
    art = project / "art" / "battle"
    if stamp.exists():
        cached = json.loads(stamp.read_text(encoding="utf-8"))
        if cached.get("key") == src_key and all((project / f.removeprefix("res://")).exists() for f in cached["files"]):
            log("cached")
            return cached["data"]
    shutil.rmtree(CACHE, ignore_errors=True)
    CACHE.mkdir(parents=True)
    shutil.rmtree(art, ignore_errors=True)
    art.mkdir(parents=True)
    files = []

    def put(png, name):
        dest = art / f"{name}.png"
        shutil.copyfile(png, dest)
        files.append(res_path(dest))
        return res_path(dest)

    def symbols_render(rel, names, sub):
        swf = _model(rel)
        ids = {n: c for c, n in ui_probe.symbols(swf) if n in names}
        out = h.render(ASSETS / rel, list(ids.values()), swf.kind, CACHE / sub)
        res = {}
        for n, cid in ids.items():
            if cid in out:
                png, x, y, w, hh = out[cid]
                res[n] = {"tex": put(png, n), "pos": [x, y], "size": [w, hh]}
        return res

    names = [f"{t}{s}{l}" for t in ("Land", "Sea", "Air") for s in ("Top", "Bottom") for l in ("Background", "Foreground")]
    backgrounds = symbols_render("game/combat/CombatBackgroundDefault.swf", names, "bg")
    ui = symbols_render("game/combat/CombatUI.swf", ["CombatMaskA", "CombatMaskB", "SplitScreenLine"], "ui")
    log(f"backgrounds {len(backgrounds)}, ui {len(ui)}")
    # the same backgrounds as live timelines (drifting clouds, rolling sea, scrolling land)
    bg_rel = "game/combat/CombatBackgroundDefault.swf"
    bg_swf = _model(bg_rel)
    bg_ids = {n: c for c, n in ui_probe.symbols(bg_swf) if n in names}
    clips = swf_timeline.export(ASSETS / bg_rel, bg_swf, bg_ids, CACHE / "tl", put)
    log(f"background timelines: {len(clips['clips'])} clips, {len(clips['images'])} images, {len(clips['baked'])} baked")

    # strategic map
    rel = "displays/screens/StrategicMap_v3.swf"
    swf = _model(rel)
    root = ui_probe.root_frame1(swf)
    want, layout = [], {}
    for d, t in sorted(root.items()):
        cid = int(t.get("characterId"))
        gm = h.tag_matrix(t)
        name = t.get("name")
        if name is None:
            want.append(cid)
            layout["background"] = (cid, gm)
            continue
        maps = name.split("_")
        for rd, rt in swf.frame1(cid).items():
            rname = rt.get("name") or ""
            rm = h.mat_mul(gm, h.tag_matrix(rt))
            rid = int(rt.get("characterId"))
            if rname.startswith("region"):
                idx = int(rname[6:]) - 1
                if idx >= len(maps):
                    continue
                entry = {"states": {}, "anchor": None}
                for sd, st in swf.frame1(rid).items():
                    sn = st.get("name") or ""
                    sm = h.mat_mul(rm, h.tag_matrix(st))
                    sid = int(st.get("characterId"))
                    if sn in ("normal", "done"):
                        entry["states"][sn] = (sid, sm)
                        want.append(sid)
                    elif sn == "anchor_mc":
                        entry["anchor"] = [round(sm[4], 1), round(sm[5], 1)]
                layout[maps[idx]] = entry
            elif rname in ("dottedLine", "solidLine"):
                layout.setdefault("_lines", []).append((name + "_" + rname, rid, rm))
                want.append(rid)
    out = h.render(ASSETS / rel, sorted(set(want)), swf.kind, CACHE / "map")

    def placed(cid, m, name):
        if cid not in out:
            return None
        png, x, y, w, hh = out[cid]
        return {"tex": put(png, name), "pos": [round(m[4] + x * m[0], 1), round(m[5] + y * m[3], 1)],
                "size": [round(w * m[0], 1), round(hh * m[3], 1)]}

    smap = {"size": [1520, 640], "maps": {}, "lines": []}
    bc, bm = layout["background"]
    smap["background"] = placed(bc, bm, "map_background")
    for code, e in layout.items():
        if code.startswith("_") or code == "background":
            continue
        smap["maps"][code] = {"anchor": e["anchor"],
                              "states": {sn: placed(sid, sm, f"map_{code}_{sn}") for sn, (sid, sm) in e["states"].items()}}
    for lname, rid, rm in layout.get("_lines", []):
        p = placed(rid, rm, f"line_{lname}")
        if p:
            smap["lines"].append(dict(p, name=lname))
    log(f"strategic map: {len(smap['maps'])} chapters, {len(smap['lines'])} lines")
    data = {"stage": [760, 640], "backgrounds": backgrounds, "bg_clips": clips, "ui": ui, "formations": {}, "strategic": smap}
    stamp.write_text(json.dumps({"key": src_key, "data": data, "files": files}), encoding="utf-8")
    return data

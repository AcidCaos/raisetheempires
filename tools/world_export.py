"""Island objects for the Godot client: item art manifest, animations, roads and object placement.

The manifest maps the URLs used by settings data, e.g.
    assets/game/props/Props.swf/Prop_Rock_02_SW.png
to exported files under art/<swf path without .swf>/<symbol>. It is generic: any item URL works,
only the SWFs actually referenced get exported (cached by build.ffdec_export).
"""
import json
import shutil
from pathlib import Path

ROADS_SWF_URL = "assets/game/roads/roads.swf"
# RoadTileSetManager.onRoadLoaded: junction index -> symbol
ROAD_TILES = {
    0: "road_X_SW.png", 9: "road_X_SW.png",
    1: "road_corner_N.png", 2: "road_corner_W.png", 3: "road_corner_S.png", 4: "road_corner_E.png",
    5: "road_t_NE.png", 6: "road_t_SE.png", 7: "road_t_SW.png", 8: "road_t_NW.png",
    10: "road_straight_SW.png", 11: "road_straight_SE.png",
    12: "road_end_SW.png", 13: "road_end_NW.png", 14: "road_end_NE.png", 15: "road_end_SE.png",
}


def as_list(v):
    if v is None:
        return []
    return v if isinstance(v, list) else [v]


def pair(s, default=(0.0, 0.0)):
    if not s:
        return list(default)
    a, b = s.split(",")[:2]
    return [float(a), float(b)]


class Manifest:
    """URL -> res:// path, exporting SWFs on demand."""

    def __init__(self, assets: Path, project: Path, ffdec_export, symbol_files, res_path):
        self.assets, self.project = assets, project
        self.ffdec_export, self.symbol_files, self.res_path = ffdec_export, symbol_files, res_path
        self._swf_symbols = {}
        self.resolved, self.missing = {}, set()

    def _symbols(self, swf_rel: str) -> dict:
        if swf_rel not in self._swf_symbols:
            swf = self.assets / swf_rel
            if not swf.exists():
                self._swf_symbols[swf_rel] = None
            else:
                name = "art_" + swf_rel.replace("/", "_").removesuffix(".swf")
                self._swf_symbols[swf_rel] = self.symbol_files(self.ffdec_export(swf, "image,symbolClass", name))
        return self._swf_symbols[swf_rel]

    def get(self, url: str):
        if url in self.resolved:
            return self.resolved[url]
        if url in self.missing:
            return None
        rel = url.removeprefix("assets/")
        res = None
        if ".swf/" in rel:
            swf_rel, symbol = rel.split(".swf/", 1)
            swf_rel += ".swf"
            files = self._symbols(swf_rel)
            src = files.get(symbol) if files else None
            if src:
                dest = self.project / "art" / swf_rel.removesuffix(".swf") / (Path(symbol).stem + src.suffix)
                res = self._copy(src, dest)
        else:
            src = self.assets / rel
            if src.exists():
                res = self._copy(src, self.project / "art" / rel)
        if res:
            self.resolved[url] = res
        else:
            self.missing.add(url)
        return res

    def _copy(self, src: Path, dest: Path) -> str:
        dest.parent.mkdir(parents=True, exist_ok=True)
        if not dest.exists() or dest.stat().st_size != src.stat().st_size:
            shutil.copyfile(src, dest)
        return self.res_path(dest)


def state_image_name(item: dict, state, state_machines: dict) -> str:
    """imageType of the object's current state (DefaultHouseStateMachine etc.), else the 'sw' image."""
    if state is None:
        return "sw"
    smv = item.get("stateMachineValues") or {}
    sm = state_machines.get(smv.get("-stateMachineName"))
    if not sm:
        return "sw"
    for st in as_list(sm.get("state")):
        if st.get("-stateName") == str(state):
            return st.get("-imageType") or "sw"
    return "sw"


def export_island(settings: dict, island_json: Path, manifest: Manifest, log) -> dict:
    with open(island_json, encoding="utf-8") as f:
        island = json.load(f)
    items = {i["-name"]: i for i in as_list(settings["items"]["item"]) if "-name" in i}
    state_machines = {m["-name"]: m for m in as_list(settings["stateMachines"]["stateMachine"])}
    animations = {a["-name"]: a for a in as_list(settings["animations"]["image"])}

    visuals, anim_out, objects = {}, {}, []
    for obj in island["objects"]:
        item = items.get(obj["itemName"])
        if not item:
            log(f"unknown item {obj['itemName']}")
            continue
        image_name = state_image_name(item, obj.get("state"), state_machines)
        key = f"{item['-name']}|{image_name}"
        if key not in visuals:
            visuals[key] = item_visual(item, image_name, manifest, animations, anim_out)
        x, y, _z = (int(float(v)) for v in obj["position"].split(","))
        objects.append([key, x, y])

    roads = set()
    for seg in island.get("roads", []):
        a, b = seg.split("|")
        (x0, y0), (x1, y1) = ([int(v) for v in p.split(",")] for p in (a, b))
        for x in range(min(x0, x1), max(x0, x1) + 1):
            for y in range(min(y0, y1), max(y0, y1) + 1):
                roads.add((x, y))
    road_tiles = {}
    for idx, symbol in ROAD_TILES.items():
        res = manifest.get(f"{ROADS_SWF_URL}/{symbol}")
        if res:
            road_tiles[str(idx)] = res

    missing = [k for k, v in visuals.items() if not v.get("texture") and not v.get("anims")]
    log(f"island: {len(objects)} objects, {len(visuals)} visuals, {len(anim_out)} animations, {len(roads)} road cells, "
        f"{len(manifest.resolved)} files, {len(manifest.missing)} missing urls")
    for url in sorted(manifest.missing):
        log(f"  missing art: {url}")
    return {
        "visuals": visuals, "animations": anim_out, "objects": objects,
        "roads": sorted([list(r) for r in roads]), "road_tiles": road_tiles, "missing": missing,
    }


def item_visual(item: dict, image_name: str, manifest: Manifest, animations: dict, anim_out: dict) -> dict:
    images = {im.get("-name"): im for im in as_list(item.get("image"))}
    im = images.get(image_name) or images.get("sw") or {}
    v = {
        "code": item.get("-code"), "type": item.get("-type"), "subtype": item.get("-subtype"),
        "size": [int(float(item.get("sizeX", 1))), int(float(item.get("sizeY", 1)))],
        "offset": pair(im.get("-offset")),
        "texture": manifest.get(im["-url"]) if im.get("-url") else None,
        "anims": [],
    }
    for a in as_list(im.get("animation")):
        name = a.get("-name")
        if name and add_animation(name, animations, manifest, anim_out):
            v["anims"].append({"name": name, "anchor": pair(a.get("-anchorPoint"))})
    return v


STORE_TABS = ["Houses", "Military", "Industry", "Government", "Units", "Decorations"]
CATALOG_MAX_LEVEL = 20


def export_catalog(settings: dict, island_json: Path, manifest: Manifest, log) -> dict:
    """Art + data the playable island needs (M4): store items up to CATALOG_MAX_LEVEL in the tabs seen in the
    video, every contract option of those buildings (units, crops), and the starting island's props.
    Each item lists all its images by name (state imageTypes, crop growth stages, icon)."""
    items = [i for i in as_list(settings["items"]["item"]) if "-name" in i]
    by_name = {i["-name"]: i for i in items}
    animations = {a["-name"]: a for a in as_list(settings["animations"]["image"])}
    cats = {c["-label"]: c for c in as_list(settings["buildCategories"]["category"])}

    store, chosen = {}, {}
    for tab in STORE_TABS:
        c = cats[tab]
        types = [(t.get("-name"), t.get("-subtypes", "")) for t in as_list(c["types"]["type"])]
        entries = []
        for it in items:
            if any(it.get("-type") == t and it.get("-subtype") in st.split(";") for t, st in types) \
                    and it.get("-buyable", "true") != "false" and "requiredDate" not in it \
                    and int(it.get("requiredLevel", "0") or 0) <= CATALOG_MAX_LEVEL:
                entries.append(it["-name"])
        store[tab] = {"icon": manifest.get(c["-icon"]) if c.get("-icon") else None, "items": entries}
        for n in entries:
            chosen[n] = by_name[n]
    # contract options (units for barracks, seeds for farms, ...)
    for it in items:
        rv = it.get("referenceValues")
        if isinstance(rv, dict) and rv.get("-referenceName") in chosen and "requiredDate" not in it                 and int(it.get("requiredLevel", "0") or 0) <= CATALOG_MAX_LEVEL:
            chosen[it["-name"]] = it
    with open(island_json, encoding="utf-8") as f:
        for o in json.load(f)["objects"]:
            if o["itemName"] in by_name:
                chosen[o["itemName"]] = by_name[o["itemName"]]
    # M5: ally islands (visiting Steele & co.), enemy fleets of quest fights and early campaign chapters
    by_code = {i.get("-code"): i for i in items if i.get("-code")}
    for f in sorted(island_json.parent.glob("*-island.json")):
        if f.name == island_json.name:
            continue
        for o in (json.loads(f.read_text(encoding="utf-8")).get("objects") or []):
            if o.get("itemName") in by_name:
                chosen[o["itemName"]] = by_name[o["itemName"]]

    def add_fleet(fleet):
        for sub in as_list(fleet):
            if isinstance(sub, dict):
                for k in sub:
                    if k.startswith("-") and k[1:] in by_code:
                        chosen[by_code[k[1:]]["-name"]] = by_code[k[1:]]
    for code, it in by_code.items():
        if it.get("-type") == "IslandGroup" and code[:1] in ("C",) and code[1:].isdigit() and int(code[1:]) <= 10:
            for isl in as_list(it.get("island")):
                add_fleet(isl.get("fleet"))
    qpath0 = island_json.parent.parent / "questsettings-converted.json"
    with open(qpath0, encoding="utf-8") as f:
        for q in as_list(json.load(f)["quests"]["quest"]):
            req = q.get("requires")
            if isinstance(req, dict) and req.get("_type") == "level" and int(req.get("_count", 0)) > CATALOG_MAX_LEVEL:
                continue
            for t in as_list((q.get("tasks") or {}).get("task")):
                if t.get("_action") == "fight":
                    add_fleet(t.get("fleet"))
                    bf = by_code.get(t.get("_item", ""))
                    if bf:
                        for b in as_list(bf.get("baddie")):
                            bi = by_code.get(b.get("-item"))
                            if bi:
                                chosen[bi["-name"]] = bi

    anim_out, out = {}, {}
    for name, it in chosen.items():
        imgs = {}
        for im in as_list(it.get("image")):
            if not im.get("-url") or im["-url"].startswith("Cursor_"):
                continue
            tex = manifest.get(im["-url"])
            if not tex:
                continue
            anims = []
            for a in as_list(im.get("animation")):
                if a.get("-name") and add_animation(a["-name"], animations, manifest, anim_out):
                    anims.append({"name": a["-name"], "anchor": pair(a.get("-anchorPoint"))})
            entry = {"texture": tex, "offset": pair(im.get("-offset")), "anims": anims}
            for w in as_list(im.get("wake"))[:1]:   # ship wake / water ripple (BattleUnit.getWake)
                if w.get("-name") and add_animation(w["-name"], animations, manifest, anim_out):
                    entry["wake"] = {"name": w["-name"], "anchor": pair(w.get("-anchorPoint"))}
            imgs[im.get("-name", "sw")] = entry
        ref_icon = None
        rimg = it.get("referenceImage")
        if isinstance(rimg, dict):
            for d in as_list(rimg.get("define")):
                if d.get("-name") == "$Icon":
                    ref_icon = manifest.get(d["-value"])
        out[name] = {
            "code": it.get("-code"), "type": it.get("-type"), "subtype": it.get("-subtype"),
            "size": [int(float(it.get("sizeX", 1))), int(float(it.get("sizeY", 1)))],
            "cost": it.get("cost", {}), "level": int(it.get("requiredLevel", "0") or 0),
            "population": int((it.get("requiredPopulation") or "0").split(",")[0] or 0)
            if isinstance(it.get("requiredPopulation"), str) else 0,
            "unit_class": it.get("-unitClass"), "strength": (it.get("unit") or {}).get("-strength") if isinstance(it.get("unit"), dict) else None,
            "reference_name": (it.get("referenceValues") or {}).get("-referenceName") if isinstance(it.get("referenceValues"), dict) else None,
            "duration": next((d.get("-value") for d in as_list((it.get("referenceValues") or {}).get("define")) if d.get("-maturingDuration")), None)
            if isinstance(it.get("referenceValues"), dict) else None,
            "images": imgs, "ref_icon": ref_icon, "art_ok": "sw" in imgs or bool(imgs),
        }
    for tab in store.values():
        tab["items"] = [n for n in tab["items"] if out.get(n, {}).get("art_ok")]
    quest_icons = {}
    qpath = island_json.parent.parent / "questsettings-converted.json"
    with open(qpath, encoding="utf-8") as f:
        quests = as_list(json.load(f)["quests"]["quest"])
    for q in quests:
        req = q.get("requires")
        lvl = int(req.get("_count", 0)) if isinstance(req, dict) and req.get("_type") == "level" else 0
        if lvl > CATALOG_MAX_LEVEL or q["_name"].startswith("QFD") or "requiredDate" in q:
            continue
        urls = [q.get("_buttonIcon")] + [t.get("_icon") for t in as_list((q.get("tasks") or {}).get("task"))]
        for u in urls:
            if u and u not in quest_icons:
                res = manifest.get(u)
                if res:
                    quest_icons[u] = res
    log(f"catalog: {len(quest_icons)} quest icons")
    log(f"catalog: {len(out)} items ({sum(1 for v in out.values() if v['art_ok'])} with art), "
        f"{sum(len(t['items']) for t in store.values())} store entries, {len(anim_out)} animations")
    # battle weapons + FX (firing / hit / miss / death) with their animations and sounds
    weapons = {w["-id"]: w for w in as_list(settings["weapons"]["weapon"])}
    fx_all = {f["-id"]: f for f in as_list(settings["FXs"]["FX"])}
    used_w, fx_out = {}, {}
    for name, it in chosen.items():
        src = by_name[name]
        for im in as_list(src.get("image")):
            for w in as_list(im.get("weapon")):
                if w.get("-id") in weapons:
                    used_w[w["-id"]] = weapons[w["-id"]]
        unit = src.get("unit")
        if isinstance(unit, dict) and isinstance(unit.get("FX"), dict):
            for k in ("-death", "-sel"):
                if unit["FX"].get(k):
                    fx_out.setdefault(unit["FX"][k], None)
    for w in used_w.values():
        for k in ("-firingfx", "-hitfx", "-misslandfx", "-misswaterfx", "-missairfx"):
            if w.get(k):
                fx_out.setdefault(w[k], None)
    for fid in list(fx_out):
        f = fx_all.get(fid)
        a = animations.get(f.get("-anim")) if f else None
        if a and a.get("-movie") == "1":   # flash movieclip FX (Weapon_FX.swf ...): tools/fx_export.py
            fx_out[fid] = {"anim": f["-anim"], "movie": a["asset"]["-url"], "sound": f.get("-sound")}
        elif f and f.get("-anim") and add_animation(f["-anim"], animations, manifest, anim_out):
            fx_out[fid] = {"anim": f["-anim"], "sound": f.get("-sound")}
        elif f:
            fx_out[fid] = {"anim": None, "sound": f.get("-sound")}
        else:
            fx_out.pop(fid)
    for name, it in chosen.items():
        imgs = out.get(name, {}).get("images", {})
        for im in as_list(it.get("image")):
            nm = im.get("-name", "sw")
            if nm in imgs and im.get("weapon"):
                imgs[nm]["weapons"] = [{"id": w.get("-id"), "anchor": pair(w.get("-anchorPoint")),
                                        "delay": w.get("-delay", "0s")} for w in as_list(im.get("weapon"))]
        if isinstance(it.get("unit"), dict) and name in out:
            out[name]["unit"] = {k.lstrip("-"): v for k, v in it["unit"].items() if not isinstance(v, (dict, list))}
            fxd = it["unit"].get("FX")
            if isinstance(fxd, dict):
                out[name]["unit"]["death_fx"] = fxd.get("-death")
    log(f"catalog: {len(used_w)} weapons, {len(fx_out)} fx")
    portraits = {}
    for f in sorted(island_json.parent.glob("*-island.json")):
        if f.name == island_json.name:
            continue
        e = json.loads(f.read_text(encoding="utf-8"))
        fr = e.get("friend") or {}
        uid = str((e.get("info") or {}).get("uid", fr.get("uid")))
        url = fr.get("portrait") or (e.get("info") or {}).get("profilePic")
        if url:
            res = manifest.get(url)
            if res:
                portraits[uid] = res
    villains = {}
    for code, it in by_code.items():
        if it.get("-type") == "villain":
            v = {}
            for im in as_list(it.get("image")):
                if im.get("-name") in ("icon", "icon100", "portrait", "pick", "pickDark") and im.get("-url", "").endswith(".png"):
                    res = manifest.get(im["-url"])
                    if res:
                        v[im["-name"]] = res
            if v:
                villains[code] = v
    # doober art (RewardPickup*): per kind [[max amount, texture], ...] + pickup sound event
    loot = {}
    ui = "assets/game/GeneralAssetGroup_UI.swf/"
    for r in as_list((settings.get("resources") or {}).get("resource")):
        rows = [[int(l["-max"]), manifest.get(l["-url"])] for l in as_list(r.get("loot")) if l.get("-url")]
        rows = [x for x in rows if x[1]]
        if rows:
            loot[r["-type"]] = {"images": rows, "sound": r.get("-pickupSoundEvent", "xpPickup")}
    for kind, rows, snd in (("xp", [[3, ui + "StarStack_01_60.png"], [10, ui + "StarStack_02_60.png"], [10 ** 9, ui + "StarStack_03_60.png"]], "xpPickup"),
                            ("energy", [[10 ** 9, ui + "Energy_60.png"]], "energyPickup"),
                            ("cash", [[10 ** 9, ui + "EmpirePoints_60.png"]], "CashPickup")):
        rows = [[m, manifest.get(u)] for m, u in rows]
        if all(x[1] for x in rows):
            loot[kind] = {"images": rows, "sound": snd}
    classes = {}
    for uc in as_list((settings.get("unitClasses") or {}).get("unitClass")):
        e = {"good": [g for g in (uc.get("-goodAgainst") or "").split(",") if g], "theatre": uc.get("-theatre")}
        for k, key in (("icon", "-icon"), ("alt", "-altIcon")):
            res = manifest.get(uc.get(key, "")) if uc.get(key) else None
            if res:
                e[k] = res
        classes[uc["-name"]] = e
    episodes = {}
    for ep in as_list((settings.get("episodes") or {}).get("episode")):
        res = manifest.get(ep.get("-icon", "")) if ep.get("-icon") else None
        if res:
            episodes[ep["-id"]] = res
    resources = {}
    for r in ("coins", "wood", "oil", "xp", "energy", "cash", "aluminum"):
        u = f"assets/game/GeneralAssetGroup_UI.swf/{ {'coins': 'Coins_42', 'wood': 'Wood_48', 'oil': 'Oil_42', 'xp': 'Star_60', 'energy': 'Energy_42', 'cash': 'Cash_24', 'aluminum': 'Aluminum_42'}[r] }.png"
        res = manifest.get(u)
        if res:
            resources[r] = res
    # quest advisors (AllianceQuestPopup.setupDialogType: item advisorId, default a01, image "questNormal")
    advisors = {}
    for code, it in by_code.items():
        for im in as_list(it.get("image")):
            if im.get("-name") in ("questNormal", "questSmall") and im.get("-url", "").endswith(".png"):
                res = manifest.get(im["-url"])
                if res:
                    advisors.setdefault(code, {})[im["-name"]] = res
    # loose ui pngs the AS3 loads by url (PortraitSlidePickPVP.getIconURL ...)
    ui_icons = {}
    for k, u in (("playerOccupying", ui + "playerOccupying_icon_24.png"), ("energy_icon", ui + "Energy_42.png"),
                 ("player_army", ui + "PlayerUnit_Land_70.png"), ("player_navy", ui + "PlayerUnit_Sea_70.png"),
                 ("player_air", ui + "PlayerUnit_Air_70.png"), ("hide_unit", ui + "HideUnit_icon.png"),
                 ("mastery1", ui + "Mastery_Cheveron1_32.png"), ("mastery2", ui + "Mastery_Cheveron2_32.png"),
                 ("mastery3", ui + "Mastery_Star_32.png")):
        res = manifest.get(u)
        if res:
            ui_icons[k] = res
    return {"items": out, "animations": anim_out, "store": store, "store_tabs": STORE_TABS, "ui_icons": ui_icons, "advisors": advisors,
            "quest_icons": quest_icons, "resource_icons": resources,
            "weapons": {k: {kk.lstrip("-"): vv for kk, vv in w.items()} for k, w in used_w.items()}, "fx": fx_out,
            "villains": villains, "ally_portraits": portraits, "episodes": episodes, "unit_classes": classes, "loot": loot}


def add_animation(name: str, animations: dict, manifest: Manifest, anim_out: dict) -> bool:
    if name in anim_out:
        return True
    a = animations.get(name)
    if not a:
        return False
    sheet = manifest.get(a["asset"]["-url"])
    if not sheet:
        return False
    anim_out[name] = {
        "sheet": sheet,
        "frames": int(a["-numFrames"]),
        "frame_size": [int(float(a["-frameWidth"])), int(float(a["-frameHeight"]))],
        "fps": float(a.get("-fps", 15)),
        "root": pair((a.get("root") or {}).get("-position")),
    }
    return True

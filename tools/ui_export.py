"""Dialog / screen export (M3): generalises hud_export to any SWF timeline symbol.

Per screen (SCREENS in ui_screens.py):
  swf        "ZGame" or a path under assets/ (e.g. displays/dialogs/PU_LevelUp.swf)
  root       instance name on the root timeline ("levelup_mc", "#1") or a character id (int)
  hide       instance paths removed from the art (alternate states, runtime loaders, placeholders)
  buttons    {path: action} rendered separately and clickable
  slots      [paths] runtime image holders (icons, portraits) -> empty named rects
  templates  {name: {"path": first instance, "instances": [paths]}} list items (cards, rows) exported
             once and instantiated by the game at each instance position
  sample     {label path: text} placeholder text for the debug gallery
Every text field under root becomes a live label addressed by its instance path.

Output: data/ui/<id>.json, art/ui/<id>/*.png
"""
import copy
import hashlib
import html
import json
import re
import shutil
from pathlib import Path

import hud_export as h

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "assets" / "sol_assets_octdict" / "assets"
CACHE = ROOT / "reference" / "export_cache" / "ui"


def log(msg):
    print(f"[ui] {msg}", flush=True)


def swf_xml(swf_path: Path) -> Path:
    CACHE.mkdir(parents=True, exist_ok=True)
    out = CACHE / (swf_path.stem + ".xml")
    if not out.exists() or out.stat().st_mtime < swf_path.stat().st_mtime:
        h.ffdec("-swf2xml", swf_path, out)
    return out


class Model(h.Swf):
    def root_frame1(self):
        out = {}
        for t in self.tree.getroot().find("tags"):
            typ = t.get("type", "")
            if typ == "ShowFrameTag":
                break
            if typ.startswith("PlaceObject") and t.get("characterId"):
                out[int(t.get("depth"))] = t
        return out

    def root_sprite(self, root):
        if isinstance(root, int):
            return root, h.IDENTITY
        for d, t in self.root_frame1().items():
            if t.get("name") == root or root == f"#{d}":
                return int(t.get("characterId")), h.IDENTITY
        raise KeyError(f"root {root} not found")

    def texts_under(self, sid, prefix="", m=h.IDENTITY, skip=()):
        """(path, matrix, placeobject, text id) for every text field below sid (frame 1)."""
        out = []
        for d, t in sorted(self.frame1(sid).items()):
            cid = int(t.get("characterId"))
            path = prefix + (t.get("name") or f"#{d}")
            if path in skip:
                continue
            mm = h.mat_mul(m, h.tag_matrix(t))
            if cid in self.texts:
                out.append((path, mm, t, cid))
            elif cid in self.sprites:
                out += self.texts_under(cid, path + "/", mm, skip)
        return out


def plain(swf, cid):
    return re.sub(r"<[^>]+>", "", html.unescape(swf.texts[cid].get("initialText", ""))).strip()


def export_screens(screens, zgame_swf: Path, project: Path, ffdec_export, res_path):
    key = hashlib.sha1((json.dumps(screens, sort_keys=True) + Path(__file__).read_text(encoding="utf-8")
                        + Path(h.__file__).read_text(encoding="utf-8")).encode()).hexdigest()
    stamp = CACHE / "screens.json"
    if stamp.exists():
        cached = json.loads(stamp.read_text(encoding="utf-8"))
        if cached.get("key") == key and all((project / p.removeprefix("res://")).exists() for p in cached["files"]):
            log("cached")
            return cached["index"]
    font_paths = h.export_fonts(zgame_swf, ROOT / "reference" / "export_cache" / "hud", project, res_path)
    files, index = list(font_paths.values()), {}
    by_swf = {}
    for sc in screens:
        by_swf.setdefault(sc["swf"], []).append(sc)
    for swf_name, group in by_swf.items():
        swf_path = zgame_swf if swf_name == "ZGame" else ASSETS / swf_name
        xml = ROOT / "reference" / "export_cache" / "hud" / "ZGame.xml" if swf_name == "ZGame" else swf_xml(swf_path)
        for sc in group:
            layout, out_files = export_one(sc, xml, project, font_paths, res_path, ffdec_export)
            dest = project / "data" / "ui" / f"{sc['id']}.json"
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_text(json.dumps(layout, indent=1), encoding="utf-8")
            files += out_files
            index[sc["id"]] = res_path(dest)
    stamp.write_text(json.dumps({"key": key, "index": index, "files": files}), encoding="utf-8")
    log(f"{len(index)} screens, {len(files)} files")
    return index


def export_one(sc, xml: Path, project: Path, font_paths, res_path, ffdec_export):
    swf = Model(xml)
    root_id, _ = swf.root_sprite(sc["root"])
    work = CACHE / sc["id"]
    shutil.rmtree(work, ignore_errors=True)
    work.mkdir(parents=True)
    art = project / "art" / "ui" / sc["id"]
    shutil.rmtree(art, ignore_errors=True)
    art.mkdir(parents=True)
    files = []

    templates = sc.get("templates", {})
    tmpl_paths = {p for t in templates.values() if "path" in t for p in [t["path"]] + t.get("instances", [])}
    hide = set(sc.get("hide", []))

    # --- collect on the pristine model
    labels = [x for x in swf.texts_under(root_id, skip=hide | tmpl_paths)]
    buttons = []
    for path, action in sc.get("buttons", {}).items():
        parent, depth, tag, m = swf.resolve(root_id, path)
        buttons.append((path, action, int(tag.get("characterId")), m, parent, depth))
    slots = [(p, swf.resolve(root_id, p)[3], int(swf.resolve(root_id, p)[2].get("characterId"))) for p in sc.get("slots", [])]
    slot_masks = {}
    for sp in sc.get("slots", []):
        try:
            slot_masks[sp] = swf.mask_rect(root_id, sp)
        except KeyError:
            pass
    mask_rects, zkeys, color_mats = {}, {}, {}   # part path -> flash mask rect / stacking key (computed on the pristine model)
    for b in buttons:
        try:
            mask_rects[b[0]] = swf.mask_rect(root_id, b[0])
        except KeyError:
            pass
        key, parent = [], root_id
        for name in b[0].split("/"):
            try:
                d, tag = swf.find_child(parent, name)
            except KeyError:
                break
            key.append(d)
            parent = int(tag.get("characterId"))
        zkeys[b[0]] = key
        # ColorMatrixFilter on the part's own placement (e.g. the blue theatre rays): applied by the game
        for f in b[3:4] and swf.resolve(root_id, b[0])[2].iter("item"):
            if f.get("type") == "COLORMATRIXFILTER" and f.find("matrix") is not None:
                color_mats[b[0]] = [round(float(x.text), 4) for x in f.find("matrix")]
                break
    tmpl = {}
    for name, t in templates.items():
        if "symbol" in t:   # exported symbol laid out at runtime (e.g. UnitCard), anchors give positions
            tid = int(t["symbol"])
            inst = [(p, swf.resolve(root_id, p)[3]) for p in t.get("anchors", [])]
        else:
            parent, depth, tag, m = swf.resolve(root_id, t["path"])
            tid = int(tag.get("characterId"))
            inst = [(p, swf.resolve(root_id, p)[3]) for p in [t["path"]] + t.get("instances", [])]
        tlabels = swf.texts_under(tid, skip=set(t.get("hide", [])))
        tbuttons = []
        for bpath, action in t.get("buttons", {}).items():
            bp, bd, btag, bm = swf.resolve(tid, bpath)
            tbuttons.append((bpath, action, int(btag.get("characterId")), bm, bp, bd))
        tslots = [(p, swf.resolve(tid, p)[3], int(swf.resolve(tid, p)[2].get("characterId"))) for p in t.get("slots", [])]
        thide = []
        for p in t.get("hide", []):
            try:
                thide.append(swf.resolve(tid, p)[:2])
            except KeyError:
                log(f"warning: {sc['id']}/{name}: no layer {p}")
        tmpl[name] = {"id": tid, "inst": inst, "labels": tlabels, "buttons": tbuttons, "slots": tslots, "hide": thide}

    def safe(root, p):
        try:
            return [swf.resolve(root, p)[:2]]
        except KeyError:
            log(f"warning: {sc['id']}: no layer {p}")
            return []
    removals = [x for p in hide | tmpl_paths for x in safe(root_id, p)]
    removals += [x for t in tmpl.values() for x in t["hide"]]
    removals += [(swf.resolve(root_id, p)[0], swf.resolve(root_id, p)[1]) for p in sc.get("slots", [])]
    removals += [x for name, t in templates.items() for x in [swf.resolve(tmpl[name]["id"], p)[:2] for p in t.get("slots", [])]]
    h.strip_texts(swf)
    for parent, depth in removals:
        h.remove_depth(swf, parent, depth)
    swf.tree.write(work / "parts.xml", encoding="utf-8", xml_declaration=True)
    for b in buttons + [b for t in tmpl.values() for b in t["buttons"]]:
        h.remove_depth(swf, b[4], b[5])
    swf.tree.write(work / "bg.xml", encoding="utf-8", xml_declaration=True)
    h.ffdec("-xml2swf", work / "parts.xml", work / "parts.swf")
    h.ffdec("-xml2swf", work / "bg.xml", work / "bg.swf")

    bg_ids = [root_id] + [t["id"] for t in tmpl.values()]
    bg = h.render(work / "bg.swf", bg_ids, swf.kind, work / "render_bg")
    btn_ids = [b[2] for b in buttons] + [b[2] for t in tmpl.values() for b in t["buttons"]]
    parts = h.render(work / "parts.swf", btn_ids, swf.kind, work / "render_parts") if btn_ids else {}

    def copy_png(src, name):
        name = name.replace("#", "d")   # unnamed layers: '#' is not a valid res:// path character
        target = art / f"{name}.png"
        shutil.copyfile(src, target)
        files.append(res_path(target))
        return res_path(target)

    def label_item(path, m, tag, cid, sample):
        st = h.label_style(swf, cid)
        rx, ry, rw, rh = st["rect"]
        x0, y0 = h.apply(m, rx, ry)
        outline, ocol = h.glow_outline(tag)
        import math
        sx, sy = math.hypot(m[0], m[1]), math.hypot(m[2], m[3])
        item = {"type": "label", "path": path, "text": sample.get(path, plain(swf, cid)), "pos": [x0, y0],
                "size": [rw * sx, rh * sy], "font_size": round(st["font_size"] * sy, 1),
                "color": st["color"], "align": st["align"],
                "multiline": swf.texts[cid].get("multiline") == "true"}
        font = h.font_for_face(st["face"], font_paths)
        if font:
            item["font"] = font
        if outline:
            item["outline"], item["outline_color"] = outline, ocol
        glows = h.glow_outlines(tag)
        if len(glows) > 1:   # second filter: a darker ring outside the first (PU_LevelUp title)
            item["outline2"], item["outline2_color"] = glows[1]
        rot = math.degrees(math.atan2(m[1], m[0]))
        if abs(rot) > 0.5:
            item["rotation"] = round(rot, 2)
        return item

    # "states": {part path: [frames]} -> extra renders of that part's sprite at other timeline frames
    # (gotoAndStop state clips: page buttons, title frames); the game swaps the texture
    state_renders = {}
    for spath, frames in sc.get("states", {}).items():
        b = next((b for b in buttons if b[0] == spath), None)
        if b is None:
            log(f"warning: {sc['id']}: state path {spath} is not a part")
            continue
        for f in frames:
            r = h.render(work / "parts.swf", [b[2]], swf.kind, work / f"render_state_{b[2]}_{f}", frame=f)
            if b[2] in r:
                state_renders.setdefault(spath, {})[f] = r[b[2]]

    def zkey(root, path):
        """flash stacking key: depths along the instance path."""
        key, parent = [], root
        for name in path.split("/"):
            try:
                d, tag = swf.find_child(parent, name)
            except KeyError:
                return key
            key.append(d)
            parent = int(tag.get("characterId"))
        return key

    def build_items(cid, prefix, lbls, btns, slts, sample):
        items = []
        btns = sorted(btns, key=lambda b: zkeys.get(b[0], [])) if cid == root_id else btns
        if cid in bg:
            png, minx, miny, w, hgt = bg[cid]
            items.append({"type": "image", "tex": copy_png(png, f"{prefix}bg"), "pos": [minx, miny], "size": [w, hgt]})
        for path, action, bcid, m, _, _ in btns:
            if bcid not in parts:
                log(f"warning: no render for {sc['id']}:{path}")
                continue
            bpng, bx, by, bw, bh = parts[bcid]
            x0, y0 = h.apply(m, bx, by)
            item = {"type": "button" if action else "part", "path": path, "action": action,
                    "tex": copy_png(bpng, f"{prefix}{path.replace('/', '_')}"),
                    "pos": [x0, y0], "size": [bw * m[0], bh * m[3]]}
            if prefix == "" and path in color_mats:
                item["color_matrix"] = color_mats[path]
            if prefix == "":
                mr = mask_rects.get(path)
                if mr is not None:   # flash mask layer above this part: the game clips it to that rect
                    item["clip"] = [mr[0], mr[1], mr[2] - mr[0], mr[3] - mr[1]]
            if path in state_renders and prefix == "":
                item["states"] = {}
                for f, (spng, sx, sy, sw, sh) in state_renders[path].items():
                    s0, s1 = h.apply(m, sx, sy)
                    item["states"][str(f)] = {"tex": copy_png(spng, f"{path.replace('/', '_')}_f{f}"),
                                              "pos": [s0, s1], "size": [sw * m[0], sh * m[3]]}
            items.append(item)
        for path, m, scid in slts:
            it = {"type": "slot", "path": path, "pos": [m[4], m[5]], "size": [100 * m[0], 100 * m[3]]}
            if prefix == "" and slot_masks.get(path):
                mr = slot_masks[path]
                it["clip"] = [mr[0], mr[1], mr[2] - mr[0], mr[3] - mr[1]]
            items.append(it)
        for path, m, tag, tcid in lbls:
            items.append(label_item(path, m, tag, tcid, sample))
        return items

    items = build_items(root_id, "", labels, buttons, slots, sc.get("sample", {}))
    out_tmpl = {}
    for name, t in tmpl.items():
        titems = build_items(t["id"], f"{name}_", t["labels"], t["buttons"], t["slots"], templates[name].get("sample", {}))
        out_tmpl[name] = {"items": titems, "instances": [{"path": p, "pos": [m[4], m[5]], "scale": [m[0], m[3]]} for p, m in t["inst"]]}

    images = [i for i in items if i["type"] in ("image", "button")]
    x0 = min(i["pos"][0] for i in images)
    y0 = min(i["pos"][1] for i in images)
    x1 = max(i["pos"][0] + i["size"][0] for i in images)
    y1 = max(i["pos"][1] + i["size"][1] for i in images)

    def shift(lst):
        for i in lst:
            if "clip" in i:
                i["clip"] = [round(i["clip"][0] - x0, 2), round(i["clip"][1] - y0, 2), round(i["clip"][2], 2), round(i["clip"][3], 2)]
            for st in i.get("states", {}).values():
                st["pos"] = [round(st["pos"][0] - x0, 2), round(st["pos"][1] - y0, 2)]
                st["size"] = [round(st["size"][0], 2), round(st["size"][1], 2)]
            i["pos"] = [round(i["pos"][0] - x0, 2), round(i["pos"][1] - y0, 2)]
            i["size"] = [round(i["size"][0], 2), round(i["size"][1], 2)]
    shift(items)
    for t in out_tmpl.values():
        for inst in t["instances"]:
            inst["pos"] = [round(inst["pos"][0] - x0, 2), round(inst["pos"][1] - y0, 2)]
        for i in t["items"]:
            i["pos"] = [round(i["pos"][0], 2), round(i["pos"][1], 2)]
            i["size"] = [round(i["size"][0], 2), round(i["size"][1], 2)]
    log(f"{sc['id']}: {len(items)} items, {len(out_tmpl)} templates")
    return {"id": sc["id"], "size": [round(x1 - x0, 2), round(y1 - y0, 2)], "items": items, "templates": out_tmpl,
            "modal": sc.get("modal", True), "origin": [round(-x0, 2), round(-y0, 2)]}, files

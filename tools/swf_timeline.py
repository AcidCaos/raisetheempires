"""Flash timeline export: keeps SWF MovieClip animation instead of flattening a symbol to frame 1.

Every character under the given roots is classified:
  image  static shape / single-frame sprite with static children -> one png (rendered once)
  clip   sprite with a timeline: per frame the display list [depth, cid, a, b, c, d, tx, ty, alpha, blend]
         (children keep their own playheads, like flash)
  baked  sprite whose timeline drives a morph shape (ratio): sampled frames rendered by ffdec, cross-faded
The game plays it with scripts/world/flash_clip.gd.
"""
import re
import shutil
from pathlib import Path

import hud_export as h

BAKE_SAMPLES = 24
BAKE_ZOOM = 1


def timeline(swf, sid):
    disp, frames = {}, []
    for t in swf.sprites[sid].find("subTags"):
        typ = t.get("type", "")
        if typ == "ShowFrameTag":
            frames.append({d: list(v) for d, v in disp.items()})
        elif typ.startswith("PlaceObject"):
            d = int(t.get("depth"))
            cur = disp.get(d)
            if t.get("placeFlagHasClipDepth") == "true":   # mask layer: shapes the clip, never drawn itself
                disp.pop(int(t.get("depth")), None)
                continue
            if t.get("placeFlagHasCharacter") == "true":
                cur = [int(t.get("characterId")), *h.IDENTITY, 1.0, int(t.get("blendMode", 0) or 0), 0]
            elif cur is None:
                continue
            if t.get("placeFlagHasMatrix") == "true":
                cur[1:7] = h.tag_matrix(t)
            if t.get("placeFlagHasColorTransform") == "true":
                ct = t.find("colorTransform")
                if ct is not None and ct.get("hasMultTerms") == "true":
                    cur[7] = int(ct.get("alphaMultTerm", 256)) / 256
            if t.get("placeFlagHasRatio") == "true":
                cur[9] = int(t.get("ratio", 0))
            disp[d] = cur
        elif typ.startswith("RemoveObject"):
            disp.pop(int(t.get("depth")), None)
    return frames


def export(swf_path: Path, swf, roots, cache: Path, put):
    """roots: {name: cid}. put(png_path, name) -> res path. Returns {"roots", "images", "clips", "baked"}."""
    kinds = swf.kind
    tl, cls = {}, {}

    def classify(cid):
        if cid in cls:
            return cls[cid]
        k = kinds.get(cid) or ""
        if k.startswith("DefineShape") or k.startswith("DefineBits") or k.startswith("DefineText"):
            cls[cid] = "image"
            return "image"
        if k != "DefineSpriteTag":
            cls[cid] = "morph"   # DefineMorphShape (not tracked by the model)
            return "morph"
        cls[cid] = "image"       # provisional (no recursion cycles in swf)
        frames = tl.setdefault(cid, timeline(swf, cid))
        kids = {e[0] for f in frames for e in f.values()}
        kc = {c: classify(c) for c in kids}
        if "morph" in kc.values():
            cls[cid] = "baked"
        elif len(frames) > 1 or any(v in ("clip", "baked") for v in kc.values()):
            cls[cid] = "clip"
        else:
            cls[cid] = "image"
        return cls[cid]

    for cid in roots.values():
        if classify(cid) == "image":
            cls[cid] = "clip"    # roots are always clips so the game treats them alike
            tl.setdefault(cid, timeline(swf, cid))

    def needed(cid, acc):
        if cid in acc:
            return
        acc.add(cid)
        if cls.get(cid) == "clip":
            for f in tl[cid]:
                for e in f.values():
                    needed(e[0], acc)

    used = set()
    for cid in roots.values():
        needed(cid, used)
    images = sorted(c for c in used if cls[c] == "image")
    out = h.render(swf_path, [c for c in images if kinds[c] == "DefineSpriteTag"], kinds, cache / "img_sprite")
    out.update(render_shapes(swf_path, [c for c in images if kinds[c] != "DefineSpriteTag"], cache / "img_shape"))
    res = {"roots": {n: str(c) for n, c in roots.items()}, "images": {}, "clips": {}, "baked": {}}
    for c in images:
        if c in out:
            png, x, y, w, hh = out[c]
            res["images"][str(c)] = {"tex": put(png, f"tl_{swf_path.stem}_{c}"), "pos": [round(x, 2), round(y, 2)],
                                     "size": [round(w, 2), round(hh, 2)]}
    for c in sorted(used):
        if cls[c] == "clip":
            res["clips"][str(c)] = [[[d, str(e[0]), *[round(v, 4) for v in e[1:7]], round(e[7], 3), e[8]]
                                     for d, e in sorted(f.items())] for f in tl[c]]
        elif cls[c] == "baked":
            res["baked"][str(c)] = bake(swf_path, c, len(tl[c]), cache / f"bake_{c}", put)
    return res


def render_shapes(swf_path: Path, ids, out: Path):
    if not ids:
        return {}
    out.mkdir(parents=True, exist_ok=True)
    sel = ",".join(map(str, sorted(set(ids))))
    h.ffdec("-zoom", h.ZOOM, "-format", "shape:png", "-selectid", sel, "-export", "shape", out / "png", swf_path)
    h.ffdec("-format", "shape:svg", "-selectid", sel, "-export", "shape", out / "svg", swf_path)
    result = {}
    for p in (out / "png").glob("*.png"):
        m = re.search(r"(\d+)$", p.stem)
        if not m:
            continue
        svg = out / "svg" / (p.stem + ".svg")
        if svg.exists():
            result[int(m.group(1))] = (p, *h.svg_origin(svg))
    return result


def bake(swf_path: Path, cid, nframes, out: Path, put):
    """render every frame of a morph-driven sprite, keep BAKE_SAMPLES evenly spaced ones."""
    if out.exists():
        shutil.rmtree(out)
    out.mkdir(parents=True)
    h.ffdec("-zoom", BAKE_ZOOM, "-format", "sprite:png", "-selectid", str(cid), "-export", "sprite", out / "png", swf_path)
    h.ffdec("-format", "sprite:svg", "-selectid", str(cid), "-select", f"{cid}:1", "-export", "sprite", out / "svg", swf_path)
    pngs = sorted(next((out / "png").iterdir()).glob("*.png"), key=lambda p: int(p.stem))
    svgs = sorted((out / "svg").rglob("*.svg"))
    x, y, w, hh = h.svg_origin(svgs[0])
    step = max(1, len(pngs) // BAKE_SAMPLES)
    picks = pngs[::step][:BAKE_SAMPLES]
    return {"frames": [put(p, f"tl_{swf_path.stem}_{cid}_{i:02d}") for i, p in enumerate(picks)],
            "pos": [round(x, 2), round(y, 2)], "size": [round(w, 2), round(hh, 2)],
            "fps": 30.0 / step, "total": nframes}

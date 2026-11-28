"""Animated ui symbols kept as flash timelines (tools/swf_timeline.py, played by scripts/world/flash_clip.gd).

ZGame: TutorialArrow (symbol229, TutorialHighlighter plays it at 15 fps).
Output: data/ui_clips.json, art/ui_clips/*.png
"""
import json
import shutil
from pathlib import Path

import swf_timeline
import ui_export

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / "reference" / "export_cache" / "ui_clips"
ZGAME_XML = ROOT / "reference" / "export_cache" / "hud" / "ZGame.xml"
ROOTS = {"TutorialArrow": 229}


def log(msg):
    print(f"[ui_clips] {msg}", flush=True)


def export_ui_clips(zgame_swf: Path, project: Path, res_path) -> dict:
    stamp = CACHE / "ui_clips.json"
    key = json.dumps(ROOTS) + Path(__file__).read_text(encoding="utf-8")
    art = project / "art" / "ui_clips"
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

    def put(png, name):
        dest = art / f"{name}.png"
        shutil.copyfile(png, dest)
        files.append(res_path(dest))
        return res_path(dest)

    data = swf_timeline.export(zgame_swf, ui_export.Model(ZGAME_XML), ROOTS, CACHE / "tl", put)
    log(f"{len(data['clips'])} clips, {len(data['images'])} images")
    stamp.write_text(json.dumps({"key": key, "data": data, "files": files}), encoding="utf-8")
    return data

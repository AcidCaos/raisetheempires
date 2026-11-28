"""Sound effects (settings.sounds / soundEvents) -> audio/sfx/*.mp3 + data/sounds.json.

settings.sounds: {name, className, url=SWF} (or a direct mp3 url). soundEvents map event names to
comma-separated sound names; state machines use either event or sound names in -soundEventOnClick etc.
"""
import csv
import json
import shutil
from pathlib import Path


def as_list(v):
    return v if isinstance(v, list) else ([] if v is None else [v])


def export_sounds(settings: dict, assets: Path, project: Path, ffdec_export, res_path, log) -> dict:
    by_swf = {}
    sounds = {}
    for s in as_list(settings["sounds"]["sound"]):
        url = s.get("-url", "")
        if url.endswith(".swf") and s.get("-className"):
            by_swf.setdefault(url, []).append(s)
    dest = project / "audio" / "sfx"
    dest.mkdir(parents=True, exist_ok=True)
    for url, entries in by_swf.items():
        swf = assets / url.removeprefix("assets/")
        if not swf.exists():
            continue
        out = ffdec_export(swf, "sound,symbolClass", "snd_" + swf.stem)
        names = {}
        for c in out.rglob("*.csv"):
            with open(c, encoding="utf-8") as f:
                for row in csv.reader(f, delimiter=";"):
                    if len(row) >= 2 and row[0].isdigit():
                        names[row[1]] = row[0]
        files = {}
        for p in (out / "sounds").iterdir() if (out / "sounds").exists() else []:
            files[p.name.split("_", 1)[0]] = p
        for s in entries:
            cid = names.get(s["-className"])
            src = files.get(cid) if cid else None
            if src is None:
                continue
            target = dest / (s["-name"] + src.suffix)
            shutil.copyfile(src, target)
            sounds[s["-name"]] = res_path(target)
    events = {}
    for e in as_list(settings["soundEvents"]["soundEvent"]):
        events[e["-name"]] = [x.strip() for x in e.get("-sounds", "").split(",") if x.strip()]
    log(f"sounds: {len(sounds)} effects, {len(events)} events")
    return {"sounds": sounds, "events": events}

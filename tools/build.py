"""Build the Godot client from this repo's original assets and deploy it to a phone.

Run inside `conda activate empires-env` (stdlib only):

    python tools/build.py                      # export assets + data, import, build APK
    python tools/build.py --install --run      # ...and install on the connected phone, launch, show logcat
    python tools/build.py --skip-export        # reuse previously exported assets
    python tools/build.py --desktop            # run the project on Windows instead (quick visual check)
    python tools/build.py --release            # signed release APK build/empires-alpha-v<version>.apk

Release signing reads ~/.empires-signing/signing.json ({"keystore", "alias", "password"}), or the
file named by EMPIRES_SIGNING. It is passed to Godot via environment variables, never written to
export_presets.cfg. Keep a backup of that folder: updates must be signed with the same key.
"""
import argparse
import csv
import hashlib
import json
import os
import shutil
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PROJECT = ROOT / "empires-godot"
BUILD_DIR = ROOT / "build"
APK = BUILD_DIR / "empires-alpha.apk"
CACHE = ROOT / "reference" / "export_cache"
ASSETS = ROOT / "assets" / "sol_assets_octdict" / "assets"
ZGAME_SWF = ROOT / "assets" / "ZGame.109338.swf"
SETTINGS_JSON = ROOT / "gamesettings-converted.json"

GODOT = Path(os.environ.get("GODOT", Path.home() / "Documents" / "Godot_v4.7.2-stable_win64.exe"))
FFDEC = Path(os.environ.get("FFDEC", r"C:\Program Files (x86)\FFDec\ffdec-cli.exe"))
SDK = Path(os.environ.get("ANDROID_HOME", Path(os.environ.get("LOCALAPPDATA", "")) / "Android" / "Sdk"))
ADB = SDK / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb")
PACKAGE = "org.raisetheempires.alpha"

sys.path.insert(0, str(Path(__file__).resolve().parent))
import hud_export  # noqa: E402
import world_export  # noqa: E402
import ui_export  # noqa: E402
import ui_clips  # noqa: E402
import fx_export  # noqa: E402
import ui_screens  # noqa: E402
import battle_export  # noqa: E402
import sound_export  # noqa: E402


def log(msg):
    print(f"[build] {msg}", flush=True)


def run(cmd, **kw):
    log(" ".join(str(c) for c in cmd))
    return subprocess.run([str(c) for c in cmd], **kw)


# ---------------------------------------------------------------- jpexs export

def ffdec_export(swf: Path, itemtypes: str, name: str, pre_options=()) -> Path:
    """Export from a SWF with JPEXS, cached by SWF size/mtime and options."""
    out = CACHE / name
    key = hashlib.sha1(f"{swf.stat().st_size}:{swf.stat().st_mtime_ns}:{itemtypes}:{pre_options}".encode()).hexdigest()
    stamp = out / ".stamp"
    if stamp.exists() and stamp.read_text() == key:
        return out
    shutil.rmtree(out, ignore_errors=True)
    out.mkdir(parents=True)
    r = run([FFDEC, *pre_options, "-export", itemtypes, out, swf], capture_output=True, text=True)
    if r.returncode != 0 or "FAIL" in r.stdout:
        print(r.stdout[-2000:], r.stderr[-2000:])
        raise SystemExit(f"jpexs export failed for {swf.name}")
    stamp.write_text(key)
    return out


def symbol_files(export_dir: Path) -> dict:
    """Map symbol class name -> exported image file (jpexs names images '<chid>_<name>.<ext>')."""
    names = {}
    for csv_path in export_dir.rglob("*.csv"):
        with open(csv_path, encoding="utf-8") as f:
            for row in csv.reader(f, delimiter=";"):
                if len(row) >= 2 and row[0].isdigit():
                    names[row[0]] = row[1]
    files = {}
    images = export_dir / "images"
    for p in images.iterdir() if images.exists() else []:
        chid = p.name.split("_", 1)[0]
        if chid in names:
            files[names[chid]] = p
    return files


# ---------------------------------------------------------------- content

def load_settings() -> dict:
    with open(SETTINGS_JSON, encoding="utf-8") as f:
        return json.load(f)["settings"]


def as_list(v):
    return v if isinstance(v, list) else [v]


def export_terrain(settings: dict) -> dict:
    """Tileset art for every tileset used by settings.islands -> art/terrain/<tileset>/<tile>.<ext>."""
    tilesets = {ts["-name"]: ts for ts in as_list(settings["tilesets"]["tileset"])}
    used = {isl["-tileset"] for isl in as_list(settings["islands"]["island"])}
    out = {"mask": None, "tilesets": {}}
    for ts_name in sorted(used):
        ts = tilesets[ts_name]
        swf = ASSETS / ts["-url"].removeprefix("assets/")
        exported = ffdec_export(swf, "image,symbolClass", f"terrain_{ts_name}")
        files = symbol_files(exported)
        dest = PROJECT / "art" / "terrain" / ts_name
        dest.mkdir(parents=True, exist_ok=True)
        tiles = {}
        for tile in as_list(ts["tile"]):
            src = files[tile["-type"] + ".png"]
            target = dest / (tile["-type"] + src.suffix)
            shutil.copyfile(src, target)
            tiles[tile["-type"]] = res_path(target)
        mask_src = files["terrain_mask.png"]
        mask = dest / "terrain_mask.png"
        shutil.copyfile(mask_src, mask)
        out["mask"] = res_path(mask)
        out["tilesets"][ts_name] = tiles
    log(f"terrain: {sum(len(t) for t in out['tilesets'].values())} tiles")
    return out


def export_music(settings: dict) -> dict:
    sounds = {s["-name"]: s["-url"] for s in as_list(settings["sounds"]["sound"])}
    out = {}
    for name in ("islandmusic", "battlemusic"):
        src = ASSETS / sounds[name].removeprefix("assets/")
        dest = PROJECT / "audio" / "music" / src.name
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(src, dest)
        out[name] = res_path(dest)
    return out


def build_islands(settings: dict) -> list:
    islands = []
    for isl in as_list(settings["islands"]["island"]):
        tiles = []
        for t in as_list(isl["tile"]):
            x, y = (int(v) for v in t["-pos"].split(","))
            tiles.append([x, y, t["-type"]])
        islands.append({
            "name": isl["-name"], "code": isl["-code"], "tileset": isl["-tileset"],
            "default": isl.get("-default") == "1", "tiles": tiles,
        })
    return islands


def res_path(p: Path) -> str:
    return "res://" + p.relative_to(PROJECT).as_posix()


def export_content():
    settings = load_settings()
    gs = settings["gamesettings"]
    data = {
        "farm_size": int(gs["-farmSize"]),
        "expansion_cell_numtiles": 8,  # zlabs.utils.MathUtils.EXPANSION_CELL_NUMTILES
        "starting_expansions": [int(v) for v in gs["-startingExpansionIndexes"].split(",")],
        "min_zoom": float(gs["-minZoom"]),
        "max_zoom": float(gs["-maxZoom"]),
        "zoom_values": [float(v) for v in gs["-zoomValues"].split(",")],
        "zoom_default_index": int(gs["-zoomDefaultIndex"]),
        "islands": build_islands(settings),
        "terrain": export_terrain(settings),
        "music": export_music(settings),
        "hud": hud_export.export_hud(ZGAME_SWF, PROJECT, ffdec_export, res_path),
        "ui": ui_export.export_screens(ui_screens.SCREENS, ZGAME_SWF, PROJECT, ffdec_export, res_path),
    }
    (PROJECT / "data").mkdir(exist_ok=True)
    with open(PROJECT / "data" / "alpha.json", "w", encoding="utf-8") as f:
        json.dump(data, f, indent=1)
    export_sim_data()
    export_l10n()
    manifest = world_export.Manifest(ASSETS, PROJECT, ffdec_export, symbol_files, res_path)
    island = world_export.export_island(settings, ROOT / "allies" / "initial-island.json", manifest, log)
    with open(PROJECT / "data" / "island_initial.json", "w", encoding="utf-8") as f:
        json.dump(island, f, indent=1)
    sfx = sound_export.export_sounds(settings, ASSETS, PROJECT, ffdec_export, res_path, log)
    with open(PROJECT / "data" / "sounds.json", "w", encoding="utf-8") as f:
        json.dump(sfx, f)
    with open(PROJECT / "data" / "ui_clips.json", "w", encoding="utf-8") as f:
        json.dump(ui_clips.export_ui_clips(ZGAME_SWF, PROJECT, res_path), f)
    battle = battle_export.export_battle(PROJECT, res_path)
    battle["formations"] = {f["-size"]: [[float(v) for v in str(p).split(",")] for p in as_list(f["p"])]
                            for f in as_list(settings["formations"]["formation"])}
    with open(PROJECT / "data" / "battle.json", "w", encoding="utf-8") as f:
        json.dump(battle, f)
    catalog = world_export.export_catalog(settings, ROOT / "allies" / "initial-island.json", manifest, log)
    with open(PROJECT / "data" / "catalog.json", "w", encoding="utf-8") as f:
        json.dump(catalog, f)
    with open(PROJECT / "data" / "fx_clips.json", "w", encoding="utf-8") as f:
        json.dump(fx_export.export_fx(catalog, PROJECT, res_path), f)
    with open(PROJECT / "data" / "villain_victory.json", "w", encoding="utf-8") as f:
        json.dump(fx_export.export_villain_victories(settings, PROJECT, res_path), f)
    log("wrote data/alpha.json, data/island_initial.json")


def make_icons():
    """launcher icon = Empire Medal (templates/img/epoints.png) via headless Godot (no Pillow in empires-env)."""
    godot("-s", "res://tools/make_icons.gd", "--", str(ROOT / "templates" / "img" / "epoints.png"))


def export_l10n():
    """en_US.xml -> data/l10n.json {key: original text} (item names, quests, dialogs, speeches)."""
    import xml.etree.ElementTree as ET
    root = ET.parse(ROOT / "assets" / "29oct2012" / "en_US.xml").getroot()
    out = {}
    for pkg in root.iter("pkg"):
        for st in pkg.iter("string"):
            o = st.find("original")
            if o is not None and o.text is not None:
                out[st.get("key")] = o.text
    (PROJECT / "data" / "l10n.json").write_text(json.dumps(out, ensure_ascii=False), encoding="utf-8")
    log(f"l10n: {len(out)} strings")


def export_sim_data():
    """Inputs of the GDScript simulation (M2): settings, quests, ally islands, new-user template."""
    out = PROJECT / "data" / "sim"
    out.mkdir(parents=True, exist_ok=True)
    for src, name in ((SETTINGS_JSON, "gamesettings.json"), (ROOT / "questsettings-converted.json", "questsettings.json"),
                      (ROOT / "allies" / "initial-island.json", "initial-island.json")):
        dest = out / name
        if not dest.exists() or dest.stat().st_mtime < src.stat().st_mtime or dest.stat().st_size != src.stat().st_size:
            shutil.copyfile(src, dest)
    allies = {}
    for f in sorted((ROOT / "allies").glob("*island.json")):
        if f.name == "initial-island.json":
            continue
        e = json.loads(f.read_text(encoding="utf-8"))
        allies[str(e["info"]["uid"] if e.get("info") else e["friend"]["uid"])] = e
    (out / "allies.json").write_text(json.dumps(allies), encoding="utf-8")
    r = run([sys.executable, ROOT / "tools" / "record_oracle.py", "--template"], capture_output=True, text=True)
    if r.returncode != 0:
        print(r.stdout[-2000:], r.stderr[-3000:])
        raise SystemExit("new-user template generation failed (needs conda env empires-env)")
    log(f"sim data: {len(allies)} ally islands, template")


def run_tests():
    r = run([sys.executable, ROOT / "tools" / "record_oracle.py"], capture_output=True, text=True)
    print(r.stdout.strip())
    if r.returncode != 0:
        print(r.stderr[-3000:])
        raise SystemExit("oracle recording failed")
    out = godot("-s", "res://tests/run_tests.gd", check=False)
    lines = [l for l in out.splitlines() if l.startswith(("[test]", "[FAIL]", "    ")) or "SCRIPT ERROR" in l]
    print(chr(10).join(lines[-80:]))
    if "[test]" not in out or " 0 failed" not in out:
        raise SystemExit("tests failed")


# ---------------------------------------------------------------- godot / adb

def godot(*args, check=True, env=None):
    if not GODOT.exists():
        raise SystemExit(f"Godot not found at {GODOT} (set GODOT env var)")
    r = run([GODOT, "--headless", "--path", PROJECT, *args], capture_output=True, text=True, encoding="utf-8",
            errors="replace", env=env)
    out = (r.stdout or "") + (r.stderr or "")
    problems = [l for l in out.splitlines() if "ERROR" in l or "SCRIPT ERROR" in l or "Parse Error" in l]
    for l in problems[:40]:
        print("   ", l)
    if check and (r.returncode != 0 or problems):
        print(out[-4000:])
        raise SystemExit(f"godot {' '.join(args)} failed")
    return out


def app_version() -> str:
    for line in (PROJECT / "export_presets.cfg").read_text(encoding="utf-8").splitlines():
        if line.startswith("version/name="):
            return line.split("=", 1)[1].strip('"')
    return "0"


def export_apk(release=False) -> Path:
    BUILD_DIR.mkdir(exist_ok=True)
    apk = BUILD_DIR / f"empires-alpha-v{app_version().removesuffix('-alpha')}.apk" if release else APK
    if apk.exists():
        apk.unlink()
    if release:
        signing = Path(os.environ.get("EMPIRES_SIGNING", Path.home() / ".empires-signing" / "signing.json"))
        if not signing.exists():
            raise SystemExit(f"release signing config not found: {signing}")
        s = json.loads(signing.read_text(encoding="utf-8"))
        env = dict(os.environ,
                   GODOT_ANDROID_KEYSTORE_RELEASE_PATH=s["keystore"],
                   GODOT_ANDROID_KEYSTORE_RELEASE_USER=s["alias"],
                   GODOT_ANDROID_KEYSTORE_RELEASE_PASSWORD=s["password"])
        godot("--export-release", "Android", str(apk), env=env)
    else:
        godot("--export-debug", "Android", str(apk))
    if not apk.exists():
        raise SystemExit("APK was not produced")
    log(f"APK: {apk} ({apk.stat().st_size / 1e6:.1f} MB)")
    return apk


def verify_signature(apk: Path):
    signer = sorted((SDK / "build-tools").glob("*/apksigner.bat" if os.name == "nt" else "*/apksigner"))
    if not signer:
        log("apksigner not found, skipping verification")
        return
    r = run([signer[-1], "verify", "--verbose", "--print-certs", apk], capture_output=True, text=True)
    keep = [l for l in r.stdout.splitlines() if l.startswith(("Verified using", "Signer #1 certificate DN", "Signer #1 certificate SHA-256"))]
    print("\n".join("    " + l for l in keep))
    if r.returncode != 0:
        print(r.stdout[-2000:], r.stderr[-2000:])
        raise SystemExit("signature verification failed")


def adb(*args, **kw):
    return run([ADB, *args], **kw)


def install_and_run(apk: Path, run_app: bool, seconds: int):
    devices = adb("devices", capture_output=True, text=True).stdout.split("\n")[1:]
    if not any(l.strip().endswith("device") for l in devices):
        raise SystemExit("no phone connected (adb devices is empty)")
    r = adb("install", "-r", apk, capture_output=True, text=True)
    print(r.stdout.strip(), r.stderr.strip())
    if "INSTALL_FAILED_UPDATE_INCOMPATIBLE" in r.stdout + r.stderr:
        raise SystemExit("installed copy is signed with a different key (debug vs release): uninstall it first "
                         f"(adb uninstall {PACKAGE}); this erases the app's local settings")
    if "Success" not in r.stdout:
        raise SystemExit("install failed")
    if not run_app:
        return
    adb("logcat", "-c")
    adb("shell", "am", "force-stop", PACKAGE)
    adb("shell", "monkey", "-p", PACKAGE, "-c", "android.intent.category.LAUNCHER", "1", capture_output=True)
    log(f"launched, collecting logcat for {seconds}s...")
    time.sleep(seconds)
    pid = adb("shell", "pidof", PACKAGE, capture_output=True, text=True).stdout.strip()
    logs = adb("logcat", "-d", "-v", "brief", "-s", "godot:V", "Godot:V", "AndroidRuntime:E", "DEBUG:F",
               capture_output=True, text=True, encoding="utf-8", errors="replace").stdout
    lines = [l for l in logs.splitlines() if l and not l.startswith("-")]
    print("\n".join(lines[-40:]))
    log(f"app {'running, pid ' + pid if pid else 'NOT running (crashed?)'}")
    shot = BUILD_DIR / "phone.png"
    with open(shot, "wb") as f:
        subprocess.run([str(ADB), "exec-out", "screencap", "-p"], stdout=f)
    log(f"screenshot: {shot}")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--skip-export", action="store_true", help="reuse art/, audio/, data/")
    ap.add_argument("--no-apk", action="store_true", help="stop after import")
    ap.add_argument("--install", action="store_true")
    ap.add_argument("--run", action="store_true", help="launch on phone, show logcat, take screenshot")
    ap.add_argument("--seconds", type=int, default=8)
    ap.add_argument("--desktop", action="store_true", help="run the project on this PC")
    ap.add_argument("--release", action="store_true", help="signed release APK")
    ap.add_argument("--test", action="store_true", help="record oracle fixtures and run the headless sim tests")
    a = ap.parse_args()

    if not a.skip_export:
        export_content()
    make_icons()
    godot("--import")
    if a.test:
        run_tests()
    if a.desktop:
        run([GODOT, "--path", PROJECT])
        return
    if a.no_apk:
        return
    apk = export_apk(a.release)
    if a.release:
        verify_signature(apk)
    if a.install or a.run:
        install_and_run(apk, a.run, a.seconds)


if __name__ == "__main__":
    main()

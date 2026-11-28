"""side-by-side sheets: reference video frame (left) vs godot capture at the same tutorial step (right).

    conda run -n py310 python tools/compare_captures.py build/captures/run1

rows come from the PLAN.md appendix (time -> tut_step ids). writes <run>_compare/sheet_NN.jpg.
"""
import re
import sys
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
VIDEO = ROOT / "reference" / "flash" / "tutorial_video"
H = 360


def rows():
    out = []
    for line in (ROOT / "PLAN.md").read_text(encoding="utf8").splitlines():
        m = re.match(r"\| (\d+):(\d\d) \| (.*?) \| (.*?) \|", line)
        if m:
            secs = int(m[1]) * 60 + int(m[2])
            out.append((secs, m[3], re.findall(r"`(tut_step_\w+)`", m[4])))
    return out


def fit(img):
    return img.resize((int(img.width * H / img.height), H))


def video_frame(secs):
    p = VIDEO / f"t{secs:04d}.png"
    if not p.exists():
        cands = sorted(VIDEO.glob("t*.png"), key=lambda q: abs(int(q.stem[1:]) - secs))
        p = cands[0]
    img = Image.open(p).convert("RGB")
    if secs < 120:   # early frames are a browser window: crop to the 1000x650 game area
        img = img.crop((175, 70, 1175, 720))
    return fit(img)


def main():
    run = Path(sys.argv[1])
    caps = sorted(run.glob("*.jpg"))
    pairs = []
    for secs, what, ids in rows():
        hit = None
        for sid in ids:
            hit = next((c for c in caps if c.stem.endswith("_step_" + sid)), None) or \
                next((c for c in caps if c.stem.endswith("_" + sid)), None)
            if hit:
                break
        if hit is None:
            continue
        pairs.append((secs, what, hit))
    out = run.parent / (run.name + "_compare")
    out.mkdir(exist_ok=True)
    per = 4
    for n in range(0, len(pairs), per):
        tiles = []
        for secs, what, cap in pairs[n:n + per]:
            a, b = video_frame(secs), fit(Image.open(cap).convert("RGB"))
            t = Image.new("RGB", (a.width + b.width + 10, H + 24), (20, 20, 20))
            t.paste(a, (0, 24))
            t.paste(b, (a.width + 10, 24))
            ImageDraw.Draw(t).text((6, 5), f"{secs // 60}:{secs % 60:02d}  {what[:90]}  |  {cap.stem}", fill=(255, 255, 0))
            tiles.append(t)
        w = max(t.width for t in tiles)
        sheet = Image.new("RGB", (w, sum(t.height for t in tiles)), (0, 0, 0))
        y = 0
        for t in tiles:
            sheet.paste(t, (0, y))
            y += t.height
        sheet.save(out / f"sheet_{n // per:02d}.jpg", quality=85)
    print(f"{len(pairs)} pairs -> {out}")


if __name__ == "__main__":
    main()

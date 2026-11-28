"""dense contact sheets of the reference video for frame-by-frame study.

    conda run -n py310 python tools/video_sheets.py <start_s> <end_s> <fps> [tile_w] [cols] [x0,y0,x1,y1]

writes build/video_dense/<start>_<end>/sheet_NN.jpg with a timestamp on every tile (3x3 tiles default).
"""
import subprocess
import sys
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
FFMPEG = r"C:\Users\Admin\ffmpeg-2025-05-07\bin\ffmpeg.exe"
VIDEO = ROOT / "Gameplay_from_0.mp4"


def main():
    a, b, fps = float(sys.argv[1]), float(sys.argv[2]), float(sys.argv[3])
    tw = int(sys.argv[4]) if len(sys.argv) > 4 else 640
    cols = int(sys.argv[5]) if len(sys.argv) > 5 else 3
    crop = tuple(int(v) for v in sys.argv[6].split(",")) if len(sys.argv) > 6 else None   # x0,y0,x1,y1
    out = ROOT / "build" / "video_dense" / f"{int(a):04d}_{int(b):04d}"
    raw = out / "raw"
    raw.mkdir(parents=True, exist_ok=True)
    for f in raw.glob("*.png"):
        f.unlink()
    subprocess.run([FFMPEG, "-loglevel", "error", "-ss", str(a), "-t", str(b - a), "-i", str(VIDEO),
                    "-vf", f"fps={fps}", str(raw / "f%05d.png")], check=True)
    frames = sorted(raw.glob("*.png"))
    per = cols * 3
    for n in range(0, len(frames), per):
        chunk = frames[n:n + per]
        tiles = []
        for i, f in enumerate(chunk):
            img = Image.open(f).convert("RGB")
            if crop:
                img = img.crop(crop)
            img = img.resize((tw, int(img.height * tw / img.width)))
            t = a + (n + i) / fps
            d = ImageDraw.Draw(img)
            d.rectangle((0, 0, 92, 22), fill=(0, 0, 0))
            d.text((4, 4), f"{int(t // 60)}:{t % 60:05.2f}", fill=(255, 255, 0))
            tiles.append(img)
        th = tiles[0].height
        sheet = Image.new("RGB", (cols * tw, ((len(tiles) + cols - 1) // cols) * th))
        for i, t in enumerate(tiles):
            sheet.paste(t, ((i % cols) * tw, (i // cols) * th))
        sheet.save(out / f"sheet_{n // per:02d}.jpg", quality=88)
    print(out, len(frames), "frames")


if __name__ == "__main__":
    main()

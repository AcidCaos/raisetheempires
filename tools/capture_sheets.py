"""every capture of a tutorial-bot run tiled into labelled sheets (review all steps, not just the video pairs).

    conda run -n py310 python tools/capture_sheets.py build/captures/run9 [cols] [tile_w]

writes <run>_all/sheet_NN.jpg (3 rows per sheet).
"""
import sys
from pathlib import Path

from PIL import Image, ImageDraw


def main():
    run = Path(sys.argv[1])
    cols = int(sys.argv[2]) if len(sys.argv) > 2 else 3
    tw = int(sys.argv[3]) if len(sys.argv) > 3 else 640
    caps = sorted(run.glob("*.jpg"))
    out = run.parent / (run.name + "_all")
    out.mkdir(exist_ok=True)
    for f in out.glob("*.jpg"):
        f.unlink()
    per = cols * 3
    for n in range(0, len(caps), per):
        tiles = []
        for c in caps[n:n + per]:
            img = Image.open(c).convert("RGB")
            img = img.resize((tw, int(img.height * tw / img.width)))
            d = ImageDraw.Draw(img)
            d.rectangle((0, 0, tw, 16), fill=(0, 0, 0))
            d.text((4, 2), c.stem[:90], fill=(255, 255, 0))
            tiles.append(img)
        th = tiles[0].height
        sheet = Image.new("RGB", (cols * tw, ((len(tiles) + cols - 1) // cols) * th))
        for i, t in enumerate(tiles):
            sheet.paste(t, ((i % cols) * tw, (i // cols) * th))
        sheet.save(out / f"sheet_{n // per:02d}.jpg", quality=85)
    print(out, len(caps), "captures")


if __name__ == "__main__":
    main()

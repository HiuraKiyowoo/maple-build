#!/usr/bin/env python3
"""Generate every Maple launcher asset from the brand artwork.

Source: scripts/maple-icon.jpg (1254x1254, maple leaf + film strip + play mark).

Outputs:
  res/drawable/ic_launcher_background.xml       (black adaptive background)
  res/drawable-xxxhdpi/ic_launcher_foreground.png (adaptive foreground, 432px = 108dp)
  res/drawable-xxxhdpi/ic_launcher_monochrome.png (themed-icon mask, 432px = 108dp)
  res/mipmap-*/ic_launcher.png                 (legacy square, 48..192 px)
  res/mipmap-*/ic_launcher_round.png           (legacy round, circle-cropped)
"""
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw

HERE = Path(__file__).resolve().parent
SOURCE = HERE / "maple-icon.jpg"
SRC = Image.open(SOURCE).convert("RGB")
RES = Path(sys.argv[1]) if len(sys.argv) > 1 else Path("app/src/main/res")

MIPMAPS = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}

# Adaptive icons are a 108dp canvas. The artwork's bright pixels reach 93.5% of the
# source radius, so rendering the source at 70dp keeps it inside the 66dp safe circle.
ADAPTIVE_CANVAS_DP = 108
ADAPTIVE_ART_DP = 70
XXXHDPI = 4
INK = (10, 10, 10)  # matches the artwork's near-black backdrop

BACKGROUND = """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android"
    android:shape="rectangle">
    <solid android:color="#0A0A0A" />
</shape>
"""


def round_icon(size: int) -> Image.Image:
    """Circle-cropped legacy icon with a supersampled antialiased edge."""
    hi = size * 4
    image = SRC.resize((hi, hi), Image.Resampling.LANCZOS).convert("RGBA")
    mask = Image.new("L", (hi, hi), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, hi - 1, hi - 1), fill=255)
    mask = mask.resize((size, size), Image.Resampling.LANCZOS)
    image = image.resize((size, size), Image.Resampling.LANCZOS)
    image.putalpha(mask)
    return image


def adaptive_art() -> Image.Image:
    """Source art centred on a 108dp canvas, edges faded into the backdrop ink."""
    canvas_px = ADAPTIVE_CANVAS_DP * XXXHDPI
    art_px = ADAPTIVE_ART_DP * XXXHDPI
    canvas = Image.new("RGB", (canvas_px, canvas_px), INK)
    art = SRC.resize((art_px, art_px), Image.Resampling.LANCZOS)

    # Feather the outer 14px of the placed square to the backdrop ink so its edges
    # blend into the adaptive background while staying clear of the artwork (margin >= 19px).
    pixels = np.asarray(art, dtype=np.float32)
    coords = np.arange(art_px, dtype=np.float32)
    edge = np.minimum(coords, art_px - 1 - coords)
    ramp = np.clip(edge / 14.0, 0.0, 1.0)
    ramp = ramp * ramp * (3.0 - 2.0 * ramp)
    factor = np.minimum(ramp[None, :], ramp[:, None])[..., None]
    ink = np.array(INK, dtype=np.float32)
    blended = pixels * factor + ink[None, None, :] * (1.0 - factor)
    feathered = Image.fromarray(np.clip(blended, 0, 255).astype(np.uint8), "RGB")

    offset = (canvas_px - art_px) // 2
    canvas.paste(feathered, (offset, offset))
    return canvas.convert("RGBA")


def monochrome_mask() -> Image.Image:
    """White adaptive layer with alpha from artwork brightness for themed icons."""
    canvas_px = ADAPTIVE_CANVAS_DP * XXXHDPI
    art_px = ADAPTIVE_ART_DP * XXXHDPI
    art = SRC.resize((art_px, art_px), Image.Resampling.LANCZOS)
    rgb = np.asarray(art, dtype=np.float32)
    alpha = np.clip((rgb.max(axis=2) - 12.0) * 1.12, 0.0, 255.0).astype(np.uint8)

    layer = np.zeros((art_px, art_px, 4), dtype=np.uint8)
    layer[..., :3] = 255
    layer[..., 3] = alpha
    art_rgba = Image.fromarray(layer, "RGBA")

    canvas = Image.new("RGBA", (canvas_px, canvas_px), (0, 0, 0, 0))
    offset = (canvas_px - art_px) // 2
    canvas.alpha_composite(art_rgba, (offset, offset))
    return canvas


def main():
    drawable = RES / "drawable"
    drawable.mkdir(parents=True, exist_ok=True)
    (drawable / "ic_launcher_background.xml").write_text(BACKGROUND)

    xxxhdpi = RES / "drawable-xxxhdpi"
    xxxhdpi.mkdir(parents=True, exist_ok=True)
    adaptive_art().save(xxxhdpi / "ic_launcher_foreground.png", optimize=True)
    monochrome_mask().save(xxxhdpi / "ic_launcher_monochrome.png", optimize=True)

    for folder, size in MIPMAPS.items():
        out = RES / folder
        out.mkdir(parents=True, exist_ok=True)
        SRC.resize((size, size), Image.Resampling.LANCZOS).save(out / "ic_launcher.png", optimize=True)
        round_icon(size).save(out / "ic_launcher_round.png", optimize=True)
        print(f"{folder}: {size}px ok")

    # Previews for the store listing / visual checks.
    SRC.resize((512, 512), Image.Resampling.LANCZOS).save("/tmp/store-icon-512.png")
    print("wrote /tmp/store-icon-512.png")


if __name__ == "__main__":
    main()

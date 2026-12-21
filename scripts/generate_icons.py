#!/usr/bin/env python3
"""Generate all Android launcher icons from assets/sly_logo.jpg (CI only)."""
import os
from PIL import Image, ImageDraw

SRC = "assets/sly_logo.jpg"
RES = "app/src/main/res"
DENSITIES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}

def main():
    if not os.path.isfile(SRC):
        print("SLY logo asset missing; keeping existing launcher icons.")
        return
    src = Image.open(SRC).convert("RGBA")
    for density, size in DENSITIES.items():
        out = os.path.join(RES, "mipmap-" + density)
        os.makedirs(out, exist_ok=True)
        square = src.resize((size, size), Image.LANCZOS)
        square.save(os.path.join(out, "ic_launcher.png"))

        round_size = int(round(size * 2.25))
        round_img = src.resize((round_size, round_size), Image.LANCZOS)
        mask = Image.new("L", (round_size, round_size), 0)
        ImageDraw.Draw(mask).ellipse((0, 0, round_size - 1, round_size - 1), fill=255)
        rounded = Image.new("RGBA", (round_size, round_size), (0, 0, 0, 0))
        rounded.paste(round_img, (0, 0), mask)
        rounded.save(os.path.join(out, "ic_launcher_round.png"))

        fg_size = int(round(size * 2.25))
        inner = int(fg_size * 0.62)
        fg = Image.new("RGBA", (fg_size, fg_size), (0, 0, 0, 0))
        logo = src.resize((inner, inner), Image.LANCZOS)
        fg.paste(logo, ((fg_size - inner) // 2, (fg_size - inner) // 2))
        fg.save(os.path.join(out, "ic_launcher_foreground.png"))
    print("Generated adaptive launcher icons from", SRC)

if __name__ == "__main__":
    main()

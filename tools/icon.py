#!/usr/bin/env python3
"""Иконка «Проводник»: папка с документом и сеткой приложений."""
import sys
from PIL import Image, ImageDraw, ImageFilter

S = 432
K = 4
W = S * K


def lerp(a, b, t):
    return tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3))


def main(out):
    img = Image.new("RGBA", (W, W), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)

    top, bottom = (46, 56, 88), (18, 24, 40)
    bg = Image.new("RGB", (W, W))
    bd = ImageDraw.Draw(bg)
    for y in range(W):
        bd.line([(0, y), (W, y)], fill=lerp(top, bottom, y / (W - 1)))
    mask = Image.new("L", (W, W), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, W - 1, W - 1], radius=96 * K, fill=255)
    img.paste(bg, (0, 0), mask)

    blue, blue_dark = (111, 140, 255), (74, 102, 232)

    # тень под папкой
    shadow = Image.new("RGBA", (W, W), (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle(
        [64 * K, 176 * K, 368 * K, 348 * K], radius=26 * K, fill=(0, 0, 0, 80))
    img.alpha_composite(shadow.filter(ImageFilter.GaussianBlur(10 * K)))

    # папка
    body = [64 * K, 158 * K, 368 * K, 336 * K]
    d.rounded_rectangle(body, radius=26 * K, fill=blue)
    d.rounded_rectangle([70 * K, 128 * K, 196 * K, 196 * K], radius=20 * K, fill=blue_dark)
    d.rounded_rectangle([70 * K, 150 * K, 196 * K, 200 * K], radius=20 * K, fill=blue)

    # лист документа
    page = [100 * K, 186 * K, 238 * K, 314 * K]
    d.rounded_rectangle(page, radius=10 * K, fill=(246, 248, 255))
    for i, wdt in enumerate((88, 88, 56)):
        y = (212 + i * 22) * K
        d.rounded_rectangle([120 * K, y, (120 + wdt) * K, y + 7 * K], radius=3 * K,
                            fill=(196, 208, 240))

    # сетка приложений 2x2
    for gx in (0, 1):
        for gy in (0, 1):
            x = (262 + gx * 34) * K
            y = (222 + gy * 34) * K
            d.rounded_rectangle([x, y, x + 24 * K, y + 24 * K], radius=7 * K,
                                fill=(246, 248, 255))

    img = img.resize((S, S), Image.LANCZOS)
    img.save(out, "PNG", optimize=True)
    print("written", out, img.size)


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "icon.png")

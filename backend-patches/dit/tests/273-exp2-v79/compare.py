"""compare.py <dir>: exact, old and fixed pictures of one size, each against the exact one, and one sheet of the three."""
import sys, math, os
from PIL import Image, ImageChops
import numpy as np
for size in ("512x768", "1024x1024"):
    im = {m: Image.open(f"{sys.argv[1]}/{size}-{m}.png").convert("RGB") for m in ("exact", "old", "fixed") if os.path.exists(f"{sys.argv[1]}/{size}-{m}.png")}
    if len(im) < 3: print(size, "missing", sorted(im)); continue
    x = np.asarray(im["exact"], float)
    for m in ("old", "fixed"):
        d = np.asarray(im[m], float) - x; mse = (d ** 2).mean()
        print(f"{size} {m} against exact: PSNR {10 * math.log10(255 ** 2 / mse) if mse else 99:.1f} dB, mean difference {abs(d).mean():.2f} of 255, over 16: {100 * (abs(d).max(axis=2) > 16).mean():.1f} % of pixels")
    w, h = im["exact"].size; s = Image.new("RGB", (w * 3, h))
    for i, m in enumerate(("exact", "old", "fixed")): s.paste(im[m], (w * i, 0))
    s.save(f"{sys.argv[1]}/sheet-{size}.png")

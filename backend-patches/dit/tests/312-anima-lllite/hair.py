"""The pose net from its own file against from the file of both nets. The weights are the same, so the pictures may differ by what rounding does and no more:
measured beside it, by the strength changed by a millionth. h-<file>-<steps>[-up|-down].ppm, mean difference of 255."""
import sys
import numpy as np
from PIL import Image
r = lambda n: np.asarray(Image.open(f"h-{n}.ppm").convert("RGB")).astype(float)
d = lambda a, b: np.abs(r(a) - r(b)).mean()
bad = 0
for k in (1, 4):
    hairs = {f"{f} {w}": d(f"{f}-{k}-{w}", f"{f}-{k}") for f in ("alone", "both") for w in ("up", "down")}
    hairs.update({f"{f} up to down": d(f"{f}-{k}-up", f"{f}-{k}-down") for f in ("alone", "both")})
    own, limit = d(f"alone-{k}", f"both-{k}"), max(1.5 * max(hairs.values()), .25)
    print(f"HAIR {k} steps: own file against the file of both {own:.3f}; a hair of strength: " + ", ".join(f"{n} {v:.3f}" for n, v in hairs.items()) + f"; limit {limit:.3f} {'OK' if own <= limit else 'WRONG'}")
    bad += own > limit
sys.exit(1 if bad else 0)

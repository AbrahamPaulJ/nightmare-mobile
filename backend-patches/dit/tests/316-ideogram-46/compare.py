# compare.py <folder>: pictures of the same request by three engines: up (upstream's own Ideogram 4.6), old (ours without dit/316), new (with it).
import sys
import numpy as np
from PIL import Image
d = sys.argv[1]; bad = 0
im = lambda n: np.asarray(Image.open(f"{d}/{n}.png").convert("RGB")).astype("f8")
def db(a, b): e = ((im(a) - im(b)) ** 2).mean(); return 99.0 if e == 0 else 10 * np.log10(255 ** 2 / e)
def must(what, ok, v):
    global bad; bad += not ok; print(("ok   " if ok else "FAIL ") + what, "%.1f dB" % v)
for c in ("text", "one", "two", "cfg", "default"): must(f"4.6 {c}: ours is upstream's", db("up-" + c, "new-" + c) > 45, db("up-" + c, "new-" + c))
for c in ("4text", "4cfg"):
    must(f"{c}: the same bytes with and without the patch", db("old-" + c, "new-" + c) == 99, db("old-" + c, "new-" + c))
    must(f"{c}: ours is upstream's", db("up-" + c, "new-" + c) > 45, db("up-" + c, "new-" + c))
# The check must be able to see: every one of these has to differ.
for a, b in (("text", "one"), ("one", "two"), ("two", "swapped"), ("text", "cfg"), ("text", "4text"), ("text", "default")):
    v = db("new-" + a, "new-" + b); must(f"control: {a} and {b} differ", v < 35, v)
for n in ("new-text", "new-one"): s = im(n).std(); must(f"{n} is a picture, not one colour (spread {s:.0f})", s > 8, s)
sys.exit(bad > 0)

# check.py <folder/>: what run.sh there drew
import array, sys
o = sys.argv[1]; bad = 0
r = lambda n: array.array("f", open(o + n + ".bin", "rb").read()); names = lambda n: [l.split() for l in open(o + n + ".txt")]
def must(what, ok, v=""):
    global bad; bad += not ok; print(("ok   " if ok else "FAIL ") + what, v)
def errors(a, b):  # the smallest and the largest of the pictures
    a, b = r(a), r(b); assert len(a) == len(b) == 58 * 4096, (len(a), len(b)); e = []
    for i in range(0, len(a), 4096): x, y = a[i:i + 4096], b[i:i + 4096]; e.append((sum((p - q)**2 for p, q in zip(x, y)) / sum(q * q for q in y))**.5)
    return min(e), max(e)
same = lambda a, b: len(names(a)) == 58 and [l[1] for l in names(a)] == [l[1] for l in names(b)]
must("not on by itself", same("unset", "full"))
for a, b in (("few", "full"), ("few-fused", "full-fused")): e = errors(a, b); must(f"{a}: the numbers of 512 rows to 0.1 %, and not the same bytes", 0 < e[0] and e[1] < 1e-3, "%.2e to %.2e" % e)
for a, b in (("few", "few-kept"), ("few-fused", "few-fused-kept")): must(f"{b}: the bytes of the text made at every step", same(a, b) and sum(l[2] == "TAKEN" for l in names(b)) > 20)
for a in ("no-weight", "rows-behind"): e = errors(a, "full"); must(f"broken copy '{a}' is caught", e[0] > 1e-2, "%.2e to %.2e" % e)
print("NOT RIGHT" if bad else "ALL RIGHT"); sys.exit(bad > 0)

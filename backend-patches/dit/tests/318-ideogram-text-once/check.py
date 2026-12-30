# check.py own|key <every step> <kept>: each picture of the second must be the first's, byte for byte. own: also how often the text was projected.
import sys
def read(p): return {l.split()[0]: l.split()[1:] for l in open(p) if len(l.split()) == 6}
ref, got = read(sys.argv[2]), read(sys.argv[3]); bad = 0
def must(what, ok, v=""):
    global bad; bad += not ok; print(("ok   " if ok else "FAIL ") + what, v)
must("every picture is there", len(ref) >= 10 and ref.keys() == got.keys(), f"{len(ref)} and {len(got)}")
for n in ref: must(f"{n}: the picture made with the text projected at every step", got.get(n, [0])[0] == ref[n][0])
if sys.argv[1] == "own":
    h = {n: ref[n][0] for n in ref}
    for a, b in (("first0", "prompt0"), ("first0", "negative0"), ("first0", "lora0"), ("lora0", "strength0"), ("first0", "strength0"), ("first0", "edit0"), ("edit0", "edit20")):
        if a in h and b in h: must(f"control: {a} and {b} are different pictures", h[a] != h[b])
    must("control: first and prompt have as many tokens", ref["first0"][3].split(",")[0] == ref["prompt0"][3].split(",")[0] != "-", ref["first0"][3])
    for n, (_, p, t, *_r) in got.items():
        if n.startswith("batch"): must(f"{n}: projected at most once a picture", 1 <= int(p) <= 2 and int(p) + int(t) == 6, f"{p}, taken {t}")
        else: w = (2, 4) if n == "negative0" else (1, 2); must(f"{n}: projected {w[0]} times, taken {w[1]}", (int(p), int(t)) == w, f"{p}, {t}")
sys.exit(bad > 0)

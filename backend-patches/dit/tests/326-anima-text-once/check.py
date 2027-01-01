# check.py own|same <every step> <kept>: every picture of the second is the first's, byte for byte. own: also what was made, what was taken, how much is kept.
import sys
read = lambda p: {l.split()[0]: l.split()[1:] for l in open(p)}
ref, got = read(sys.argv[2]), read(sys.argv[3]); bad = 0
def must(what, ok, v=""):
    global bad; bad += not ok; print(("ok   " if ok else "FAIL ") + what, v)
must("every picture is there", len(ref) == 58 and ref.keys() == got.keys() and all(len(v) == 4 for v in [*ref.values(), *got.values()]), f"{len(ref)} and {len(got)}")
for n in ref: must(f"{n}: the picture of the text made at every step", got.get(n, [0])[0] == ref[n][0])
if sys.argv[1] == "own":
    for p in ("prompt", "word", "id", "weight", "lora", "strength", "loras"): must(f"control: the two of '{p}' differ", ref[p + ".a1"][0] != ref[p + ".b1"][0])
    must("control: other weights, another picture", ref["before.1"][0] != ref["merged.1"][0])
    must("the switch at 0 keeps nothing", all(v[1] == "-" and v[2] == "0" for v in ref.values()))
    T = 2 * 28; want = {"plain.1": ("MADE", T), "plain.2": ("TAKEN", T), "plain.3": ("TAKEN", T), "freed.1": ("MADE", T), "freed.2": ("MADE", 2 * T), "freed.3": ("-", 2 * T),
        "three.c0": ("-", 2 * T), "three.c1": ("-", 2 * T), "control.1": ("MADE", T + 14), "control.2": ("TAKEN", T + 14), "control.off": ("TAKEN", T + 14), "control.on": ("TAKEN", T + 14),
        "late.1": ("MADE", T), "late.2": ("MADE", T + 14), "late.3": ("TAKEN", T + 14), "before.1": ("MADE", T), "before.2": ("TAKEN", T), "merged.1": ("MADE", T), "merged.2": ("TAKEN", T)}
    for p in ("prompt", "word", "id", "weight", "lora", "strength", "loras"):
        want.update({p + ".a1": ("MADE", T), p + ".b1": ("MADE", 2 * T), p + ".a2": ("TAKEN", 2 * T), p + ".b2": ("TAKEN", 2 * T), p + ".a3": ("TAKEN", 2 * T)})
    want.update({"three.a0": ("MADE", T), "three.b0": ("MADE", 2 * T), "three.a1": ("TAKEN", 2 * T), "three.b1": ("TAKEN", 2 * T)})
    for n, w in want.items(): must(f"{n}: {w[0]}, {w[1]} tensors kept", (got[n][1], int(got[n][2])) == w, f"{got[n][1]}, {got[n][2]}")
    must("the last piece makes no text again", all(got[n][3] == ref[n][3] for n in ref), f"{got['plain.1'][3]} ops, {ref['plain.1'][3]} without")
sys.exit(bad > 0)

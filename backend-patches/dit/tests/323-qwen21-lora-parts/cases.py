import sys, os, subprocess, array
w = sys.argv[1]; old = len(sys.argv) > 2; bad = 0
def run(exe, model, lora, wt, **env):
    f = f"{w}/o.bin"; r = subprocess.run([f"{w}/{exe}", model, lora, wt, f], capture_output=True, text=True, env={**os.environ, **env}); assert r.returncode == 0, r.stderr[-600:]
    raw = open(f, "rb").read(); return array.array("f", raw), raw, r.stdout.strip().splitlines()[-1]
def rel(a, b, base=None):  # the difference against what the LoRA itself changes, or against the numbers
    d = [y - z for y, z in zip(b, base)] if base else b
    return (sum((x - y) ** 2 for x, y in zip(a, b)) / sum(z * z for z in d)) ** .5
def say(ok, *t):
    global bad; bad += not ok; print("ok  " if ok else "FAIL", *t)
SLOW = {"NM_LORA_FUSED": "0"}
for wt in ("f32", "f16", "q8", "q4"):
    for ranks in ({}, {"RANKS": "1"}):
        for lora in ("apart", "joined"):
            if lora == "joined" and ranks: continue
            home, other = lora, "joined" if lora == "apart" else "apart"; name = f"{wt} {lora} LoRA{' two ranks' if ranks else ''} on the {other} model:"
            none = run("new", home, "none", wt)[0]; good = run("new", home, lora, wt, **ranks)
            for way, env in (("one op", {}), ("separate", SLOW)):
                # each way against the same way on the LoRA's own kind of model: on q8 and q4 the two ways themselves differ, and did before 323
                same = run("old" if old else "new", home, lora, wt, **ranks, **env)
                gap = rel(same[0], good[0], none)  # how far the two ways are apart without 323, on this processor: 7e-4 on one and 2.3e-3 on another for f16
                if env: print("    ", wt, lora, "LoRA on its own kind, separate against one op: %.1e of the effect" % gap)
                got = run("new", other, lora, wt, **ranks, **env); e = rel(got[0], same[0], none); used = got[2].split(",")[0].split()
                cross = rel(got[0], good[0], none)
                say(e < 1e-3 and used[1] == used[3] and (way != "one op" or "concat 0" in got[2]) and cross <= gap * 1.01 + 1e-6, name, way, "off by %.1e of the LoRA's effect;" % e, got[2])
            m = [run("new", x, lora, wt, MERGED="1", **ranks)[0] for x in (home, other)]
            say(rel(m[1], m[0]) < 1e-6, name, "merged weights off by %.1e" % rel(m[1], m[0]))
            if old:
                o = run("old", other, lora, wt, **ranks); e = rel(o[0], good[0], none); say(e > .1, name, "WITHOUT 323 off by %.2f of the effect;" % e, o[2])
                a, b = run("old", home, lora, wt, **ranks), good; say(a[1] == b[1], f"{wt} {lora} LoRA on its own kind: byte for byte as without 323")
    # two at once, one of each kind, against the same two stacked into one joined LoRA on the joined model
    none = run("new", "joined", "none", wt)[0]
    for way, env in (("one op", {}), ("separate", SLOW)):
        want = run("old" if old else "new", "joined", "stacked", wt, **env)[0]
        for model in ("joined", "apart"):
            got = run("new", model, "both", wt, **env); e = rel(got[0], want, none); used = got[2].split(",")[0].split()
            say(e < 1e-3 and used[1] == used[3] and (way != "one op" or "concat 0" in got[2]), wt, f"a joined and an apart LoRA at once on the {model} model:", way, "off by %.1e of their effect;" % e, got[2])
if old:
    for wt in ("f32", "q4", "q8"):
        for model in ("joined", "apart"):
            for env in ({}, {"NM_QWEN21_FUSED": "0"}):
                a, b = run("old", model, "none", wt, **env), run("new", model, "none", wt, **env); say(a[1:] == b[1:], f"{wt} {model} model, no LoRA {env}: byte for byte as without 323;", b[2])
print("PASS" if not bad else f"FAIL: {bad}"); sys.exit(bad > 0)

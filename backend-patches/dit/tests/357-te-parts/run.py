"""dit/357, NM_TE_PARTS: a text encoder on the processor in parts, each let go after it ran. The same result, bit for bit, in a fraction of the memory.
usage: run.py SD_CLI ENCODER [more sd-cli words]   One prompt short and one long, whole and in parts; the process is ended when the result is known."""
import os, re, subprocess, sys, time
cli, te, *more = sys.argv[1:]; bad = 0
def one(name, prompt, parts):
    log = f"{name}.txt"; t = time.time(); peak = 0
    p = subprocess.Popen(["stdbuf", "-oL", "-eL", cli, "--llm", te, *more, "--params-backend", "all=disk", "--log-level", "debug", "-p", prompt, "-o", "x.png"], stdout=open(log, "w"), stderr=subprocess.STDOUT, env={**os.environ, "NM_TE_PARTS": parts})
    while p.poll() is None:
        try: peak = max(peak, int(re.search(r"RssAnon:\s+(\d+)", open(f"/proc/{p.pid}/status").read())[1]) // 1024)
        except (OSError, TypeError): pass
        if "te result:" in open(log, errors="replace").read(): break
        time.sleep(.01)
    s = time.time() - t; p.kill(); p.wait(); L = open(log, errors="replace").read(); r = re.search(r"te result: (\w+), (\d+) values", L); n = len(re.findall(r"executing segment", L))
    if not r: print(L[-3000:]); sys.exit(f"::error::{name}: no result")
    print(f"{name}: {r[1]}, {r[2]} values, {n} parts, at most {peak} MB of its own, {s:.1f} s", flush=True); return r[1], n, peak
words = "masterpiece, best quality, safe, a white lighthouse on a cliff above the sea at sunset, waves, scenery, no humans"
for name, p in (("short", words), ("long", ", ".join([words, "a small boat with a red sail, gulls, wet stones, heavy clouds with light between them"] * 4))):
    a, na, ma = one(name + "-whole", p, "0"); b, nb, mb = one(name + "-parts", p, "1")
    for ok, what in ((a == b, "the same result"), (na < 2 and nb > 20, f"{na} and {nb} parts"), (mb < .5 * ma, f"{mb} MB instead of {ma}")):
        print("ok    " if ok else "FAILED", name, what); bad += not ok
if one("other", words.replace("white", "red"), "1")[0] == b: bad += 1; print("FAILED another prompt gives the same number")
sys.exit(bad > 0)

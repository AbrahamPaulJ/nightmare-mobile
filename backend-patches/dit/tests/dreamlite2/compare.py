"""compare.py noise <original> <name> <file>   writes the noise the makers' run began with, in the engine's order
compare.py text <original> <name> <file>    their text, for the run that takes it in place of ours
compare.py <original> <ours>                  every number of every case against theirs"""
import sys
from pathlib import Path
import numpy as np
from PIL import Image
from safetensors.numpy import load_file


def pack(x):  # [1, 32, H, W] to the engine's [128, H/2, W/2]
    x = x.reshape(x.shape[-3:]); c, h, w = x.shape
    return x.reshape(c, h // 2, 2, w // 2, 2).transpose(0, 2, 4, 1, 3).reshape(4 * c, h // 2, w // 2)


if sys.argv[1] == "noise":
    pack(load_file(f"{sys.argv[2]}/{sys.argv[3]}.safetensors")["noise"]).astype("<f4").tofile(sys.argv[4]); raise SystemExit
if sys.argv[1] == "text":
    load_file(f"{sys.argv[2]}/{sys.argv[3]}.safetensors")["text"].astype("<f4").tofile(sys.argv[4]); raise SystemExit
theirs, ours = sys.argv[1:]
bad = 0
# Weights rounded to 8 bits are off from the first value on (0.03 to 0.05 in the text, 0.02 to 0.10 in the first step) and make a close, not the same picture.
limit = 0.15 if Path(ours).name.startswith(("q", "mix")) else 0.03
for name in sorted(p.stem for p in Path(ours).glob("*.txt")):
    source = name.split("+")[0]; want = load_file(f"{theirs}/{source}.safetensors"); line = []
    try:
        for k in ["text", "reference"] + [f"{a}{i}" for i in range(4) for a in "txv"]:
            if k not in want: continue
            a = want[k] if k[0] == "t" else pack(want[k]); b = np.fromfile(f"{ours}/{name}/{k}.bin", "<f4")
            if a.size != b.size: line.append(f"{k} SIZE {a.size} {b.size}"); bad = 1; continue
            a = a.ravel().astype("f8"); e = np.sqrt(((a - b) ** 2).mean() / (a ** 2).mean())
            line.append(f"{k} {e:.5f}")
            if k in ("text", "reference", "t0", "v0") and not e < limit: bad = 1
        p, q = (np.asarray(Image.open(d).convert("RGB"), "f8") for d in (f"{theirs}/{source}.png", f"{ours}/{name}.png"))
        db = 10 * np.log10(255 ** 2 / max(((p - q) ** 2).mean(), 1e-9)); line.append(f"picture {db:.1f} dB")
        if not db > 25: bad = 1
    except Exception as e:
        line.append(f"FAILED {e!r}"); bad = 1
    print(name, "|", ", ".join(line))
raise SystemExit(bad)

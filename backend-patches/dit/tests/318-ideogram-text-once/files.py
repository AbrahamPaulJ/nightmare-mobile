# files.py <folder of tests/316-ideogram-46/make.py>: a made-up LoRA on the text projection alone (dit/318's own layer), and the two pictures as P6.
import json, struct, sys
import numpy as np
from PIL import Image
d = sys.argv[1]; r = np.random.default_rng(318); k = "diffusion_model.llm_cond_proj"
t = {k + ".lora_A.weight": r.standard_normal((8, 832)).astype("f4") / 8, k + ".lora_B.weight": r.standard_normal((512, 8)).astype("f4") / 2}
h, o = {}, 0
for n, v in t.items(): h[n] = {"dtype": "F32", "shape": list(v.shape), "data_offsets": [o, o + v.nbytes]}; o += v.nbytes
j = json.dumps(h).encode(); j += b" " * (-len(j) % 8)
open(d + "/textlora.safetensors", "wb").write(struct.pack("<Q", len(j)) + j + b"".join(v.tobytes() for v in t.values()))
for n in "ab": Image.open(f"{d}/{n}.png").convert("RGB").save(f"{d}/{n}.ppm")

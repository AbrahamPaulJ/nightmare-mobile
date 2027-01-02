"""The same MOSS-Image weights in two layouts, for golden_moss.sh: an imported fine-tune as the community publishes it (proj.qkv,
"model.diffusion_model." names, no rope.bands, Q8_0 or Q4_0 blocks, scales beside some matrices), and the split one HexAnima's exporters
read, every value written out as float32. What mossconv makes of the first must be what their Python makes of the second.
usage: golden_moss_import.py MODELDIR IMPORTDIR SPLITDIR
       golden_moss_import.py --spoil IMPORTDIR OUTDIR value|scale|length|fixed|gates"""
import os, sys
import numpy as np
import gguf
from gguf import GGMLQuantizationType as Q

PRE = "model.diffusion_model."


def links(src, dst):   # everything but the DiT is the same file
    os.makedirs(dst, exist_ok=True)
    for f in os.listdir(src):
        if f != "dit.gguf" and not os.path.lexists(f"{dst}/{f}"): os.symlink(os.path.realpath(f"{src}/{f}"), f"{dst}/{f}")


def write(path, tensors):   # name -> (array as stored, GGUF type)
    w = gguf.GGUFWriter(path, "moss_image")
    for n, (a, t) in tensors.items(): w.add_tensor(n, a, raw_dtype=t)
    w.write_header_to_file(); w.write_kv_data_to_file(); w.write_tensors_to_file(); w.close()


def read(path): return {t.name: (np.array(t.data), t.tensor_type) for t in gguf.GGUFReader(path).tensors}


if sys.argv[1] == "--spoil":
    src, dst, how = sys.argv[2:]
    links(src, dst); t = read(src + "/dit.gguf")
    if how == "value":                                    # one weight in the middle of k's third of qkv
        a, q = t[PRE + "layers.0.proj.qkv.weight"]; a[3072 + 40, 34 * 3 + 2 + 5] ^= 0x40
    elif how == "scale":                                  # one row's scale
        a, q = t[PRE + "layers.1.proj.qkv.weight_scale"]; a[7000] *= 2
    elif how == "length":                                 # a scale that fits no known form
        t[PRE + "layers.1.proj.ffn_down.weight_scale"] = (np.ones(7, np.float32), Q.F32)
    elif how in ("fixed", "gates"):                       # an fp16-fix build of the same weights, by export_moss_orig.py's SW.fix read backwards; "gates": a factor nobody uses
        c = np.float32(1 / 16 if how == "fixed" else 1 / 4); done = 0
        for n in [n for n in t if not n.endswith(("_scale", ".scale_weight"))]:
            m = n[len(PRE):]; gate = m.startswith("shared_block_modulation.")
            if not (gate or m.startswith(("video_embedder.", "text_embedder.proj.")) or m.startswith("text_embedder.blocks.") and (".proj." in m or ".ffn_down." in m)): continue
            f = gguf.quants.dequantize(*t[n]).astype(np.float32).copy(); r = len(f) // 6; done += 1
            if gate: f[2 * r:3 * r] *= c; f[5 * r:] *= c
            else: f *= c
            t[n] = (f, Q.F32)
        assert done == 14, done                           # 2 + 2 + 2 blocks x 4 + the gates' 2
    else: raise SystemExit(how)
    write(dst + "/dit.gguf", t); raise SystemExit

model, imp, split = sys.argv[1:]
for d in (imp, split): links(model, d)
rng = np.random.default_rng(20270102)
old = {n: gguf.quants.dequantize(a, t).astype(np.float32) for n, (a, t) in read(model + "/dit.gguf").items()}
del old["rope.bands"]
for i in range(2):
    p = f"layers.{i}.proj."; old[p + "qkv.weight"] = np.concatenate([old.pop(p + f"{n}.weight") for n in "qkv"])

# One number, one a row, both names, and one stored in 16 bits; the other matrices have none.
scales = {"layers.0.proj.qkv.weight_scale": np.array([0.37], np.float32), "layers.1.proj.qkv.weight_scale": rng.uniform(0.2, 3, 9216).astype(np.float32),
          "layers.0.proj.ffn_up_gate.scale_weight": rng.uniform(0.2, 3, 16384).astype(np.float32), "layers.1.proj.ffn_down.weight_scale": rng.uniform(0.2, 3, 3072).astype(np.float16),
          "text_embedder.blocks.1.qkv.weight_scale": rng.uniform(0.2, 3, 9216).astype(np.float32), "video_head_modulation.weight_scale": np.array([1.7], np.float32)}
a, b = {}, {}
for n, v in old.items():
    if n.endswith((".bias", "norm.weight", "norm1.weight", "norm2.weight", "norm_video.weight")): q = Q.F32
    elif n.startswith("layers.0."): q = Q.Q8_0
    elif n.startswith("layers.1."): q = Q.Q4_0
    elif n.startswith("text_embedder."): q = Q.F16
    else: q = Q.Q8_0
    s = gguf.quants.quantize(v, q); a[PRE + n] = (s, q); f = gguf.quants.dequantize(s, q).astype(np.float32)
    for k in (".weight_scale", ".scale_weight"):
        c = scales.get(n.removesuffix(".weight") + k)
        if c is not None: f = f * c.astype(np.float32).reshape(-1, 1); a[PRE + n.removesuffix(".weight") + k] = (c, Q.F16 if c.dtype == np.float16 else Q.F32)
    if n.endswith("proj.qkv.weight"):
        for j, m in enumerate("qkv"): b[n.replace("qkv", m)] = (f[j * 3072:(j + 1) * 3072], Q.F32)
    else: b[n] = (f, Q.F32)
assert sum(k.endswith("_scale") or k.endswith("scale_weight") for k in a) == len(scales)
# The model's own bands, by the formula that gives the published ones bit for bit.
b["rope.bands"] = (1 / np.power(np.float32(10000), np.arange(16, dtype=np.float32) / np.float32(16)), Q.F32)
write(imp + "/dit.gguf", a); write(split + "/dit.gguf", b)
print("wrote", imp, len(a), "and", split, len(b))

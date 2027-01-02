"""HexAnima's own Python MOSS exporters run on OUR inputs: the reference mossconv is compared with, byte for byte (golden_moss.sh).
The packing code is theirs, imported unchanged from the HexAnima checkout (moss/export_moss.py pack_layer / pack_refiner / pack_proj,
moss/export_te.py pack_te_layer / q4a_tiles / q4k_parts, moss/export_all_q8.py q8tiles); adapted only where their scripts name files
we do not have or types they never met:
  - export_glue.py and export_te_all.py are short scripts with fixed paths: their lines are repeated here with our file names;
  - the turbo LoRA slot holds lodestones' DMD LoRA at --strength, scaled as make_lora8.py does (alpha / rank * strength, a float32
    multiply of B), where export_moss.py used darask0's LoRA at alpha / rank;
  - export_te.py packs only Q4_K as 4-bit "q4a" tiles and requantises everything else to q8; our encoder is Q4_0 (and Q4_1 for four
    ffn_down), which fit q4a WITHOUT loss (Q4_0: scale d, min -8d; Q4_1: scale d, min m), so pack_mat / pack_gu are repeated with
    those two types added. Every q4a matrix is unpacked again with their unpack_q4a and must equal the GGUF's own dequantisation
    exactly (the "lossless" claim, checked here, not assumed);
  - embd: their embd.q4k is the GGUF's token_embd bytes as they are; ours is Q4_0 and goes to embd.q40 the same way;
  - tok_*.txt: no script of theirs is published (moss/NOTES.md:117 describes the files); QwenTok.java's reader defines the format.
usage: golden_moss_ref.py HEXANIMA MODELDIR OUTDIR [--strength 0.7] [--blocks all|0,41] [--layers all|0,3] [--skip glue,embd,tok,ref,te,dit]"""
import argparse, json, os, sys
import numpy as np

ap = argparse.ArgumentParser()
ap.add_argument("hx"); ap.add_argument("model"); ap.add_argument("out")
ap.add_argument("--strength", type=float, default=0.7); ap.add_argument("--blocks", default="all"); ap.add_argument("--layers", default="all")
ap.add_argument("--skip", default=""); ap.add_argument("--tokenizer", default=None)
a = ap.parse_args()
sys.path.insert(0, os.path.join(a.hx, "moss"))
import torch, gguf
from gguf import GGMLQuantizationType as QT
from safetensors import safe_open
from moss_ref import W, Lora
from export_moss import pack_layer, pack_refiner, pack_proj
import export_te
from export_te import pack_te_layer, q4k_parts, q4a_tiles, unpack_q4a, _mat_q8, Q

M, O = a.model, a.out; skip = set(a.skip.split(",")) - {""}
for d in ("te", "ref", "dit"): os.makedirs(os.path.join(O, d), exist_ok=True)
def sel(spec, n): return list(range(n)) if spec == "all" else [int(x) for x in spec.split(",")]

# ---- glue.bin: export_glue.py's lines with our file names ----
if "glue" not in skip:
    import struct
    g = W(M + "/dit.gguf"); tp = safe_open(M + "/time_embedding.safetensors", "pt"); ds = safe_open(M + "/dataspace.safetensors", "pt")
    T = []
    f32 = lambda t: t.float().contiguous().numpy().astype(np.float32); f16 = lambda t: t.float().contiguous().numpy().astype(np.float16)
    T.append(("video_embedder.weight", 0, f32(g("video_embedder.weight")))); T.append(("video_embedder.bias", 0, f32(g("video_embedder.bias"))))
    for n in ("time_embedding.0.weight", "time_embedding.0.bias", "time_embedding.2.weight", "time_embedding.2.bias"): T.append((n, 0, f32(tp.get_tensor(n))))
    T.append(("shared_block_modulation.weight", 1, f16(g("shared_block_modulation.weight")))); T.append(("shared_block_modulation.bias", 0, f32(tp.get_tensor("shared_block_modulation.bias"))))
    T.append(("video_head_modulation.weight", 1, f16(g("video_head_modulation.weight")))); T.append(("video_head_modulation.bias", 0, f32(tp.get_tensor("video_head_modulation.bias"))))
    T.append(("final_linear_video.weight", 0, f32(g("final_linear_video.weight")))); T.append(("final_norm_video.weight", 0, f32(g("final_norm_video.weight"))))
    T.append(("latent_mix.Q", 0, f32(ds.get_tensor("latent_mix.Q")))); T.append(("step_codes", 0, f32(ds.get_tensor("step_codes")))); T.append(("rope.bands", 0, f32(g("rope.bands"))))
    vs = safe_open(M + "/vae.safetensors", "pt")
    T.append(("bn.mean", 0, f32(vs.get_tensor("bn.running_mean")))); T.append(("bn.var", 0, f32(vs.get_tensor("bn.running_var"))))
    hdr = 8 + len(T) * (40 + 4 + 4 + 12 + 8 + 8); off = (hdr + 127) // 128 * 128; ent = b""; data = []
    for name, dt, arr in T:
        d = list(arr.shape) + [1] * (3 - arr.ndim)
        ent += struct.pack("<40sii3iqq", name.encode(), dt, arr.ndim, *d, off, arr.nbytes); data.append((off, arr.tobytes())); off = (off + arr.nbytes + 127) // 128 * 128
    with open(O + "/glue.bin", "wb") as f:
        f.write(b"MGL1" + struct.pack("<i", len(T)) + ent)
        for o, b in data: f.seek(o); f.write(b)
    print("ref glue.bin", os.path.getsize(O + "/glue.bin"), flush=True)
    del g

# ---- tok_*.txt in QwenTok.java's format: vocab line = id, merges "a b" in rank order, special "id<TAB>content" ----
if "tok" not in skip:
    tj = json.load(open(a.tokenizer or (M + "/tokenizer.json"), encoding="utf-8"))
    v = tj["model"]["vocab"]; inv = [""] * (max(v.values()) + 1)
    for t, i in v.items(): inv[i] = t
    wr = lambda n, s: open(O + "/" + n, "w", encoding="utf-8", newline="\n").write(s)
    wr("tok_vocab.txt", "".join(t + "\n" for t in inv))
    wr("tok_merges.txt", "".join((m if isinstance(m, str) else " ".join(m)) + "\n" for m in tj["model"]["merges"]))
    wr("tok_special.txt", "".join(f"{x['id']}\t{x['content']}\n" for x in tj["added_tokens"]))
    print("ref tok", len(inv), "tokens", flush=True)

# ---- the encoder ----
if "te" not in skip or "embd" not in skip:
    q = Q(M + "/llm.gguf")
    Q4 = (QT.Q4_K, QT.Q4_0, QT.Q4_1)
    def parts(t, rows, cols):
        """4-bit tensor -> (nibbles [rows, cols] u8, scale [rows, cols/32] f32, min [rows, cols/32] f32); Q4_K is export_te.q4k_parts"""
        if t.tensor_type == QT.Q4_K: return q4k_parts(t.data, rows, cols)
        bs = 18 if t.tensor_type == QT.Q4_0 else 20
        b = np.asarray(t.data).reshape(rows, cols // 32, bs)
        d = b[:, :, 0:2].copy().view(np.float16).astype(np.float32)[..., 0]
        if t.tensor_type == QT.Q4_0: m = -8 * d
        else: m = b[:, :, 2:4].copy().view(np.float16).astype(np.float32)[..., 0]
        qs = b[:, :, bs - 16:]
        nib = np.concatenate((qs & 15, qs >> 4), axis=2).reshape(rows, cols)   # ggml: low nibbles are values 0..15, high 16..31
        return nib, d, m
    def lossless(rec, nb, kb, ref_oi, what):
        u = unpack_q4a(rec, nb, kb)                                          # [K, N]
        if not np.array_equal(u, ref_oi.T): raise SystemExit(f"q4a of {what} is NOT lossless: max err {np.abs(u - ref_oi.T).max()}")
    def pack_mat(q, name):                                                   # export_te.pack_mat with Q4_0 / Q4_1 added
        t = q.t[name]
        out, inn = int(t.shape[1]), int(t.shape[0])
        if t.tensor_type in Q4:
            qq, S, Mn = parts(t, out, inn); rec = q4a_tiles(qq, S, Mn)
            if t.tensor_type != QT.Q4_K: lossless(rec, out // 32, inn // 32, q(name).numpy(), name)
            return rec, 2, out // 32, inn // 32
        return _mat_q8(q(name).numpy()), 1, out // 32, inn // 32
    def pack_gu(q, p):                                                       # export_te.pack_gu with Q4_0 / Q4_1 added
        tg, tu = q.t[p + "ffn_gate.weight"], q.t[p + "ffn_up.weight"]
        inter = lambda a, b: np.stack((a.reshape(-1, 32, *a.shape[1:]), b.reshape(-1, 32, *b.shape[1:])), 1).reshape(-1, *a.shape[1:])
        if tg.tensor_type == tu.tensor_type and tg.tensor_type in Q4:
            a_, b_ = parts(tg, 12288, 4096), parts(tu, 12288, 4096)
            rec = q4a_tiles(inter(a_[0], b_[0]), inter(a_[1], b_[1]), inter(a_[2], b_[2]))
            if tg.tensor_type != QT.Q4_K: lossless(rec, 768, 128, inter(q(p + "ffn_gate.weight").numpy(), q(p + "ffn_up.weight").numpy()), p + "ffn_gate/up")
            return rec, 2, 768, 128
        return _mat_q8(inter(q(p + "ffn_gate.weight").numpy(), q(p + "ffn_up.weight").numpy())), 1, 768, 128
    export_te.pack_mat = pack_mat; export_te.pack_gu = pack_gu
    if "embd" not in skip:
        t = q.t["token_embd.weight"]
        open(O + ("/embd.q40" if t.tensor_type == QT.Q4_0 else "/embd.q4k"), "wb").write(np.asarray(t.data).tobytes()); print("ref embd", flush=True)
    if "te" not in skip:
        n = 0
        while f"blk.{n}.attn_norm.weight" in q.t: n += 1
        for i in sel(a.layers, n):
            b, info = pack_te_layer(q, i); open(f"{O}/te/te{i:02d}.bin", "wb").write(b); print("ref te", i, len(b), info, flush=True)
        w = q("output_norm.weight").numpy().astype(np.float32); open(f"{O}/te/te{n:02d}.bin", "wb").write(w.tobytes() + bytes(16384 - w.nbytes))   # export_te_all.py

# ---- the DiT: export_moss.py's packers; the turbo slot = lodestones' LoRA at alpha / rank * strength ----
if "ref" not in skip or "dit" not in skip:
    g = W(M + "/dit.gguf")
    if "ref" not in skip:   # export_moss_orig.py's main: proj.bin, ref0.bin, ref1.bin
        open(O + "/ref/proj.bin", "wb").write(pack_proj(g))
        for i in range(2):
            b, _ = pack_refiner(g, i); assert len(b) == 135397376; open(f"{O}/ref/ref{i}.bin", "wb").write(b)
        print("ref refiner", flush=True)
    if "dit" not in skip:
        # mossconv.cpp, LORA_SHIFT: B times 8, A through 8. Theirs keeps both as they are, which loses 5 to 27 % of the product under the scale floor.
        class Eighth:
            def __init__(self, f): self.f = f
            def get_tensor(self, k): t = self.f.get_tensor(k); return t / 8 if k.endswith("lora_down.weight") else t
        class Lodestones(Lora):
            def __init__(self, path): super().__init__(path); self.f = Eighth(self.f)
            def __call__(self, i, n):
                A, B, s = super().__call__(i, n); return A, B, s * a.strength * 8
        lo = Lodestones(M + "/lora_latest.safetensors")
        n = 0
        while f"layers.{n}.proj.q.weight" in g.t: n += 1
        for i in sel(a.blocks, n):
            b, sz = pack_layer(g, lo, i); assert len(b) == 135397376; open(f"{O}/dit/blk{i:02d}.bin", "wb").write(b); print("ref block", i, flush=True)
print("REF DONE")

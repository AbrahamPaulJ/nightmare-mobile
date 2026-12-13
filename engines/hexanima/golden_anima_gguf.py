"""Golden check of animaconv's GGUF path (backend-patches/hexanima/004).
  python golden_anima_gguf.py make SRC.safetensors OUT.gguf   -> a Q8_0 GGUF in our app's layout (AnimaGguf.kt's rule:
                                                                 no prefix, F32 for 1-D, final_layer.*, t_embedder.* and
                                                                 rows not a multiple of 32, Q8_0 for the rest)
  python golden_anima_gguf.py check OUT.gguf TILEDIR          -> decodes TILEDIR/blkNN.bin and small.bin and compares them
                                                                 with the GGUF's own dequantisation: must be EXACT."""
import sys
import numpy as np
import gguf
from gguf.quants import quantize, dequantize
from safetensors.numpy import load_file

ORDER = ["self_attn.q_proj", "self_attn.k_proj", "self_attn.v_proj", "self_attn.output_proj", "cross_attn.q_proj",
         "cross_attn.k_proj", "cross_attn.v_proj", "cross_attn.output_proj", "mlp.layer1", "mlp.layer2"]
Q8 = gguf.GGMLQuantizationType.Q8_0


def make(src, out):
    t = load_file(src)
    w = gguf.GGUFWriter(out, "cosmos")
    for k, v in t.items():
        name = k[4:] if k.startswith("net.") else k
        v = v.astype(np.float32)
        if v.ndim == 1 or name.startswith("final_layer.") or name.startswith("t_embedder.") or v.shape[-1] % 32:
            w.add_tensor(name, v)
        else:
            w.add_tensor(name, quantize(v, Q8), raw_dtype=Q8)
    w.write_header_to_file(); w.write_kv_data_to_file(); w.write_tensors_to_file(); w.close()
    print("wrote", out)


def deq(r, name):
    t = r[name]
    a = np.asarray(t.data)
    if t.tensor_type == gguf.GGMLQuantizationType.F32:
        return a.astype(np.float32).reshape([int(x) for x in reversed(t.shape)])
    return dequantize(a, t.tensor_type).reshape([int(x) for x in reversed(t.shape)])


def check(g, tiles):
    rd = gguf.GGUFReader(g)
    r = {t.name: t for t in rd.tensors}
    bad = 0
    b = 0
    while f"blocks.{b}.self_attn.q_proj.weight" in r:
        raw = np.fromfile(f"{tiles}/blk{b:02d}.bin", dtype=np.uint8)
        o = 0
        for nm in ORDER:
            W = deq(r, f"blocks.{b}.{nm}.weight")  # [N][K]
            N, K = W.shape
            rec = raw[o:o + (N // 32) * (K // 32) * 1152].reshape(N // 32, K // 32, 1152)
            o += rec.size
            sc = rec[:, :, :128].copy().view(np.float16).reshape(N // 32, K // 32, 64)[:, :, ::2].astype(np.float32)
            q = rec[:, :, 128:].astype(np.int16).reshape(N // 32, K // 32, 16, 32, 2) - 128   # [nb][kb][kk][nn][e]
            dec = q.astype(np.float32) * sc[:, :, None, :, None]
            dec = dec.transpose(0, 3, 1, 2, 4).reshape(N, K)  # n = nb*32+nn, k = kb*32+kk*2+e
            zero = np.all(W.reshape(N, K // 32, 32) == 0, axis=2)  # all-zero blocks carry scale 1, q 0: decode 0 too
            if not np.array_equal(dec, W):
                print(f"::error::block {b} {nm}: tiles differ from the GGUF (max {np.abs(dec - W).max()})"); bad += 1
            elif zero.any():
                print(f"block {b} {nm}: {int(zero.sum())} all-zero blocks, exact")
        o += 4096
        for m in ("self_attn", "cross_attn", "mlp"):
            for k in (1, 2):
                W = deq(r, f"blocks.{b}.adaln_modulation_{m}.{k}.weight")
                h = raw[o:o + W.size * 2].view(np.float16).reshape(W.shape)
                o += W.size * 2
                if not np.array_equal(h, W.astype(np.float16)):
                    print(f"::error::block {b} modulation {m}.{k} differs"); bad += 1
        if o != raw.size:
            print(f"::error::block {b}: {raw.size} bytes, decoded {o}"); bad += 1
        b += 1
    s = open(f"{tiles}/small.bin", "rb").read()
    n = int.from_bytes(s[:4], "little"); p = 4; seen = 0
    for _ in range(n):
        nl = int.from_bytes(s[p:p + 4], "little"); p += 4
        name = s[p:p + nl].decode(); p += nl
        nd = int.from_bytes(s[p:p + 4], "little"); p += 4
        dims = np.frombuffer(s[p:p + 8 * nd], dtype=np.int64); p += 8 * nd
        cnt = int(np.prod(dims)); h = np.frombuffer(s[p:p + 2 * cnt], dtype=np.float16).reshape(dims); p += 2 * cnt
        W = deq(r, name)
        if list(W.shape) != list(dims) or not np.array_equal(h, W.astype(np.float16)):
            print(f"::error::small.bin {name} differs"); bad += 1
        seen += 1
    print(f"golden animaconv GGUF: {b} blocks and {seen} small tensors checked, {'EXACT' if not bad else str(bad) + ' differ'}")
    sys.exit(1 if bad else 0)


if __name__ == "__main__":
    make(sys.argv[2], sys.argv[3]) if sys.argv[1] == "make" else check(sys.argv[2], sys.argv[3])

# make.py <folder>: a tiny Ideogram 4 and 4.6 with made-up weights (the real files' names and rules, 512 wide instead of 4608, 3 layers of 34), a
# tiny Qwen3-VL for them, and two drawn reference pictures.
import json, struct, sys, zlib
import numpy as np
out = sys.argv[1]; rng = np.random.default_rng(46)
E, FF, TE, AD, LLM = 512, 1024, 64, 512, 13 * 64
def save(path, t):
    h, o = {}, 0
    for k, v in t.items(): h[k] = {"dtype": "F32", "shape": list(v.shape), "data_offsets": [o, o + v.nbytes]}; o += v.nbytes
    j = json.dumps(h).encode(); j += b" " * (-len(j) % 8)
    with open(path, "wb") as f:
        f.write(struct.pack("<Q", len(j)) + j)
        for v in t.values(): f.write(v.tobytes())
def lin(t, n, i, o, bias=True, g=1.0):
    t[n + ".weight"] = (rng.standard_normal((o, i)) * g / i ** .5).astype("f4")
    if bias: t[n + ".bias"] = (rng.standard_normal(o) * .1 * g).astype("f4")
def one(t, n, d): t[n + ".weight"] = (1 + .1 * rng.standard_normal(d)).astype("f4")
d = {}; P = "model.diffusion_model."
lin(d, P + "input_proj", 128, E); one(d, P + "llm_cond_norm", LLM); lin(d, P + "llm_cond_proj", LLM, E)
lin(d, P + "t_embedding.mlp_in", E, E); lin(d, P + "t_embedding.mlp_out", E, E); lin(d, P + "adaln_proj", E, AD)
d[P + "embed_image_indicator.weight"] = rng.standard_normal((2, E)).astype("f4")
for i in range(3):
    L = P + "layers.%d." % i
    lin(d, L + "attention.qkv", E, 3 * E, False); lin(d, L + "attention.o", E, E, False)
    one(d, L + "attention.norm_q", 256); one(d, L + "attention.norm_k", 256)
    lin(d, L + "feed_forward.w1", E, FF, False); lin(d, L + "feed_forward.w2", FF, E, False); lin(d, L + "feed_forward.w3", E, FF, False)
    for n in ("attention_norm1", "attention_norm2", "ffn_norm1", "ffn_norm2"): one(d, L + n, E)
    lin(d, L + "adaln_modulation", AD, 4 * E)
lin(d, P + "final_layer.adaln_modulation", AD, E); lin(d, P + "final_layer.linear", E, 128)
save(out + "/four.safetensors", d)
lin(d, P + "ref_latent_proj", 512, E); d[P + "reference_latent_indicator.weight"] = rng.standard_normal((2, E)).astype("f4")
save(out + "/foursix.safetensors", d)
t = {"model.embed_tokens.weight": rng.standard_normal((151936, TE)).astype("f4")}
for i in range(36):
    L = "model.layers.%d." % i
    lin(t, L + "self_attn.q_proj", TE, 4096, False); lin(t, L + "self_attn.k_proj", TE, 1024, False); lin(t, L + "self_attn.v_proj", TE, 1024, False)
    lin(t, L + "self_attn.o_proj", 4096, TE, False); one(t, L + "self_attn.q_norm", 128); one(t, L + "self_attn.k_norm", 128)
    lin(t, L + "mlp.gate_proj", TE, 128, False); lin(t, L + "mlp.up_proj", TE, 128, False); lin(t, L + "mlp.down_proj", 128, TE, False)
    one(t, L + "input_layernorm", TE); one(t, L + "post_attention_layernorm", TE)
one(t, "model.norm", TE)
save(out + "/llm.safetensors", t)
def png(path, a):
    raw = b"".join(b"\0" + r.tobytes() for r in a); c = lambda k, b: struct.pack(">I", len(b)) + k + b + struct.pack(">I", zlib.crc32(k + b))
    open(path, "wb").write(b"\x89PNG\r\n\x1a\n" + c(b"IHDR", struct.pack(">IIBBBBB", a.shape[1], a.shape[0], 8, 2, 0, 0, 0)) + c(b"IDAT", zlib.compress(raw)) + c(b"IEND", b""))
def scene(w, h, k):
    y, x = np.mgrid[0:h, 0:w]; a = np.stack([x * 255 // w, y * 255 // h, (x // 16 + y // 16) % 2 * 200], 2)
    a[(x - w * k) ** 2 + (y - h / 2) ** 2 < (h / 4) ** 2] = [230, 60, 40]; return a.astype("u1")
png(out + "/a.png", scene(256, 320, .3)); png(out + "/b.png", scene(384, 192, .7))

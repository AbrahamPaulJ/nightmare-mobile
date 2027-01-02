"""Small synthetic stand-ins for the MOSS-Image files our app downloads, for the mossconv golden check (golden_moss.sh).
Real tensor names, shapes and GGUF types (moss-image-sft-q4_0.gguf, unsloth Qwen3.5-9B-Q4_0.gguf, lodestones' DMD files), random
values; 2 DiT blocks instead of 42 and 4 encoder layers instead of 32 (mossconv runs them with MOSSCONV_ANY=1).
Encoder layer 2 swaps in other types on purpose (Q4_K gate/up and attn_gate, Q6_K ffn_down, F16 ssm_out): the Q4_K path is HexAnima's
own (unsloth UD-Q4_K_XL), so it is compared against their unmodified code, and Q6_K / F16 cover the q8 path from those types.
usage: python golden_moss_inputs.py MODELDIR"""
import json, os, sys
import numpy as np
import gguf
from gguf import GGMLQuantizationType as Q
from safetensors.numpy import save_file

out = sys.argv[1]; os.makedirs(out, exist_ok=True)
rng = np.random.default_rng(20261213)


def rnd(*shape, scale=0.02):
    return (rng.standard_normal(shape, dtype=np.float32) * scale).astype(np.float32)


def add(w, name, a, qt):
    """a: float32 [out, in] (torch order); qt: the GGUF type to store"""
    if qt == Q.F32: w.add_tensor(name, a.astype(np.float32))
    elif qt == Q.F16: w.add_tensor(name, a.astype(np.float16))
    elif qt in (Q.Q4_0, Q.Q4_1, Q.Q8_0): w.add_tensor(name, gguf.quants.quantize(a, qt), raw_dtype=qt)
    else: raise ValueError(qt)


def add_raw_k(w, name, out_, in_, qt):
    """random but valid K-quant blocks (gguf-py cannot quantise these): any bits are valid once d / dmin are sane fp16 values"""
    bs = {Q.Q4_K: 144, Q.Q5_K: 176, Q.Q6_K: 210}[qt]
    b = rng.integers(0, 256, size=(out_, in_ // 256, bs), dtype=np.uint8)
    d = (rng.uniform(2e-4, 2e-3, size=(out_, in_ // 256))).astype(np.float16).view(np.uint8).reshape(out_, in_ // 256, 2)
    if qt == Q.Q6_K: b[:, :, 208:210] = d
    else:
        b[:, :, 0:2] = d
        b[:, :, 2:4] = (rng.uniform(1e-4, 1e-3, size=(out_, in_ // 256))).astype(np.float16).view(np.uint8).reshape(out_, in_ // 256, 2)
    w.add_tensor(name, b.reshape(out_, -1), raw_dtype=qt)


# ---- dit.gguf: every block tensor Q4_0 (norms too, as in our file), the text refiner and biases F16, rope.bands F32 ----
w = gguf.GGUFWriter(out + "/dit.gguf", "moss_image")
add(w, "final_linear_video.weight", rnd(128, 3072), Q.Q4_0)
add(w, "final_norm_video.weight", 1 + rnd(3072, scale=0.1), Q.Q4_0)
for i in range(2):
    p = f"layers.{i}."
    add(w, p + "k_norm.weight", 1 + rnd(128, scale=0.1), Q.Q4_0)
    add(w, p + "q_norm.weight", 1 + rnd(128, scale=0.1), Q.Q4_0)
    add(w, p + "norm1.weight", 1 + rnd(3072, scale=0.1), Q.Q4_0)
    add(w, p + "norm2.weight", 1 + rnd(3072, scale=0.1), Q.Q4_0)
    down = rnd(3072, 8192); down[:32, :64] = 0          # a zero tile column: the 6.2e-5 scale floor
    add(w, p + "proj.ffn_down.weight", down, Q.Q4_0)
    ug = rnd(16384, 3072); ug[5, 7] = 3.0               # one outlier
    add(w, p + "proj.ffn_up_gate.weight", ug, Q.Q4_0)
    for n in ("k", "o", "q", "v"): add(w, p + f"proj.{n}.weight", rnd(3072, 3072), Q.Q4_0)
add(w, "rope.bands", np.exp(-rng.uniform(0, 9, 16)).astype(np.float32), Q.F32)
# its six parts as large as the model's own: mossconv tells an fp16-fix build by the gates' (parts 2 and 5)
add(w, "shared_block_modulation.bias", rnd(18432) * np.repeat(np.array([1.2, 22.6, 11.2, 3.1, 11.3, 35.8], np.float32), 3072), Q.F16)
add(w, "shared_block_modulation.weight", rnd(18432, 3072), Q.Q4_0)
for i in range(2):
    p = f"text_embedder.blocks.{i}."
    add(w, p + "ffn_down.bias", rnd(3072), Q.F16); add(w, p + "ffn_down.weight", rnd(3072, 8192), Q.F16)
    add(w, p + "ffn_gate.bias", rnd(8192), Q.F16); add(w, p + "ffn_gate.weight", rnd(8192, 3072), Q.F16)
    add(w, p + "ffn_up.bias", rnd(8192), Q.F16); add(w, p + "ffn_up.weight", rnd(8192, 3072), Q.F16)
    add(w, p + "k_norm.weight", 1 + rnd(128, scale=0.1), Q.F16); add(w, p + "norm1.weight", 1 + rnd(3072, scale=0.1), Q.F16)
    add(w, p + "norm2.weight", 1 + rnd(3072, scale=0.1), Q.F16); add(w, p + "proj.bias", rnd(3072), Q.F16)
    add(w, p + "proj.weight", rnd(3072, 3072), Q.F16); add(w, p + "q_norm.weight", 1 + rnd(128, scale=0.1), Q.F16)
    qb = rnd(9216); qb[100] = 0                          # a zero bias: a zero LoRA-row tile column
    add(w, p + "qkv.bias", qb, Q.F16); add(w, p + "qkv.weight", rnd(9216, 3072), Q.F16)
add(w, "text_embedder.proj.bias", rnd(3072), Q.F16); add(w, "text_embedder.proj.weight", rnd(3072, 4096), Q.F16)
add(w, "time_embedding.0.bias", rnd(3072), Q.F16); add(w, "time_embedding.0.weight", rnd(3072, 256), Q.F16)
add(w, "time_embedding.2.bias", rnd(3072), Q.F16); add(w, "time_embedding.2.weight", rnd(3072, 3072), Q.F16)
add(w, "video_embedder.bias", rnd(3072), Q.F16); add(w, "video_embedder.weight", rnd(3072, 128), Q.Q4_0)
add(w, "video_head_modulation.bias", rnd(6144), Q.F16); add(w, "video_head_modulation.weight", rnd(6144, 3072), Q.Q4_0)
w.write_header_to_file(); w.write_kv_data_to_file(); w.write_tensors_to_file(); w.close()

# ---- llm.gguf: Qwen3.5-9B's layout; layers 0-2 gated delta net, 3 full attention ----
w = gguf.GGUFWriter(out + "/llm.gguf", "qwen35")
w.add_block_count(4)
add(w, "output_norm.weight", 1 + rnd(4096, scale=0.1), Q.F32)
add(w, "token_embd.weight", rnd(512, 4096), Q.Q4_0)      # 512 tokens instead of 248,320
for i in range(4):
    p = f"blk.{i}."
    alt = i == 2
    add(w, p + "attn_norm.weight", 1 + rnd(4096, scale=0.1), Q.F32)
    add(w, p + "post_attention_norm.weight", 1 + rnd(4096, scale=0.1), Q.F32)
    if alt:
        add_raw_k(w, p + "ffn_gate.weight", 12288, 4096, Q.Q4_K); add_raw_k(w, p + "ffn_up.weight", 12288, 4096, Q.Q4_K)
        add_raw_k(w, p + "ffn_down.weight", 4096, 12288, Q.Q6_K)
    else:
        add(w, p + "ffn_gate.weight", rnd(12288, 4096), Q.Q4_0); add(w, p + "ffn_up.weight", rnd(12288, 4096), Q.Q4_0)
        add(w, p + "ffn_down.weight", rnd(4096, 12288), Q.Q4_1 if i == 0 else Q.Q4_0)
    if i < 3:
        add(w, p + "attn_qkv.weight", rnd(8192, 4096), Q.Q4_0)
        if alt: add_raw_k(w, p + "attn_gate.weight", 4096, 4096, Q.Q4_K)
        else: add(w, p + "attn_gate.weight", rnd(4096, 4096), Q.Q4_0)
        add(w, p + "ssm_a", -np.exp(rnd(32, scale=1.0)), Q.F32)
        add(w, p + "ssm_alpha.weight", rnd(32, 4096), Q.Q8_0); add(w, p + "ssm_beta.weight", rnd(32, 4096), Q.Q8_0)
        add(w, p + "ssm_conv1d.weight", rnd(8192, 4, scale=0.3), Q.F32)
        add(w, p + "ssm_dt.bias", rnd(32, scale=1.0), Q.F32); add(w, p + "ssm_norm.weight", 1 + rnd(128, scale=0.1), Q.F32)
        if alt: add(w, p + "ssm_out.weight", rnd(4096, 4096), Q.F16)
        else: add_raw_k(w, p + "ssm_out.weight", 4096, 4096, Q.Q5_K)
    else:
        add(w, p + "attn_q.weight", rnd(8192, 4096), Q.Q4_0); add(w, p + "attn_k.weight", rnd(1024, 4096), Q.Q4_0)
        add(w, p + "attn_v.weight", rnd(1024, 4096), Q.Q4_0); add(w, p + "attn_output.weight", rnd(4096, 4096), Q.Q4_0)
        add(w, p + "attn_q_norm.weight", 1 + rnd(256, scale=0.1), Q.F32); add(w, p + "attn_k_norm.weight", 1 + rnd(256, scale=0.1), Q.F32)
w.write_header_to_file(); w.write_kv_data_to_file(); w.write_tensors_to_file(); w.close()

# ---- lodestones' files: kohya LoRA (fp32, rank 128, alpha 128 as tensors), time path, data-space sampler ----
t = {}
for i in range(2):
    for n, (o, k) in {"q": (3072, 3072), "k": (3072, 3072), "v": (3072, 3072), "o": (3072, 3072), "ffn_up_gate": (16384, 3072), "ffn_down": (3072, 8192)}.items():
        p = f"diffusion_model.layers.{i}.proj.{n}."
        t[p + "lora_down.weight"] = rnd(128, k, scale=0.01); t[p + "lora_up.weight"] = rnd(o, 128, scale=0.005)
        t[p + "alpha"] = np.array(128.0, dtype=np.float32)
save_file(t, out + "/lora_latest.safetensors", metadata={"rank": "128", "alpha": "128.0"})
save_file({"shared_block_modulation.bias": rnd(18432), "time_embedding.0.bias": rnd(3072), "time_embedding.0.weight": rnd(3072, 256),
           "time_embedding.2.bias": rnd(3072), "time_embedding.2.weight": rnd(3072, 3072), "video_head_modulation.bias": rnd(6144)},
          out + "/time_embedding.safetensors")
save_file({"latent_mix.Q": rnd(128, 128, scale=0.1), "step_codes": np.array([1000, 990, 970, 940, 900, 850, 780, 690], np.float32)},
          out + "/dataspace.safetensors")
save_file({"bn.running_mean": rnd(128, scale=0.5), "bn.running_var": np.abs(rnd(128, scale=2.0)) + 0.1,
           "bn.num_batches_tracked": np.array(7, dtype=np.int64), "decoder.conv_in.bias": rnd(384)}, out + "/vae.safetensors")

# ---- tokenizer.json: escapes, astral characters (surrogate pairs), both merge spellings, added tokens with odd content ----
vocab = {"a": 0, "b": 1, "ab": 2, "Ġ": 3, "Ġa": 4, "é\U0001F600": 5, "q\"uo\\te/": 6, "Ċ": 7, "x y": 8, "\U00010348z": 9}
tj = {"version": "1.0", "truncation": None, "padding": None,
      "added_tokens": [{"id": 10, "content": "<|im_start|>", "single_word": False, "special": True},
                       {"id": 11, "content": "<|im_end|>", "special": True}, {"id": 12, "content": "<think>", "special": False},
                       {"id": 13, "content": "ü\U0001F680 \"x\"", "special": False}],
      "normalizer": {"type": "NFC"}, "pre_tokenizer": {"type": "Sequence", "pretokenizers": [{"type": "Split", "pattern": {"Regex": "\\s+(?!\\S)"}}]},
      "model": {"type": "BPE", "dropout": None, "unk_token": None, "vocab": vocab,
                "merges": [["a", "b"], "Ġ a", ["é", "\U0001F600"]]}}
json.dump(tj, open(out + "/tokenizer.json", "w", encoding="utf-8"), ensure_ascii=True, indent=1)
json.dump(tj, open(out + "/tokenizer_utf8.json", "w", encoding="utf-8"), ensure_ascii=False)
print("wrote", out)

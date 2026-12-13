"""A 2-block synthetic Anima checkpoint (F16, `net.` names, Anima's real shapes) for the animaconv golden check.
usage: python golden_anima_ckpt.py OUT.safetensors"""
import sys
import numpy as np
from safetensors.numpy import save_file

rng = np.random.default_rng(104)
D = 2048
t = {}


def w(name, *shape, scale=0.02):
    t["net." + name] = (rng.standard_normal(shape, dtype=np.float32) * scale).astype(np.float16)


# outside the blocks: what small.bin carries (a subset of the real list is enough: it is copied by name)
w("x_embedder.proj.1.weight", D, 68)
w("t_embedder.1.linear_1.weight", D, D)
w("t_embedder.1.linear_2.weight", 3 * D, D)
w("t_embedding_norm.weight", D)
w("final_layer.linear.weight", 64, D)
w("llm_adapter.blocks.0.self_attn.q_proj.weight", 1024, 1024)
w("llm_adapter.embed.weight", 64, 1024)
for b in range(2):
    p = f"blocks.{b}."
    for n in ("self_attn.q_proj", "self_attn.k_proj", "self_attn.v_proj", "self_attn.output_proj",
              "cross_attn.q_proj", "cross_attn.output_proj"):
        w(p + n + ".weight", D, D)
    w(p + "cross_attn.k_proj.weight", D, 1024)
    w(p + "cross_attn.v_proj.weight", D, 1024)
    w(p + "mlp.layer1.weight", 4 * D, D)
    w(p + "mlp.layer2.weight", D, 4 * D)
    for n in ("self_attn.q_norm", "self_attn.k_norm", "cross_attn.q_norm", "cross_attn.k_norm"):
        w(p + n + ".weight", 128, scale=1.0)
    for m in ("self_attn", "cross_attn", "mlp"):
        w(p + f"adaln_modulation_{m}.1.weight", 256, D)
        w(p + f"adaln_modulation_{m}.2.weight", 3 * D, 256)
# a zero column block: the converter's scale-of-zero rule (s == 0 -> 1.0)
t["net.blocks.0.mlp.layer2.weight"][:, :32] = 0
save_file(t, sys.argv[1])
print("wrote", sys.argv[1], len(t), "tensors")

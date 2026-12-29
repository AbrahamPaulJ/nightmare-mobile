"""The two LLLite files as the engine reads them (dit/312): one file, the sums that do not depend on a picture already done.
  python pack.py out.safetensors [--inpaint a.safetensors] [--pose b.safetensors]      (--zero: every `up` is zero, for timing)
Slot 0 is the inpaint net, slot 1 the pose net: slot 1 reads what slot 0 left, as in the published node's order.
The maths is sd-scripts networks/control_net_lllite_anima.py (Apache-2.0, 88ff6b53): with c the picture's features and e the
target's depth_embed, h = silu(D x + d), m = silu(M [c + e, h] * (1 + g) + b), (g, b) = F (c + e), and the layer reads x + s (U m + u)."""
import argparse, json, struct
import numpy as np

DIM, C, M, BLOCKS = 2048, 64, 64, 28
ATTN = ["self_attn_q_proj", "self_attn_k_proj", "self_attn_v_proj"]


def read(path):
    raw = open(path, "rb").read()
    n = struct.unpack("<Q", raw[:8])[0]
    head = json.loads(raw[8:8 + n])
    meta = head.pop("__metadata__", {})
    out = {}
    for k, v in head.items():
        a, b = v["data_offsets"]
        d = raw[8 + n + a:8 + n + b]
        if v["dtype"] == "BF16":
            t = (np.frombuffer(d, "<u2").astype(np.uint32) << 16).view(np.float32)
        else:
            t = np.frombuffer(d, {"F16": "<f2", "F32": "<f4"}[v["dtype"]]).astype(np.float32)
        out[k] = t.reshape(v["shape"])
    return out, meta


def write(path, tensors, meta):
    head, at = {"__metadata__": meta}, 0
    for k, t in tensors.items():
        head[k] = {"dtype": {"float16": "F16", "float32": "F32"}[str(t.dtype)], "shape": list(t.shape), "data_offsets": [at, at + t.nbytes]}
        at += t.nbytes
    h = json.dumps(head, separators=(",", ":")).encode()
    h += b" " * (-len(h) % 8)
    with open(path, "wb") as f:
        f.write(struct.pack("<Q", len(h)) + h)
        for t in tensors.values():
            f.write(t.tobytes())


def pack(files, zero=False):
    """files: [inpaint or None, pose or None] as read() gives them"""
    out, slots = {}, [s for s in (0, 1) if files[s] is not None]
    f16 = lambda t: np.ascontiguousarray(t).astype(np.float16)
    f32 = lambda t: np.ascontiguousarray(t).astype(np.float32)
    for s in slots:
        for k, t in files[s].items():
            if k.startswith("lllite_conditioning1."):
                out[f"lllite.cond.s{s}." + k.split(".", 1)[1]] = f32(t)
    diag = lambda parts: np.block([[p if i == j else np.zeros_like(p) for j in range(len(parts))] for i, p in enumerate(parts)])
    for n in range(BLOCKS):
        for group, names in (("attn", ATTN), ("mlp", ["mlp_layer1"])):
            key = lambda name, part: f"lllite_dit_blocks_{n}_{name}.{part}"
            have = [s for s in slots if key(names[0], "up.weight") in files[s]]
            if not have:
                continue
            p = f"lllite.blocks.{n}."
            for s in have:
                g = lambda name, part: files[s][key(name, part)]
                assert g(names[0], "down.weight").shape == (M, DIM) and g(names[0], "mid.weight").shape == (M, C + M)
                q = p + f"s{s}.{group}."
                cat = lambda f: np.concatenate([f(t) for t in names])
                e = {t: g(t, "depth_embed") for t in names}
                out[q + "down.weight"] = f16(cat(lambda t: g(t, "down.weight")))
                out[q + "down.bias"] = f32(cat(lambda t: g(t, "down.bias")))
                out[q + "mid.weight"] = f16(diag([g(t, "mid.weight")[:, C:] for t in names]))
                out[q + "film_a.weight"] = f16(cat(lambda t: g(t, "mid.weight")[:, :C]))
                out[q + "film_a.bias"] = f32(cat(lambda t: g(t, "mid.weight")[:, :C] @ e[t] + g(t, "mid.bias")))
                for name, rows, one in (("film_g", slice(0, M), 1.0), ("film_b", slice(M, 2 * M), 0.0)):
                    out[q + name + ".weight"] = f16(cat(lambda t: g(t, "cond_to_film.weight")[rows]))
                    out[q + name + ".bias"] = f32(cat(lambda t: g(t, "cond_to_film.weight")[rows] @ e[t] + g(t, "cond_to_film.bias")[rows] + one))
            up = {s: [files[s][key(t, "up.weight")] * (not zero) for t in names] for s in have}
            ub = {s: [files[s][key(t, "up.bias")] * (not zero) for t in names] for s in have}
            if len(have) == 2:  # what slot 1's `down` makes of slot 0's sum
                d = [files[1][key(t, "down.weight")] for t in names]
                out[p + f"s1.{group}.cross.weight"] = f16(diag([a @ b for a, b in zip(d, up[0])]))
                out[p + f"s1.{group}.cross.bias"] = f32(np.concatenate([a @ b for a, b in zip(d, ub[0])]))
            for i, name in enumerate(["q", "k", "v"] if group == "attn" else ["mlp"]):
                w = np.zeros((DIM, M * len(have) + 32), np.float32)  # [m of each slot, then each slot's strength for its bias]
                for j, s in enumerate(have):
                    w[:, j * M:(j + 1) * M] = up[s][i]
                    w[:, len(have) * M + j] = ub[s][i]
                out[p + f"up_{name}.weight"] = f16(w)
    return out


if __name__ == "__main__":
    a = argparse.ArgumentParser()
    a.add_argument("out"); a.add_argument("--inpaint"); a.add_argument("--pose"); a.add_argument("--zero", action="store_true")
    a = a.parse_args()
    files = [read(f)[0] if f else None for f in (a.inpaint, a.pose)]
    t = pack(files, a.zero)
    write(a.out, t, {"format": "nm-anima-lllite", "version": "1"})
    big = max(float(np.abs(v).max()) for v in t.values())
    print(len(t), "tensors", sum(v.nbytes for v in t.values()), "bytes, largest value", big)
    assert np.isfinite(big)

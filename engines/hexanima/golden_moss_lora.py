"""How much of a LoRA's product B x A is left in a MOSS pack (docs/HEXANIMA-V69.md §9), with numbers as small as lora_latest's: what mossconv writes as the
speed-up, and what lorafold makes of it with a LoRA of the user's, folded and alone. The tiles are read here as the NPU reads them, scale times number.
usage: golden_moss_lora.py DIR_WITH_MOSSCONV_AND_LORAFOLD PACKDIR   (the pack's blocks are changed)"""
import os, struct, subprocess, sys
import numpy as np
from safetensors.numpy import save_file

H, P = sys.argv[1:3]; rng = np.random.default_rng(7); TILE = 1152; failed = 0
MATS = [("q", 3072, 3072), ("k", 3072, 3072), ("v", 3072, 3072), ("o", 3072, 3072), ("ffn_up_gate", 3072, 16384), ("ffn_down", 8192, 3072)]
def run(*a):
    r = subprocess.run(a, capture_output=True, text=True, env={**os.environ, "MOSSCONV_ANY": "1"}); print(a[0].split("/")[-1], a[1], r.stdout.strip().splitlines()[-1:])
    if r.returncode: sys.exit(f"::error::{r.stdout[-400:]} {r.stderr[-400:]}")
def rnd(r, n, s): return (rng.standard_normal((r, n)) * s).astype(np.float32)
def untile(b, nb, kb):   # [nb][kb] records -> [nb * 32][kb * 32]
    b = np.frombuffer(b, np.uint8).reshape(nb, kb, TILE); s = b[:, :, :128].copy().view(np.float16)[:, :, ::2].astype(np.float32)   # [nb][kb][32]
    q = b[:, :, 128:].reshape(nb, kb, 16, 32, 2).astype(np.float32) - 128
    return (q * s[:, :, None, :, None]).transpose(0, 3, 1, 2, 4).reshape(nb * 32, kb * 32)
def halves(d):   # a block's B [N][128] and A [128][K] of the six matrices
    off = 0; B = {}; A = {}
    for n, K, N in MATS:
        nb, kb = N // 32, K // 32 + 4; w = np.frombuffer(d, np.uint8, nb * kb * TILE, off).reshape(nb, kb, TILE)[:, -4:]; off += nb * kb * TILE
        m = untile(w.tobytes(), nb, 4)
        if n == "ffn_up_gate": m = m.reshape(nb, 32, 128); m = np.concatenate((m[0::2], m[1::2])).reshape(N, 128)
        B[n] = m
    for n, K, _ in MATS: A[n] = untile(bytes(d[off:off + 4 * (K // 32) * TILE]), 4, K // 32); off += 4 * (K // 32) * TILE
    return A, B
def overlaid(d, path):
    d = bytearray(d); o = open(path, "rb").read(); n, = struct.unpack_from("<I", o); p = 4
    for _ in range(n): at, l = struct.unpack_from("<QI", o, p); d[at:at + l] = o[p + 12:p + 12 + l]; p += 12 + l
    return bytes(d)
def check(d, want, what, limit):
    global failed; A, B = halves(d); x = rng.standard_normal((64, 8192)).astype(np.float32); worst = 0
    for n, K, N in MATS:
        t = sum((x[:, :K] @ a.T) @ b.T for a, b in want[n]); worst = max(worst, np.linalg.norm((x[:, :K] @ A[n].T) @ B[n].T - t) / np.linalg.norm(t))
    print(f"golden moss lora: {what}: at most {100 * worst:.1f} % of the product is lost (limit {100 * limit:.0f})", flush=True)
    if not worst < limit: failed = 1; print(f"::error::golden moss lora: {what} loses {100 * worst:.1f} %")

S = 0.7; t = {}; u = {}; speed = [{}, {}]; user = {}
for i in range(2):
    for n, K, N in MATS:   # as lora_latest: A evenly up to 0.018 (down: 0.011), B 6.5e-5 at 0.7. Rank 100 of 128, so that 16 more fold into 128 without a loss of their own
        a, b = (rng.random((128, K)) * 2 - 1).astype(np.float32) * np.float32(.018 * (3072 / K) ** .5), rnd(N, 128, 6.5e-5 / S); a[100:] = 0; b[:, 100:] = 0; k = f"diffusion_model.layers.{i}.proj.{n}."
        t[k + "lora_down.weight"], t[k + "lora_up.weight"], t[k + "alpha"] = a, np.ascontiguousarray(b), np.array(128., np.float32); speed[i][n] = (a, b * S)
for n, K, N in MATS:
    a, b = rnd(16, K, .01), rnd(N, 16, 2e-4); k = f"diffusion_model.layers.0.proj.{n}."; user[n] = (a, b * .8); u[k + "lora_A.weight"], u[k + "lora_B.weight"] = a, b
save_file(t, P + "/speed.st"); save_file(u, P + "/user.st"); os.makedirs(P + "/ovl", exist_ok=True)
# The control: the two halves as they are, through HexAnima's own rounding, lose much more: with this the limits below mean something.
def q8(m):   # [N][K], a scale for each 32 of K
    m = m.astype(np.float16).astype(np.float32).reshape(m.shape[0], -1, 32); s = np.maximum(np.abs(m).max(2, keepdims=True) / 127, 6.2e-5).astype(np.float16).astype(np.float32)
    return (np.clip(np.rint(m / s), -127, 127) * s).reshape(m.shape[0], -1)
a, b = speed[0]["q"]; x = rnd(64, 3072, 1); w = x @ a.T @ b.T; lost = np.linalg.norm(x @ q8(a).T @ q8(b).T - w) / np.linalg.norm(w); print(f"unshifted: {100 * lost:.1f} %")
if lost < .1: sys.exit("::error::the numbers are not as small as the real ones")
run(H + "/mossconv", "lora", P, P + "/speed.st", "--strength", str(S))
block = open(P + "/dit/blk00.bin", "rb").read()
for i in range(2): check(open(P + f"/dit/blk0{i}.bin", "rb").read(), {n: [speed[i][n]] for n, _, _ in MATS}, f"the speed-up in block {i}", .05)
run(H + "/lorafold", "fold", P, P + "/user.st", "0.8", P + "/ovl"); check(overlaid(block, P + "/ovl/blk00.ovl"), {n: [speed[0][n], user[n]] for n, _, _ in MATS}, "speed-up and user's LoRA folded", .05)
for i in range(2, 42): os.symlink("blk00.bin", P + f"/dit/blk{i:02d}.bin")   # "replace" opens every block of a whole pack
run(H + "/lorafold", "replace", P, P + "/speed.st", str(S), P + "/ovl"); check(overlaid(block, P + "/ovl/blk00.ovl"), {n: [speed[0][n]] for n, _, _ in MATS}, "a speed-up of the user's own", .05)
sys.exit(failed)

"""Wan 2.2's tiny decoder (TAEHV taew2_2) for QNN, ONE latent frame at a time: z [1,48,h,w] + 9 states -> 4 picture frames + the 9 new
states. The decoder has 2D convolutions only; time enters through its 9 memory blocks, each of which also reads its own input of the frame
before. Here those inputs are tensors the caller keeps (zeros before the first frame), so a clip is decoded frame by frame with no overlap.
TAEHV: github.com/madebyollin/taehv (MIT), the weights taew2_2.safetensors.

usage: python export_vae_wan.py TAEHV_DIR TAEW2_2 H W OUT.onnx [LATENTS.f32]
  TAEHV_DIR holds taehv.py, the judge; H W are the latent's (832x480 px = 30 52); LATENTS: float32 [48,T,H,W], else seeded noise, T = 3.
Writes OUT.onnx, and next to it the frames for a run of the compiled graph: OUT.onnx.in/<t>.<name>.bin, OUT.onnx.ref/<t>.<name>.bin.
The first 3 pictures of a clip are the decoder's warm-up; the caller drops them, as TAEHV does.
"""
import os, sys
import numpy as np, torch, torch.nn as nn, torch.nn.functional as F
from safetensors.torch import load_file

taehv_dir, weights, H, W, out = sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4]), sys.argv[5]
sys.path.insert(0, taehv_dir)
from taehv import TAEHV  # noqa: E402
torch.set_grad_enabled(False)
sd = {k: v.float() for k, v in load_file(weights).items() if k.startswith("decoder.")}

def conv(name, k):
    w = sd[name + ".weight"]; b = sd.get(name + ".bias"); c = nn.Conv2d(w.shape[1], w.shape[0], k, padding=k // 2, bias=b is not None)
    c.weight.data = w; c.bias = None if b is None else nn.Parameter(b); return c

class Mem(nn.Module):
    def __init__(s, i): super().__init__(); s.a, s.b, s.c = (conv(f"decoder.{i}.conv.{j}", 3) for j in (0, 2, 4))
    def forward(s, x, past): return F.relu(s.c(F.relu(s.b(F.relu(s.a(torch.cat([x, past], 1)))))) + x)

class Dec(nn.Module):
    MEM = (3, 4, 5, 9, 10, 11, 15, 16, 17)
    def __init__(s):
        super().__init__(); s.first = conv("decoder.1", 3); s.mem = nn.ModuleList(Mem(i) for i in s.MEM)
        s.g7, s.g13, s.g19 = (conv(f"decoder.{i}.conv", 1) for i in (7, 13, 19)); s.c8, s.c14, s.c20, s.last = (conv(f"decoder.{i}", 3) for i in (8, 14, 20, 22))
    def forward(s, z, *st):
        st = list(st); up = lambda x: F.interpolate(x, scale_factor=2, mode="nearest")
        def three(x, k):                       # three memory blocks: each reads the frame before from its state and leaves this one there
            for m in range(k, k + 3): y = s.mem[m](x, st[m]); st[m] = x; x = y
            return x
        x = three(F.relu(s.first(torch.tanh(z / 3) * 3)), 0); x = three(s.c8(s.g7(up(x))), 3)
        pics = []
        for a in s.g13(up(x)).split(128, 1):
            for b in s.g19(up(three(s.c14(a), 6))).split(64, 1): pics.append(F.pixel_shuffle(s.last(F.relu(s.c20(b))), 2).clamp(0, 1))
        return (torch.cat(pics, 1), *st)

m = Dec().eval()
shapes = [(1, c, H * k, W * k) for c, k in ((256, 1), (128, 2), (64, 4)) for _ in range(3)]
if len(sys.argv) > 6: lat = torch.from_numpy(np.fromfile(sys.argv[6], np.float32)).reshape(48, -1, H, W)
else: lat = torch.randn(48, 3, H, W, generator=torch.Generator().manual_seed(0))
T = lat.shape[1]; ref = TAEHV(None, patch_size=2, latent_channels=48); ref.load_state_dict({**ref.state_dict(), **{k: v.float() for k, v in load_file(weights).items()}})
want = ref.eval().decode_video(lat.permute(1, 0, 2, 3)[None], parallel=True, show_progress_bar=False)[0]
names = ["z"] + [f"s{i}" for i in range(9)]; st = [torch.zeros(s) for s in shapes]; pics = []
for d in ("in", "ref"): os.makedirs(f"{out}.{d}", exist_ok=True)
for t in range(T):
    ins = [lat[:, t][None]] + st; o = m(*ins); st = list(o[1:]); pics += o[0].reshape(4, 3, H * 16, W * 16)
    for n, v in zip(names, ins): v.numpy().tofile(f"{out}.in/{t}.{n}.bin")
    o[0].numpy().tofile(f"{out}.ref/{t}.img.bin"); [v.numpy().tofile(f"{out}.ref/{t}.n{i}.bin") for i, v in enumerate(st)]
got = torch.stack(pics[3:]); err = ((got - want).norm() / want.norm()).item()
print(f"one frame at a time against TAEHV's own decode: {got.shape[0]} pictures, relative error {err:.3g}, largest state {max(float(v.abs().max()) for v in st):.1f}")
if got.shape != want.shape or err > 1e-4: sys.exit("the static decoder does not match TAEHV")
np.save(out + ".pics.npy", (got.permute(0, 2, 3, 1).numpy() * 255).round().astype(np.uint8))
torch.onnx.export(m, tuple([lat[:, 0][None]] + [torch.zeros(s) for s in shapes]), out, input_names=names, output_names=["img"] + [f"n{i}" for i in range(9)], opset_version=13, dynamo=False)
import onnx  # noqa: E402
mo = onnx.load(out); mo.ir_version = 9; onnx.save(mo, out); print("wrote", out, os.path.getsize(out), "bytes; states", sum(int(np.prod(s)) for s in shapes), "values")

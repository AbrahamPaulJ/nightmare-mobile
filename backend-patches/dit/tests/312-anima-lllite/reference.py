"""dit/312's numbers, straight from the two published files with torch, one net after the other as the published node chains them.
reference.py make FOLDER W H | reference.py check FOLDER BLOCK W H S0 S1 INPAINT POSE        (t.cpp runs in between)"""
import os, sys
import numpy as np, torch, torch.nn.functional as F
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from pack import read
mode, folder, *a = sys.argv[1:]
path = lambda n: os.path.join(folder, n + ".bin")


def features(w, x):
    w = {k[21:]: torch.from_numpy(v.copy()) for k, v in w.items() if k.startswith("lllite_conditioning1.")}
    conv = lambda n, x, **k: F.conv2d(x, w[n + ".weight"], w[n + ".bias"], **k)
    norm = lambda n, x: F.group_norm(x, 8, w[n + ".weight"], w[n + ".bias"])
    x = F.silu(norm("norm1", conv("conv1", x, stride=4))); x = F.silu(norm("norm2", conv("conv2", x, padding=1))); x = F.silu(norm("norm3", conv("conv3", x, stride=4)))
    i = 0
    while f"resblocks.{i}.conv1.weight" in w:
        r = f"resblocks.{i}."; y = conv(r + "conv1", F.silu(norm(r + "norm1", x)), padding=1); x = x + conv(r + "conv2", F.silu(norm(r + "norm2", y)), padding=1); i += 1
    if "aspp.proj.0.weight" in w:
        b = [F.silu(norm(f"aspp.branches.{i}.1", conv(f"aspp.branches.{i}.0", x, **({} if d == 1 else dict(padding=d, dilation=d))))) for i, d in enumerate((1, 2, 4, 8))]
        g = F.silu(norm("aspp.global_conv.1", conv("aspp.global_conv.0", x.mean((2, 3), keepdim=True)))).expand_as(x)
        x = F.silu(norm("aspp.proj.1", conv("aspp.proj.0", torch.cat(b + [g], 1))))
    x = conv("proj", x)[0].flatten(1).T
    return F.layer_norm(x, (64,), w["out_norm.weight"], w["out_norm.bias"])


def added(w, name, x, c, s):
    if name + ".up.weight" not in w or s == 0: return x
    g = lambda n: torch.from_numpy(w[f"{name}.{n}"].copy()); lin = lambda n, x: F.linear(x, g(n + ".weight"), g(n + ".bias"))
    c = c + g("depth_embed"); gamma, beta = lin("cond_to_film", c).chunk(2, -1); m = lin("mid", torch.cat([c, F.silu(lin("down", x))], -1))
    return x + s * lin("up", F.silu(m * (1 + gamma) + beta))


if mode == "make":
    W, H = map(int, a); r = np.random.default_rng(1); y, x = np.mgrid[0:H, 0:W] / 64
    p = np.stack([np.sin(x * (i + 1) + y) * .8 for i in range(7)]).astype("f4"); p[6] = np.where(p[5] > .3, 1, -1); p.tofile(path("picture"))
    r.standard_normal((W // 16 * (H // 16), 2048)).astype("f4").tofile(path("x"))
else:
    n, W, H = map(int, a[:3]); s = list(map(float, a[3:5])); files = [read(f)[0] for f in a[5:7]]; ok = True
    load = lambda f, *sh: torch.from_numpy(np.fromfile(path(f), "f4").reshape(sh)); T = W // 16 * (H // 16); pic = load("picture", 7, H, W); x = load("x", T, 2048)
    def line(name, got, want, base=None):
        global ok; e = float((got - want).norm() / (want if base is None else want - base).norm()); good = e < .01; ok &= good; print(f"{name:9s} error {e:.6f} {'OK' if good else 'WRONG'}")
    c = [None, None]
    for i in (0, 1):
        if s[i]: c[i] = features(files[i], pic[None, 3:] if i == 0 else pic[None, :3]); line(f"c{i}", load(f"c{i}", T, 64), c[i])
    for f, name in (("q", "self_attn_q_proj"), ("k", "self_attn_k_proj"), ("v", "self_attn_v_proj"), ("mlp", "mlp_layer1")):
        want = x
        for i in (0, 1): want = added(files[i], f"lllite_dit_blocks_{n}_{name}", want, c[i], s[i])
        if torch.equal(want, x): good = torch.equal(load(f, T, 2048), x); ok &= good; print(f, "untouched", "OK" if good else "WRONG")
        else: line(f, load(f, T, 2048), want, x)
    # the control: the nets the other way round must be told apart
    if all(s):
        want = x
        for i in (1, 0): want = added(files[i], f"lllite_dit_blocks_{n}_self_attn_q_proj", want, c[i], s[i])
        e = float((load("q", T, 2048) - want).norm() / (want - x).norm()); ok &= e > .02; print(f"control, the other order: {e:.4f} {'told apart' if e > .02 else 'NOT TOLD APART'}")
    sys.exit(not ok)

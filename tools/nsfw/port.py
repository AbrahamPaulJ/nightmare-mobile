"""OpenNSFW2 (bhky/opennsfw2, MIT; Yahoo open_nsfw, BSD-2) rebuilt in PyTorch from its Keras weights, exported to ONNX.

Input: [1, 3, 224, 224] float32, BGR, minus the VGG mean (104, 117, 123), the YAHOO preprocessing's output in NCHW.
Output: [1, 2] softmax, index 1 = NSFW.
"""
import sys

import h5py
import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F


class BN(nn.BatchNorm2d):
    def __init__(self, c):
        super().__init__(c, eps=1e-5)


def same_pad(x, k, s):
    """TensorFlow 'same': total pad = max((ceil(n/s)-1)*s + k - n, 0), the extra pixel at the END."""
    h, w = x.shape[-2:]
    ph = max((-(-h // s) - 1) * s + k - h, 0)
    pw = max((-(-w // s) - 1) * s + k - w, 0)
    return F.pad(x, (pw // 2, pw - pw // 2, ph // 2, ph - ph // 2))


class Conv(nn.Module):
    def __init__(self, cin, cout, k, s):
        super().__init__()
        self.k, self.s = k, s
        self.conv = nn.Conv2d(cin, cout, k, s, bias=True)

    def forward(self, x):
        return self.conv(same_pad(x, self.k, self.s))


class Block(nn.Module):
    def __init__(self, cin, f, stride, proj):
        super().__init__()
        f1, f2, f3 = f
        self.a = Conv(cin, f1, 1, stride); self.bna = BN(f1)
        self.b = Conv(f1, f2, 3, 1); self.bnb = BN(f2)
        self.c = Conv(f2, f3, 1, 1); self.bnc = BN(f3)
        self.proj = Conv(cin, f3, 1, stride) if proj else None
        self.bnp = BN(f3) if proj else None

    def forward(self, x):
        y = F.relu(self.bna(self.a(x)))
        y = F.relu(self.bnb(self.b(y)))
        y = self.bnc(self.c(y))
        sc = self.bnp(self.proj(x)) if self.proj is not None else x
        return F.relu(y + sc)


STAGES = [((32, 32, 128), 1, 3), ((64, 64, 256), 2, 4), ((128, 128, 512), 2, 6), ((256, 256, 1024), 2, 3)]


class OpenNsfw(nn.Module):
    def __init__(self):
        super().__init__()
        self.conv1 = nn.Conv2d(3, 64, 7, 2, bias=True)
        self.bn1 = BN(64)
        blocks, cin = [], 64
        for f, stride, n in STAGES:
            for b in range(n):
                blocks.append(Block(cin, f, stride if b == 0 else 1, b == 0))
                cin = f[2]
        self.blocks = nn.ModuleList(blocks)
        self.fc = nn.Linear(1024, 2)

    def forward(self, x):
        x = F.pad(x, (3, 3, 3, 3))
        x = F.relu(self.bn1(self.conv1(x)))
        # MaxPooling2D(3, 2, 'same'): pad with -inf, the extra at the end.
        h, w = x.shape[-2:]
        ph = max((-(-h // 2) - 1) * 2 + 3 - h, 0)
        pw = max((-(-w // 2) - 1) * 2 + 3 - w, 0)
        x = F.pad(x, (pw // 2, pw - pw // 2, ph // 2, ph - ph // 2), value=float("-inf"))
        x = F.max_pool2d(x, 3, 2)
        for b in self.blocks:
            x = b(x)
        x = x.mean(dim=(2, 3))
        return F.softmax(self.fc(x), dim=1)


def load(m, path):
    f = h5py.File(path, "r")

    def g(layer, var):
        return torch.from_numpy(np.array(f[f"{layer}/{layer}/{var}:0"]))

    def conv(mod, layer):
        k = g(layer, "kernel")  # HWIO
        mod.weight.data = k.permute(3, 2, 0, 1).contiguous()
        mod.bias.data = g(layer, "bias")

    def bn(mod, layer):
        mod.weight.data = g(layer, "gamma"); mod.bias.data = g(layer, "beta")
        mod.running_mean.data = g(layer, "moving_mean"); mod.running_var.data = g(layer, "moving_variance")

    conv(m.conv1, "conv_1"); bn(m.bn1, "bn_1")
    i = 0
    for stage, (f_, stride, n) in enumerate(STAGES):
        for blk in range(n):
            b = m.blocks[i]; i += 1
            base = f"stage{stage}_block{blk}"
            conv(b.a.conv, f"conv_{base}_branch2a"); bn(b.bna, f"bn_{base}_branch2a")
            conv(b.b.conv, f"conv_{base}_branch2b"); bn(b.bnb, f"bn_{base}_branch2b")
            conv(b.c.conv, f"conv_{base}_branch2c"); bn(b.bnc, f"bn_{base}_branch2c")
            if b.proj is not None:
                conv(b.proj.conv, f"conv_{base}_proj_shortcut"); bn(b.bnp, f"bn_{base}_proj_shortcut")
    m.fc.weight.data = g("fc_nsfw", "kernel").t().contiguous()
    m.fc.bias.data = g("fc_nsfw", "bias")


if __name__ == "__main__":
    m = OpenNsfw().eval()
    load(m, sys.argv[1])
    x = torch.zeros(1, 3, 224, 224)
    torch.onnx.export(m, x, sys.argv[2], input_names=["input"], output_names=["probs"], opset_version=17,
                      dynamo=False)
    print("exported", sys.argv[2])

# How the phone's NPU rounds a matrix product, for ref.py (Lumina 2) and yardstick.py (Z-Image).
import torch
F = torch.nn.functional
def f16(x): return x.half().float()
# the INT8 matrix unit as dit/115 uses it: a scale for every token, and for every weight row, over each 2048 inputs; Q8_0 is turned by a 32-wide Hadamard matrix first
def i8(x, w=2048): return torch.cat([(g / s).round().clamp(-127, 127) * s for g in x.split(w, -1) for s in [g.abs().amax(-1, keepdim=True).clamp_min(1e-30) / 127]], -1)
def block(w, bits):  # Q8_0 and Q4_0: a scale for 32 weights
    b = w.reshape(w.shape[0], -1, 32)
    if bits == 8: s = b.abs().amax(-1, keepdim=True).clamp_min(1e-30) / 127; return ((b / s).round() * s).reshape(w.shape)
    m = b.gather(-1, b.abs().argmax(-1, keepdim=True)); s = m / -8; s = torch.where(s == 0, torch.ones_like(s), s); return ((b / s + 8.5).floor().clamp(0, 15).sub(8) * s).reshape(w.shape)
H = torch.ones(1, 1)
for _ in range(5): H = torch.cat([torch.cat([H, H], 1), torch.cat([H, -H], 1)], 0)
H = H * torch.tensor([(-1.) ** sum((n >> i) & (n >> (i + 1)) & 1 for i in range(4)) for n in range(32)])[:, None] / 32 ** .5  # the signs of Rudin and Shapiro
def turn(x): return (x.reshape(*x.shape[:-1], -1, 32) @ H).reshape(x.shape) if x.shape[-1] % 32 == 0 else x
def switchable(model, scale=lambda n: 1., token=lambda n: False):  # every linear layer can be rounded or not, from pass to pass: use[name] = (bits, turned, 'wx')
    L = {n: l for n, l in model.named_modules() if isinstance(l, torch.nn.Linear)}; use = {}
    def make(n, l):
        s, by, even = scale(n), token(n), l.weight.shape[1] % 32 == 0
        def f(x):
            k = use.get(n); w = l.weight.float(); b = None if l.bias is None else l.bias.float(); x = x.float()
            if k is None: return F.linear(x, w, b)
            bits, turned, which = k; x = x / x.pow(2).mean(-1, keepdim=True).add(1e-20).sqrt() if by else x * s
            if bits == 16: y = f16(F.linear(f16(x), f16(w)))
            else:
                turned = turned and even
                if 'w' in which: w = block(w, bits) if even else w; w = i8(turn(w) if turned else w)
                elif turned: w = turn(w)
                x = turn(x) if turned else x; y = F.linear(i8(x) if 'x' in which else x, w)
            y = y if by else y / s; return y if b is None else y + b
        return f
    for n, l in L.items(): l.forward = make(n, l)
    return L, use
TABLE = {'16 bit': (16, False, ''), 'Q8_0': (8, True, 'wx'), 'Q4_0': (4, False, 'wx'), 'Q4_0, turned': (4, True, 'wx')}

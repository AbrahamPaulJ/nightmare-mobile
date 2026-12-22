"""Which side is off? One Wan 2.2 5B step in float32, straight from the GGUF, against the runner's answer and the engine's.
The two are only ever compared with each other (dit/230's check), and the engine is not exact either: ggml's CPU rounds every
activation to int8 before it multiplies a Q4_0 weight. So this computes the step a third way, one block at a time.
  wan_truth.py DIT.gguf WORK W H T TIMESTEP [first=F] [blocks=N] [q8] [act8]
WORK holds what the check leaves: in.f32 ctx.f32 out.f32 (runner) ref.f32 (engine). W H T: the latent's size. MIT License.
  q8    also with the weights the pack really holds (ConvRot int8, wanconv's rule)
  act8  also with the activations rounded as ggml rounds them (32 values share one scale)"""
import sys, time
import numpy as np, torch
from gguf import GGUFReader
from gguf.quants import dequantize

path, work, W, H, T, ts = sys.argv[1], sys.argv[2], *map(int, sys.argv[3:6]), float(sys.argv[6])
opt = dict((a.split('=') + ['1'])[:2] for a in sys.argv[7:]); first = float(opt['first']) if 'first' in opt else None
C, HD = 48, 128; torch.set_grad_enabled(False)
R = {t.name: t for t in GGUFReader(path).tensors}
pre = next(n for n in R if n.endswith('blocks.0.modulation'))[:-len('blocks.0.modulation')]
def w(n): t = R[pre + n]; return torch.from_numpy(np.ascontiguousarray(dequantize(t.data, t.tensor_type)).astype(np.float32)).reshape([int(k) for k in t.shape[::-1]])
D = w('patch_embedding.bias').numel(); HN = D // HD; L = sum(n.endswith('.modulation') and 'blocks.' in n for n in R); L = min(L, int(opt.get('blocks', L)))
h4 = torch.tensor([[1, 1, 1, -1], [1, 1, -1, 1], [1, -1, 1, 1], [-1, 1, 1, 1]], dtype=torch.float32)
Hn = torch.kron(torch.kron(h4, h4), torch.kron(h4, h4)) / 16; assert torch.allclose(Hn @ Hn.T, torch.eye(256))
def q8(m):
    r = (m.reshape(m.shape[0], -1, 256) @ Hn).reshape(m.shape); s = (r.abs().amax(1, keepdim=True) / 127).clamp(min=6.2e-5).half().float()
    return ((r / s).round().clamp(-127, 127) * s).reshape(m.shape[0], -1, 256).matmul(Hn.T).reshape(m.shape)
def act8(x): b = x.reshape(*x.shape[:-1], -1, 32); s = b.abs().amax(-1, keepdim=True) / 127; return ((b / s.clamp(min=1e-30)).round() * s).reshape(x.shape)

hh, ww = H // 2, W // 2; n = T * hh * ww; sp = hh * ww if first is not None and T > 1 else 0
load = lambda f: torch.from_numpy(np.fromfile(f'{work}/{f}.f32', np.float32))
z = load('in').reshape(C, T, H, W); ctx = load('ctx').reshape(-1, w('text_embedding.0.weight').shape[1])
gelu = lambda x: torch.nn.functional.gelu(x, approximate='tanh'); silu = torch.nn.functional.silu
def ln(x, m=None, b=None): x = torch.nn.functional.layer_norm(x, (D,), eps=1e-6); return x if m is None else x * m + b
g = torch.stack(torch.meshgrid(torch.arange(T), torch.arange(hh), torch.arange(ww), indexing='ij'), -1).reshape(-1, 3).double()
ang = torch.cat([g[:, a:a + 1] * 10000.0 ** (-torch.arange(0, d, 2).double() / d) for a, d in enumerate((44, 42, 42))], 1); cs, sn = ang.cos().float(), ang.sin().float()
which = (torch.arange(n) >= sp).long() if sp else torch.zeros(n, dtype=torch.long)          # row -> its timestep
steps = [first, ts] if sp else [ts if first is None else first]

def run(weights=lambda m: m, acts=lambda x: x, watch=None):
    def lin(name, x, q=False):
        m = w(name + '.weight'); m = weights(m) if q else m
        return (acts(x) if q else x) @ m.T + w(name + '.bias')
    p = z.reshape(C, T, hh, 2, ww, 2).permute(1, 2, 4, 0, 3, 5).reshape(n, C * 4); x = p @ w('patch_embedding.weight').reshape(D, -1).T + w('patch_embedding.bias')
    a = torch.tensor(steps, dtype=torch.float64)[:, None] * 10000.0 ** (-torch.arange(128).double() / 128)
    e = lin('time_embedding.2', silu(lin('time_embedding.0', torch.cat([a.cos(), a.sin()], 1).float()))); e0 = lin('time_projection.1', silu(e)).reshape(-1, 6, D)
    c = lin('text_embedding.2', gelu(lin('text_embedding.0', ctx)))
    def rms(v, g): return v * (v.square().mean(1, keepdim=True) + 1e-6).rsqrt() * g
    def rot(v): r, i = v[..., 0::2], v[..., 1::2]; k, s = cs[:, None], sn[:, None]; return torch.stack([r * k - i * s, r * s + i * k], -1).reshape(v.shape)
    def attn(p, x, y, pos):
        q = rms(lin(p + 'q', x, True), w(p + 'norm_q.weight')).reshape(-1, HN, HD); k = rms(lin(p + 'k', y, True), w(p + 'norm_k.weight')).reshape(-1, HN, HD)
        if pos: q, k = rot(q), rot(k)
        v = lin(p + 'v', y, True).reshape(-1, HN, HD); o = torch.nn.functional.scaled_dot_product_attention(q.transpose(0, 1), k.transpose(0, 1), v.transpose(0, 1))
        return lin(p + 'o', o.transpose(0, 1).reshape(-1, D), True)
    for i in range(L):
        b = f'blocks.{i}.'; m = (w(b + 'modulation').reshape(1, 6, D) + e0)[which]
        x = x + attn(b + 'self_attn.', *[ln(x, 1 + m[:, 1], m[:, 0])] * 2, True) * m[:, 2]
        x = x + attn(b + 'cross_attn.', ln(x, w(b + 'norm3.weight'), w(b + 'norm3.bias')), c, False)
        x = x + lin(b + 'ffn.2', gelu(lin(b + 'ffn.0', ln(x, 1 + m[:, 4], m[:, 3]), True)), True) * m[:, 5]
        if watch is not None: watch.append(x)
    m = (w('head.modulation').reshape(1, 2, D) + e[:, None])[which]; x = lin('head.head', ln(x, 1 + m[:, 1], m[:, 0]))
    return x.reshape(T, hh, ww, 2, 2, C).permute(5, 0, 1, 3, 2, 4).reshape(z.shape)

def say(label, a, b):
    d, r = (a - b).double().square(), b.double().square(); per = (d.sum((0, 2, 3)) / r.sum((0, 2, 3))).sqrt()
    share = d.sum((0, 2, 3)) / d.sum().clamp(min=1e-30); print(f'{label:34s} {(d.sum() / r.sum()).sqrt():.4f}  frames ' + ' '.join(f'{v:.4f}({s:.0%})' for v, s in zip(per, share)), flush=True)
t0 = time.time(); keep = [] if 'q8' in opt or 'act8' in opt else None; F = run(watch=keep); print(f'float32, {L} blocks, {n} rows, timesteps {steps}: {time.time() - t0:.0f} s; rms a frame ' + ' '.join(f'{v:.3f}' for v in F.square().mean((0, 2, 3)).sqrt()))
got = {}
for f, l in (('out', 'runner'), ('ref', 'engine')):
    try: got[l] = load(f).reshape(z.shape); say(f'{l} against float', got[l], F)
    except FileNotFoundError: print(f'no {f}.f32')
if len(got) == 2: say('runner against engine (the check)', got['runner'], got['engine'])
for name, kw in (('q8', dict(weights=q8)), ('act8', dict(acts=act8))):
    if name not in opt: continue
    seen = []; G = run(watch=seen, **kw); say(f'float with {name} against float', G, F)
    if L > 1: print(f'  {name}, error of x after a block, start frame / the others: ' + ' '.join(f'{i}:{(a[:sp] - b[:sp]).norm() / b[:sp].norm() if sp else 0:.3f}/{(a[sp:] - b[sp:]).norm() / b[sp:].norm():.3f}' for i, (a, b) in enumerate(zip(seen, keep)) if i % 5 == 4 or i < 2))
    for l, v in got.items(): say(f'{l} against float with {name}', v, G)

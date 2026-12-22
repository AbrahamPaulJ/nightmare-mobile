"""Which side is off? One Wan 2.2 5B step in float32, straight from the GGUF, against the runner's answer and the engine's.
The two are only ever compared with each other (dit/230's check), and the engine is not exact either: ggml's CPU rounds every
activation to int8 before it multiplies a Q4_0 weight. So this computes the step a third way, one block at a time.
  wan_truth.py DIT.gguf WORK W H T TIMESTEP [first=F] [blocks=N] [q8] [act8]
Several WORKs, with commas between them, share one read of the weights; WORK@F gives one its own first=F.
WORK holds what the check leaves: in.f32 ctx.f32 out.f32 (runner) ref.f32 (engine). W H T: the latent's size. MIT License.
  q8    also with the weights the pack really holds (ConvRot int8, wanconv's rule)
  act8  also with the activations rounded as ggml rounds them (32 values share one scale)
DIT.gguf may be an https address, or adb:SERIAL:/path on a phone ($ADB: the adb program; it is only read): then only the header is stored (in WORK) and each weight is fetched when it is needed."""
import os, subprocess, sys, time, urllib.request
import numpy as np, torch
from gguf import GGUFReader
from gguf.quants import dequantize

path, works, W, H, T, ts = sys.argv[1], sys.argv[2].split(','), *map(int, sys.argv[3:6]), float(sys.argv[6])
opt = dict((a.split('=') + ['1'])[:2] for a in sys.argv[7:]); first = float(opt['first']) if 'first' in opt else None
C, HD = 48, 128; torch.set_grad_enabled(False)
url = path if path.startswith(('https://', 'adb:')) else None
def fetch(a, n):
    if url.startswith('adb:'):
        dev, f = url[4:].rsplit(':', 1); sh = lambda *c: subprocess.run([os.environ.get('ADB', 'adb'), '-s', dev, *c], capture_output=True, check=True).stdout
        b = sh('exec-out', f'dd if={f} bs=1048576 iflag=skip_bytes,count_bytes skip={a} count={n} 2>/dev/null')
        if len(b) != n: raise SystemExit(f'the phone sent {len(b)} of {n} bytes at {a}')
        return b, int(sh('shell', f'stat -L -c %s {f}')) if a == 0 else 0
    for k in range(5):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={'Range': f'bytes={a}-{a + n - 1}'}), timeout=60) as f: b = f.read(); size = int(f.headers['Content-Range'].split('/')[1])
            if len(b) == n: return b, size
        except OSError as e: err = e
        time.sleep(2 + 3 * k)
    raise SystemExit(f'cannot fetch {n} bytes at {a}: {err}')
if url:                                                                         # a sparse file of the full size, only its header real
    head, size = fetch(0, 2 << 20); path = works[0].split('@')[0] + '/header.gguf'; open(path, 'wb').close()
    if os.name == 'nt': subprocess.run(['fsutil', 'sparse', 'setflag', os.path.normpath(path)], check=True, stdout=subprocess.DEVNULL)
    with open(path, 'r+b') as f: f.write(head); f.seek(size - 1); f.write(b'\0')
R = {t.name: t for t in GGUFReader(path).tensors}
pre = next(n for n in R if n.endswith('blocks.0.modulation'))[:-len('blocks.0.modulation')]
held = {}                                                                        # fetched and still wanted by another pass (emptied after every block)
def raw(t):
    if not url: return t.data
    if t.name not in held: held[t.name] = np.frombuffer(fetch(int(t.data_offset), int(t.n_bytes))[0], t.data.dtype).reshape(t.data.shape)
    return held[t.name]
def w(n): t = R[pre + n]; return torch.from_numpy(np.ascontiguousarray(dequantize(raw(t), t.tensor_type)).astype(np.float32)).reshape([int(k) for k in t.shape[::-1]])
D = w('patch_embedding.bias').numel(); HN = D // HD; L = sum(n.endswith('.modulation') and 'blocks.' in n for n in R); L = min(L, int(opt.get('blocks', L)))
h4 = torch.tensor([[1, 1, 1, -1], [1, 1, -1, 1], [1, -1, 1, 1], [-1, 1, 1, 1]], dtype=torch.float32)
Hn = torch.kron(torch.kron(h4, h4), torch.kron(h4, h4)) / 16; assert torch.allclose(Hn @ Hn.T, torch.eye(256))
def q8(m):
    r = (m.reshape(m.shape[0], -1, 256) @ Hn).reshape(m.shape); s = (r.abs().amax(1, keepdim=True) / 127).clamp(min=6.2e-5).half().float()
    return ((r / s).round().clamp(-127, 127) * s).reshape(m.shape[0], -1, 256).matmul(Hn.T).reshape(m.shape)
def act8(x): b = x.reshape(*x.shape[:-1], -1, 32); s = b.abs().amax(-1, keepdim=True) / 127; return ((b / s.clamp(min=1e-30)).round() * s).reshape(x.shape)

hh, ww = H // 2, W // 2; n = T * hh * ww
gelu = lambda x: torch.nn.functional.gelu(x, approximate='tanh'); silu = torch.nn.functional.silu
def ln(x, m=None, b=None): x = torch.nn.functional.layer_norm(x, (D,), eps=1e-6); return x if m is None else x * m + b
g = torch.stack(torch.meshgrid(torch.arange(T), torch.arange(hh), torch.arange(ww), indexing='ij'), -1).reshape(-1, 3).double()
ang = torch.cat([g[:, a:a + 1] * 10000.0 ** (-torch.arange(0, d, 2).double() / d) for a, d in enumerate((44, 42, 42))], 1); cs, sn = ang.cos().float(), ang.sin().float()

class Case:
    def __init__(s, arg):
        s.dir, _, f = arg.partition('@'); s.first = float(f) if f else first; s.sp = hh * ww if s.first is not None and T > 1 else 0
        s.z = s.load('in').reshape(C, T, H, W); s.ctx = s.load('ctx').reshape(-1, w('text_embedding.0.weight').shape[1])
        s.which = (torch.arange(n) >= s.sp).long() if s.sp else torch.zeros(n, dtype=torch.long)      # row -> its timestep
        s.steps = [s.first, ts] if s.sp else [ts if s.first is None else s.first]
    def load(s, f): return torch.from_numpy(np.fromfile(f'{s.dir}/{f}.f32', np.float32))

def run(k, weights=lambda m: m, acts=lambda x: x):                                # yields x after every block, then the answer
    def lin(name, x, q=False):
        m = w(name + '.weight'); m = weights(m) if q else m
        return (acts(x) if q else x) @ m.T + w(name + '.bias')
    p = k.z.reshape(C, T, hh, 2, ww, 2).permute(1, 2, 4, 0, 3, 5).reshape(n, C * 4); x = p @ w('patch_embedding.weight').reshape(D, -1).T + w('patch_embedding.bias')
    a = torch.tensor(k.steps, dtype=torch.float64)[:, None] * 10000.0 ** (-torch.arange(128).double() / 128)
    e = lin('time_embedding.2', silu(lin('time_embedding.0', torch.cat([a.cos(), a.sin()], 1).float()))); e0 = lin('time_projection.1', silu(e)).reshape(-1, 6, D)
    c = lin('text_embedding.2', gelu(lin('text_embedding.0', k.ctx)))
    def rms(v, g): return v * (v.square().mean(1, keepdim=True) + 1e-6).rsqrt() * g
    def rot(v): r, i = v[..., 0::2], v[..., 1::2]; a, b = cs[:, None], sn[:, None]; return torch.stack([r * a - i * b, r * b + i * a], -1).reshape(v.shape)
    def attn(p, x, y, pos):
        q = rms(lin(p + 'q', x, True), w(p + 'norm_q.weight')).reshape(-1, HN, HD); k = rms(lin(p + 'k', y, True), w(p + 'norm_k.weight')).reshape(-1, HN, HD)
        if pos: q, k = rot(q), rot(k)
        v = lin(p + 'v', y, True).reshape(-1, HN, HD); o = torch.nn.functional.scaled_dot_product_attention(q.transpose(0, 1), k.transpose(0, 1), v.transpose(0, 1))
        return lin(p + 'o', o.transpose(0, 1).reshape(-1, D), True)
    for i in range(L):
        b = f'blocks.{i}.'; m = (w(b + 'modulation').reshape(1, 6, D) + e0)[k.which]
        x = x + attn(b + 'self_attn.', *[ln(x, 1 + m[:, 1], m[:, 0])] * 2, True) * m[:, 2]
        x = x + attn(b + 'cross_attn.', ln(x, w(b + 'norm3.weight'), w(b + 'norm3.bias')), c, False)
        x = x + lin(b + 'ffn.2', gelu(lin(b + 'ffn.0', ln(x, 1 + m[:, 4], m[:, 3]), True)), True) * m[:, 5]
        yield x
    m = (w('head.modulation').reshape(1, 2, D) + e[:, None])[k.which]; x = lin('head.head', ln(x, 1 + m[:, 1], m[:, 0]))
    yield x.reshape(T, hh, ww, 2, 2, C).permute(5, 0, 1, 3, 2, 4).reshape(k.z.shape)

def say(label, a, b):
    d, r = (a - b).double().square(), b.double().square(); per = (d.sum((0, 2, 3)) / r.sum((0, 2, 3))).sqrt()
    share = d.sum((0, 2, 3)) / d.sum().clamp(min=1e-30); print(f'{label:34s} {(d.sum() / r.sum()).sqrt():.4f}  frames ' + ' '.join(f'{v:.4f}({s:.0%})' for v, s in zip(per, share)), flush=True)
t0 = time.time(); ways = [('float', {})] + [(k, v) for k, v in (('q8', dict(weights=q8)), ('act8', dict(acts=act8))) if k in opt]
cases = [Case(a) for a in works]; passes = [[run(k, **kw) for _, kw in ways] for k in cases]; drift = [[[] for _ in ways] for _ in cases]; answer = [[None] * len(ways) for _ in cases]
for i in range(L + 1):
    for ci, k in enumerate(cases):
        xs = [next(p) for p in passes[ci]]
        if i == L: answer[ci] = xs
        elif i % 5 == 4 or i < 2:
            for j in range(1, len(xs)): a, b = xs[j], xs[0]; drift[ci][j].append(f'{i}:{(a[:k.sp] - b[:k.sp]).norm() / b[:k.sp].norm() if k.sp else 0:.3f}/{(a[k.sp:] - b[k.sp:]).norm() / b[k.sp:].norm():.3f}')
    held.clear()
    if url: print(f'\r{i}/{L} {time.time() - t0:.0f} s', end='', file=sys.stderr, flush=True)
for ci, k in enumerate(cases):
    F = answer[ci][0]; print(f'{k.dir}: float32, {L} blocks, {n} rows, timesteps {k.steps}: {time.time() - t0:.0f} s; rms a frame ' + ' '.join(f'{v:.3f}' for v in F.square().mean((0, 2, 3)).sqrt()))
    got = {}
    for f, l in (('out', 'runner'), ('ref', 'engine')):
        try: got[l] = k.load(f).reshape(k.z.shape); say(f'{l} against float', got[l], F)
        except FileNotFoundError: print(f'no {f}.f32')
    if len(got) == 2: say('runner against engine (the check)', got['runner'], got['engine'])
    for j in range(1, len(ways)):
        name = ways[j][0]; say(f'float with {name} against float', answer[ci][j], F)
        if drift[ci][j]: print(f'  {name}, error of x after a block, start frame / the others: ' + ' '.join(drift[ci][j]))
        for l, v in got.items(): say(f'{l} against float with {name}', v, answer[ci][j])

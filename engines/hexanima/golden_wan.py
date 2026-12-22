"""wanconv against numpy: a two-block Wan of width 768 with random weights is written as a GGUF, converted, and every byte range
of the pack is compared with the packing the simulator cases use (wan-sim/mkcase.py), which the kernels are checked with.
  golden_wan.py HEXANIMA WANCONV WORKDIR [WANRUN]     with WANRUN (built on wan-fake/) the whole model is run and compared too"""
import os, struct, subprocess, sys
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)) + '/wan-sim')
import mkcase as mk

hx, exe, W = sys.argv[1:4]; os.makedirs(W, exist_ok=True)
D, F, L, X, C = 768, 1792, 2, 512, 48; H = D // 128
g = np.random.default_rng(3); T = {}                       # name -> (ne, type, bytes, the floats it stands for)
Hn = np.load(hx + '/h3/H256.npy').astype(np.float32) / 16


def f32(n, *shape, one=0.0): a = (g.standard_normal(shape) * 0.3 + one).astype(np.float32); T[n] = (shape[::-1], 0, a.tobytes(), a)
def f16(n, *shape): a = (g.standard_normal(shape) * 0.1).astype(np.float16); T[n] = (shape[::-1], 1, a.tobytes(), a.astype(np.float32))
def q4(n, N, K, one):                                       # Q4_0 (or Q4_1): blocks of 32, scale (and min), then nibbles
    d = (g.random((N, K // 32)) * 0.02 + 0.004).astype(np.float16); m = (-g.random((N, K // 32)) * 0.2).astype(np.float16)
    q = g.integers(0, 16, (N, K // 32, 32)).astype(np.uint8); nib = (q[..., :16] | q[..., 16:] << 4)
    head = np.stack([d, m], -1) if one else d[..., None]
    b = np.concatenate([head.view(np.uint8).reshape(N, K // 32, -1), nib], -1).tobytes()
    df = d.astype(np.float32)[..., None]; a = q * df + m.astype(np.float32)[..., None] if one else (q.astype(np.float32) - 8) * df
    T[n] = ((K, N), 3 if one else 2, b, a.reshape(N, K).astype(np.float32))


for n, i, o in (('text_embedding.0', X, D), ('text_embedding.2', D, D), ('time_embedding.0', 256, D), ('time_embedding.2', D, D), ('time_projection.1', D, 6 * D), ('head.head', D, 4 * C)):
    f16(n + '.weight', o, i); f32(n + '.bias', o)
f32('patch_embedding.weight', D, C, 1, 2, 2); f32('patch_embedding.bias', D); f32('head.modulation', 1, 2, D)
for i in range(L):
    p = f'blocks.{i}.'
    for a in ('self_attn.', 'cross_attn.'):
        for m in 'qkvo': q4(p + a + m + '.weight', D, D, False); f32(p + a + m + '.bias', D)
        f32(p + a + 'norm_q.weight', D, one=2.5); f32(p + a + 'norm_k.weight', D, one=2.5)   # sharp attention: a flat one hides positions and text
    q4(p + 'ffn.0.weight', F, D, False); f32(p + 'ffn.0.bias', F); q4(p + 'ffn.2.weight', D, F, True); f32(p + 'ffn.2.bias', D)
    f32(p + 'modulation', 1, 6, D); f32(p + 'norm3.weight', D); f32(p + 'norm3.bias', D)

s = lambda t: struct.pack('<Q', len(t)) + t.encode()
head = b'GGUF' + struct.pack('<IQQ', 3, len(T), 1) + s('general.architecture') + struct.pack('<I', 8) + s('wan'); data = b''
for n, (ne, t, b, _) in T.items():
    head += s(n) + struct.pack('<I', len(ne)) + b''.join(struct.pack('<Q', k) for k in ne) + struct.pack('<IQ', t, len(data)); data = mk.pad(data + b, 32)
open(W + '/wan.gguf', 'wb').write(mk.pad(head, 32) + data)
subprocess.run([exe, W + '/wan.gguf', W + '/pack'], check=True)

bad = 0; v = lambda n: T[n][3].reshape(-1)
def same(label, got, want):
    global bad
    ok = got == want; bad += not ok
    if not ok or label.endswith('glue'): print(f'golden wan {label}: {"ok" if ok else "DIFFERS"}')
def matrix(label, got, w):                                  # the rotation's float32 sums differ in the last bit: a tie may round the other way
    global bad
    want = np.frombuffer(mk.pack(w, Hn)[0], np.uint8); got = np.frombuffer(got, np.uint8); P = 128 + w.shape[1] * 32
    a, b = got.reshape(-1, P), want.reshape(-1, P); ds = np.abs(a[:, :128].copy().view(np.uint16).astype(int) - b[:, :128].copy().view(np.uint16)).max(); dq = np.abs(a[:, 128:].astype(int) - b[:, 128:])
    ok = ds <= 1 and dq.max() <= 1 and (dq > 0).mean() < 1e-3; bad += not ok
    if not ok: print(f'golden wan {label}: WRONG, scales off by {ds}, codes by {dq.max()}, {(dq > 0).mean():.2%} of them')

pH = np.concatenate([h * 128 + mk.PERM for h in range(H)])
for i in range(L):
    b = open(f'{W}/pack/blk{i:02d}.bin', 'rb').read(); at = 0; p = f'blocks.{i}.'
    def take(n):
        global at
        at += n; return b[at - n:at]
    for a in ('self_attn.', 'cross_attn.'):
        for m in 'qkvo': w = T[p + a + m + '.weight'][3]; matrix(p + a + m, take(D // 32 * (128 + D * 32)), w[pH] if m in 'qk' else w)
        same(p + a + 'q gain', take(D * 4), (v(p + a + 'norm_q.weight')[pH].astype(np.float64) / np.sqrt(128)).astype(np.float32).tobytes())
        same(p + a + 'k gain', take(D * 4), v(p + a + 'norm_k.weight')[pH].tobytes())
        for m in 'qkvo': w = v(p + a + m + '.bias'); same(p + a + m + ' bias', take(D * 4), mk.bvec(w[pH] if m in 'qk' else w))
        at += 256; at += -at % 4096
    matrix(p + 'ffn.0', take(F // 32 * (128 + D * 32)), T[p + 'ffn.0.weight'][3]); matrix(p + 'ffn.2', take(D // 32 * (128 + F * 32)), T[p + 'ffn.2.weight'][3])
    same(p + 'ffn biases', take((F + D) * 4), mk.bvec(v(p + 'ffn.0.bias')) + mk.bvec(v(p + 'ffn.2.bias')))
    at += -at % 4096; same(p + 'size', at, len(b))

G = open(W + '/pack/glue.bin', 'rb').read(); n = struct.unpack_from('<i', G, 4)[0]; got = {}
for k in range(n):
    e = G[8 + 76 * k:84 + 76 * k]; off, size = struct.unpack_from('<qq', e, 60); got[e[:40].rstrip(b'\0').decode()] = (struct.unpack_from('<i', e, 40)[0], G[off:off + size])
want = {'dims': (0, np.array([D, F, L, H, C, X], np.float32).tobytes()), 'head.mod': (0, v('head.modulation').tobytes())}
for a, m in (('patch', 'patch_embedding'), ('text0', 'text_embedding.0'), ('text2', 'text_embedding.2'), ('time0', 'time_embedding.0'), ('time2', 'time_embedding.2'), ('tproj', 'time_projection.1'), ('head', 'head.head')):
    want[a + '.w'] = (1, v(m + '.weight').astype(np.float16).tobytes()); want[a + '.b'] = (0, v(m + '.bias').tobytes())
for a, m in (('mod', 'modulation'), ('n3w', 'norm3.weight'), ('n3b', 'norm3.bias')): want[a] = (0, b''.join(v(f'blocks.{i}.{m}').tobytes() for i in range(L)))
same('glue', got, want)
print('golden wan:', 'FAILED, %d' % bad if bad else f'all of {L} blocks and the glue ok')

# ---- the whole model: wanrun on the stand-in NPU (wan-fake/) against Wan's forward pass written here from the checkpoint's own tensors
def forward(z, t, ctx, nb, pos=1, first=None):                                 # z [C][T][H][W]; wan/modules/model.py in its own order, float
    w = lambda n: T[n][3].astype(np.float64); lin = lambda n, x: x @ w(n + '.weight').T + w(n + '.bias')
    gelu = lambda x: 0.5 * x * (1 + np.tanh(np.sqrt(2 / np.pi) * (x + 0.044715 * x ** 3))); silu = lambda x: x / (1 + np.exp(-x))
    _, f, h, wd = z.shape; h //= 2; wd //= 2
    p = z.reshape(C, f, h, 2, wd, 2).transpose(1, 2, 4, 0, 3, 5).reshape(f * h * wd, C * 4)
    x = p @ w('patch_embedding.weight').reshape(D, -1).T + w('patch_embedding.bias')
    ts = np.full(f * h * wd, float(t)); ts[:h * wd] = t if first is None else first      # a timestep a token, as Wan's own code has it
    a = ts[:, None] * 10000.0 ** (-np.arange(128) / 128); e = lin('time_embedding.2', silu(lin('time_embedding.0', np.concatenate([np.cos(a), np.sin(a)], 1))))
    e0 = lin('time_projection.1', silu(e)).reshape(-1, 6, D).transpose(1, 0, 2); c = lin('text_embedding.2', gelu(lin('text_embedding.0', ctx)))
    grid = np.stack(np.meshgrid(np.arange(f), np.arange(h), np.arange(wd), indexing='ij'), -1).reshape(-1, 3)
    ang = np.concatenate([np.outer(grid[:, k], 10000.0 ** (-np.arange(0, d, 2) / d)) for k, d in enumerate((44, 42, 42))], 1) * pos
    def att(p, x, y, rope):
        q = {m: w(p + m + '.weight') for m in 'qkvo'}; q.update({'b' + m: w(p + m + '.bias') for m in 'qkvo'}); q['nq'], q['nk'] = w(p + 'norm_q.weight'), w(p + 'norm_k.weight')
        return mk.attn(x, y, q, H, ang if rope else None, len(y))
    for i in range(nb):
        b = f'blocks.{i}.'; m = w(b + 'modulation').reshape(6, 1, D) + e0
        y = mk.norm(x, 1 + m[1], m[0]); x = x + att(b + 'self_attn.', y, y, True) * m[2]
        x = x + att(b + 'cross_attn.', mk.norm(x, w(b + 'norm3.weight'), w(b + 'norm3.bias')), c, False)
        x = x + lin(b + 'ffn.2', gelu(lin(b + 'ffn.0', mk.norm(x, 1 + m[4], m[3])))) * m[5]
    m = w('head.modulation').reshape(2, 1, D) + e; x = lin('head.head', mk.norm(x, 1 + m[1], m[0]))
    return x.reshape(f, h, wd, 2, 2, C).transpose(5, 0, 1, 3, 2, 4).reshape(z.shape)


if len(sys.argv) > 4:
    clips = [((C, 3, 6, 10), 903.0, 40, None), ((C, 1, 4, 6), 250.0, 64, None), ((C, 3, 6, 10), 625.0, 40, None), ((C, 3, 6, 10), 833.0, 40, 0.0), ((C, 2, 10, 14), 937.5, 40, 0.0)]
    # 45, 6, 45 tokens: padding, a new size, the first again; then image to video, the start frame's 15 and 35 rows at timestep 0
    for nb in (0, 1, L):
        q = [f'load {W}/pack']; want = []
        for k, (shape, t, rows, first) in enumerate(clips):
            z, c = (g.standard_normal(s).astype(np.float32) for s in (shape, (rows, X))); z.tofile(f'{W}/z{k}'); c.tofile(f'{W}/c{k}'); want.append(forward(z, t, c, nb, first=first))
            if nb == L and k == 0: wrong = {'no positions': forward(z, t, c, nb, 0), 'other text': forward(z, t, c[::-1] * -1, nb), 'timestep + 5': forward(z, t + 5, c, nb), 'rows and columns swapped': forward(z.reshape(C, 3, 10, 6), t, c, nb).reshape(z.shape)}
            if nb == L and k == 3: wrong3 = {'start frame at the clip\'s timestep': forward(z, t, c, nb), 'every frame at 0': forward(z, 0.0, c, nb)}
            q += [f'ctx {W}/c{k} {rows}', f'step {shape[3]} {shape[2]} {shape[1]} {t} {W}/z{k} {W}/o{k}' + ('' if first is None else f' {first}')]
        r = subprocess.run([sys.argv[4]], input='\n'.join(q + ['quit', '']), capture_output=True, text=True, env={**os.environ, 'NM_WAN_BLOCKS': str(nb)})
        if r.returncode or 'error' in r.stdout: print(f'wanrun, {nb} blocks: FAILED', r.returncode, r.stdout, r.stderr[-1500:]); bad += 1; continue
        for k, y in enumerate(want):
            o = np.fromfile(f'{W}/o{k}', np.float32).reshape(y.shape); err = np.linalg.norm(o - y) / np.linalg.norm(y); bad += not err < 0.01
            print(f'wanrun, {nb} blocks, clip {k} {y.shape[3]}x{y.shape[2]}x{y.shape[1]}: rel-err {err:.5f} {"ok" if err < 0.01 else "WRONG"}')
        if nb == L:                                         # the same check on faulty references: each must fail
            for k, n, y in [(0, *i) for i in wrong.items()] + [(3, *i) for i in wrong3.items()]:
                o = np.fromfile(f'{W}/o{k}', np.float32).reshape(y.shape); err = np.linalg.norm(o - y) / np.linalg.norm(y); bad += err < 0.01; print(f'wanrun control, {n}: rel-err {err:.5f} {"NOT CAUGHT" if err < 0.01 else "caught"}')
sys.exit(int(bad > 0))

"""wanconv against numpy: a two-block Wan of width 768 with random weights is written as a GGUF, converted, and every byte range
of the pack is compared with the packing the simulator cases use (wan-sim/mkcase.py), which the kernels are checked with.
  golden_wan.py HEXANIMA WANCONV WORKDIR"""
import os, struct, subprocess, sys
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)) + '/wan-sim')
import mkcase as mk

hx, exe, W = sys.argv[1:4]; os.makedirs(W, exist_ok=True)
D, F, L, X, C = 768, 1792, 2, 512, 48; H = D // 128
g = np.random.default_rng(3); T = {}                       # name -> (ne, type, bytes, the floats it stands for)
Hn = np.load(hx + '/h3/H256.npy').astype(np.float32) / 16


def f32(n, *shape): a = (g.standard_normal(shape) * 0.3).astype(np.float32); T[n] = (shape[::-1], 0, a.tobytes(), a)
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
        f32(p + a + 'norm_q.weight', D); f32(p + a + 'norm_k.weight', D)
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
print('golden wan:', 'FAILED, %d' % bad if bad else f'all of {L} blocks and the glue ok'); sys.exit(bad > 0)

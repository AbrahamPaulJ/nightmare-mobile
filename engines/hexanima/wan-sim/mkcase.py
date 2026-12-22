"""Cases for Wan's block ops on the Hexagon simulator, and their check.
  mkcase.py make CASE DIR HEXANIMA      writes calls.i32 wts.bin blob.bin mod.bin (kernel input) and ref.npz
  mkcase.py check CASE DIR              compares out.bin with the reference; prints one line, exit 1 when wrong
A CASE is NAME or NAME!CONTROL. A control turns one of patch 006's parameters off (or gives half the heads): the check must then FAIL, or it is blind.
The reference is Wan 2.2's block (wan/modules/model.py) in its own form: complex RoPE on interleaved pairs, weights in the
checkpoint's order, float32. Only the int8 rounding of the weights is taken over, so what is measured is the kernel's arithmetic.
"""
import re, sys
import numpy as np

HD = 128                                   # head width, all Wan sizes
PERM = np.concatenate([np.arange(0, HD, 2), np.arange(1, HD, 2)])   # interleaved pairs -> the kernel's two halves
# dims, heads, ffn, rows (padded), valid rows, text rows, which ops
CASES = {
    'norm':  dict(D=768, H=6, F=1792, T=64, V=64, C=64, ops=['n1']),
    'norm3': dict(D=768, H=6, F=1792, T=64, V=64, C=64, ops=['n3']),
    'self':  dict(D=768, H=6, F=1792, T=96, V=75, C=64, ops=['sa']),
    'cross': dict(D=768, H=6, F=1792, T=64, V=50, C=96, ops=['ca']),
    'ffn':   dict(D=768, H=6, F=3584, T=64, V=64, C=64, ops=['ff']),
    'block': dict(D=768, H=6, F=3584, T=96, V=75, C=64, ops=['n1', 'sa', 'n3', 'ca', 'n2', 'ff']),
    'i2v':   dict(D=768, H=6, F=3584, T=96, V=75, C=64, S=37, ops=['n1', 'sa', 'n3', 'ca', 'n2', 'ff']),   # image to video: rows below S have their own modulation
    'i2vnorm': dict(D=768, H=6, F=1792, T=64, V=64, C=64, S=6, ops=['n1']),
    'self5b':  dict(D=3072, H=24, F=14336, T=64, V=50, C=64, ops=['n1', 'sa']),
    'cross5b': dict(D=3072, H=24, F=14336, T=32, V=32, C=64, ops=['n3', 'ca']),
    'ffn5b':   dict(D=3072, H=24, F=14336, T=32, V=32, C=32, ops=['n2', 'ff']),
}
LIMIT = 0.02                               # relative error of what the ops add to x (or of the norm's output)


def tiles16(a):                            # [rows, cols] -> fp16 tiles [slab][col/32][r/2][c][r&1]
    r, c = a.shape
    return np.ascontiguousarray(a.astype(np.float16).reshape(r // 32, 16, 2, c // 32, 32).transpose(0, 3, 1, 4, 2)).tobytes()


def untiles16(b, r, c):
    return np.frombuffer(b, np.float16, r * c).reshape(r // 32, c // 32, 16, 32, 2).transpose(0, 2, 4, 1, 3).reshape(r, c).astype(np.float32)


def tiles32(a):                            # [rows, cols] -> fp32 tiles [slab][col/32][r][c]
    r, c = a.shape
    return np.ascontiguousarray(a.astype(np.float32).reshape(r // 32, 32, c // 32, 32).transpose(0, 2, 1, 3)).tobytes()


def untiles32(b, r, c):
    return np.frombuffer(b, np.float32, r * c).reshape(r // 32, c // 32, 32, 32).transpose(0, 2, 1, 3).reshape(r, c)


def pack(W, Hn):
    """[N, K] float weights -> (compact q8 tiles, the weights the kernel really multiplies by, in W's own basis)."""
    N, K = W.shape
    R = (W.reshape(N, K // 256, 256) @ Hn).reshape(N, K)
    s = np.maximum(np.maximum(np.abs(R).max(1), 1e-8) / 127, 6.2e-5).astype(np.float16)
    q = np.round(R / s.astype(np.float32)[:, None]).clip(-127, 127).astype(np.int8)
    t = q.T.reshape(K // 32, 16, 2, N // 32, 32).transpose(3, 0, 1, 4, 2)
    u = (t.astype(np.int16) + 128).astype(np.uint8).reshape(N // 32, K * 32)
    sv = np.repeat(s.reshape(N // 32, 32), 2, axis=1).view(np.uint8).reshape(N // 32, 128)
    Q = q.astype(np.float32) * s.astype(np.float32)[:, None]
    return np.concatenate([sv, u], 1).tobytes(), (Q.reshape(N, K // 256, 256) @ Hn.T).reshape(N, K)


def bvec(b):
    return np.repeat(b.astype(np.float16), 2).tobytes()


def pad(b, n=4096):
    return b + b'\0' * (-len(b) % n)


def norm(x, w, b, eps=1e-6):
    m = x.mean(1, keepdims=True)
    return (x - m) / np.sqrt(((x - m) ** 2).mean(1, keepdims=True) + eps) * w + b


def rope_angles(T):                        # Wan: 3D, 44 / 42 / 42 of the 128, theta 10000; rows walk a frames x 3 x 5 grid
    f = [1.0 / 10000 ** (np.arange(0, d, 2) / d) for d in (44, 42, 42)]
    pos = np.array([(i // 15, i // 5 % 3, i % 5) for i in range(T)], np.float64)
    return np.concatenate([np.outer(pos[:, a], f[a]) for a in range(3)], 1)      # [T, 64]


def attn(x, ctx, p, H, ang, kvalid):
    q, k, v = x @ p['q'].T + p['bq'], ctx @ p['k'].T + p['bk'], ctx @ p['v'].T + p['bv']
    rms = lambda a, w: a / np.sqrt((a ** 2).mean(1, keepdims=True) + 1e-6) * w
    q, k = rms(q, p['nq']).reshape(-1, H, HD), rms(k, p['nk']).reshape(-1, H, HD)
    if ang is not None:
        rot = lambda a: ((a[..., 0::2] + 1j * a[..., 1::2]) * np.exp(1j * ang)[:, None, :])
        cat = lambda z: np.stack([z.real, z.imag], -1).reshape(z.shape[0], H, HD)
        q, k = cat(rot(q)), cat(rot(k))
    v = v.reshape(-1, H, HD)
    s = np.einsum('qhd,khd->hqk', q, k) / np.sqrt(HD)
    s[:, :, kvalid:] = -np.inf
    s = np.exp(s - s.max(-1, keepdims=True)); s /= s.sum(-1, keepdims=True)
    o = np.einsum('hqk,khd->qhd', s, v).reshape(-1, H * HD)
    return o @ p['o'].T + p['bo']


def make(name, control, d, hx):
    c = CASES[name]; D, H, F, T, V, C = (c[k] for k in 'DHFTVC')
    meta_id = {n: i for i, n in enumerate(re.findall(r'\bM_\w+', re.sub(r'/\*.*?\*/', '', re.search(r'enum \{(.*?)\};', open(hx + '/flux3/hexagon/mega/blk_meta.h').read(), re.S)[1], flags=re.S)))}
    Hn = np.load(hx + '/h3/H256.npy').astype(np.float32) / 16
    assert np.allclose(Hn @ Hn.T, np.eye(256), atol=1e-5)
    g = np.random.default_rng(7)
    rnd = lambda *s, k=1.0: (g.standard_normal(s) * k).astype(np.float32)
    x = rnd(T, D) + 0.6 + rnd(1, D, k=0.5)                    # a mean, so that RMS and LayerNorm differ
    x[V:] = rnd(T - V, D, k=3) + 5                            # padding rows hold rubbish that must not leak
    ctx = rnd(C, D)
    e = [rnd(D, k=0.2) + (1.0 if i % 3 == 1 else 0) for i in range(6)]     # shift, 1 + scale, gate, twice (Wan's e0..e5)
    S = c.get('S', 0); e2 = [rnd(D, k=0.2) + (1.0 if i % 3 == 1 else 0) for i in range(6)] if S else e
    row = lambda i: np.where(np.arange(T)[:, None] < S, e[i], e2[i]) if S else e[i]      # each row's own modulation
    two = lambda *i: [e[k] for k in i] + ([e2[k] for k in i] if S else [])
    sp = {'M_SPLIT': 0 if not S else S // 32 * 32 + 32 if control == 'split' else S}
    w3, b3 = rnd(D, k=0.2) + 1, rnd(D, k=0.2)
    wts, off, ref = b'', {}, {}
    permH = np.concatenate([h * HD + PERM for h in range(H)])

    def pack_attn():
        p, out = {}, []
        for m, perm in (('q', True), ('k', True), ('v', False), ('o', False)):
            W = rnd(D, D, k=1 / np.sqrt(D))
            # The kernel sees q and k rows permuted (split-half RoPE); the reference keeps Wan's order.
            b, W2 = pack(W[permH] if perm else W, Hn); out.append(b)
            if perm: W3 = np.empty_like(W2); W3[permH] = W2; W2 = W3
            p[m] = W2
        for m in 'qkvo': p['b' + m] = rnd(D, k=0.3).astype(np.float16).astype(np.float32)
        p['nq'], p['nk'] = rnd(D, k=0.1) + 1, rnd(D, k=0.1) + 1
        out += [(p['nq'][permH] / np.sqrt(HD)).astype(np.float32).tobytes(), p['nk'][permH].astype(np.float32).tobytes()]
        out += [bvec(p['bq'][permH]), bvec(p['bk'][permH]), bvec(p['bv']), bvec(p['bo']), b'\0' * 256]
        return p, b''.join(out)

    ops = c['ops']; P = {}
    for op in ops:
        if op in ('sa', 'ca'): P[op], b = pack_attn()
        elif op == 'ff':
            b1, W1 = pack(rnd(F, D, k=1 / np.sqrt(D)), Hn); b2, W2 = pack(rnd(D, F, k=1 / np.sqrt(F)), Hn)
            c1, c2 = (rnd(n, k=0.5).astype(np.float16).astype(np.float32) for n in (F, D))
            P[op] = (W1, c1, W2, c2); b = b1 + b2 + bvec(c1) + bvec(c2)
        else: continue
        off[op] = len(wts); wts = pad(wts + b)

    # the activation blob
    ang = rope_angles(T); hh = HD // 64
    tab = lambda t: np.ascontiguousarray(np.broadcast_to(t.reshape(T // 32, 1, 32, hh, 32), (T // 32, H, 32, hh, 32)).transpose(0, 1, 3, 2, 4)).astype(np.float32).tobytes()
    h0 = norm(x, 1, 0) if ops[0] in ('sa', 'ca', 'ff') else np.zeros_like(x)      # an op tested alone gets a normed input
    if ops[0] in ('sa', 'ca', 'ff'): h0 = h0.astype(np.float16).astype(np.float32)
    ctx = ctx.astype(np.float16).astype(np.float32); K = max(T, C)
    hn = np.ascontiguousarray(Hn.astype(np.float16).reshape(8, 16, 2, 8, 32).transpose(3, 0, 1, 4, 2)).tobytes()
    ent = [('M_X', tiles32(x)), ('M_COS', tab(np.cos(ang))), ('M_SIN', tab(np.sin(ang))), ('M_HN', hn), ('M_H', tiles16(h0)), ('CTX', tiles16(ctx)),
           ('M_HR', T * max(F, D) * 2), ('KIN', K * D * 2)] + [(m, K * D * 2) for m in ('M_Q', 'M_K', 'M_V', 'M_O')] + [('M_T', T * D * 2), ('M_MID', T * F * 2), ('M_LQ', T * 128)]
    blob, at = b'', {}
    for n, b in ent:
        at[n] = len(blob); blob = pad(blob + (b if isinstance(b, bytes) else b'\x5a' * b))

    mods, calls = b'', []
    def call(mode, mod, **kw):
        nonlocal mods
        m = [0] * len(meta_id); m = m[:meta_id['M_NMETA']]
        for n in at:
            if n in meta_id: m[meta_id[n]] = at[n]
        kw = {**dict(M_MODE=mode, M_NCB=D // 32, M_NTOK=T, M_NVALID=T, M_NW=3), **kw}
        for k, v in kw.items(): m[meta_id[k]] = v
        b = np.concatenate(mod).astype(np.float32).tobytes(); calls.append((len(mods), len(b), m)); mods += pad(b, 128)

    heads = H // 2 if control == 'heads' else H; kv = 0 if control == 'mask' else V; ln = 0 if control == 'rms' else 1; fb = 0 if control == 'bias' else 2
    y, h = x.astype(np.float64), h0.astype(np.float64)
    for op in ops:
        if op in ('n1', 'n2', 'n3'):
            i, j = {'n1': (1, 0), 'n2': (4, 3), 'n3': (0, 0)}[op]
            if op == 'n3': call(91, [w3, b3], M_A0=at['M_H'], M_OPT=ln); h = norm(y, w3, b3)
            else: call(91, two(i, j), M_A0=at['M_H'], M_OPT=ln, **sp); h = norm(y, row(i), row(j))
        elif op == 'sa':
            call(90, two(2), **sp, M_WOFF=off[op], M_A0=at['M_H'], M_A1=at['M_H'], M_A2=D // 32, M_A3=D // 32, M_A4=3, M_A5=at['M_COS'], M_A6=at['M_SIN'], M_A7=at['KIN'], M_HEADS=heads, M_KVALID=kv)
            y = y + attn(h, h, P[op], H, ang, V) * row(2)
        elif op == 'ca':
            call(90, [np.ones(D)], M_WOFF=off[op], M_NVALID=C, M_A0=at['M_H'], M_A1=at['CTX'], M_A2=D // 32, M_A3=D // 32, M_A4=0, M_A5=at['M_COS'], M_A6=at['M_SIN'], M_A7=at['KIN'], M_HEADS=heads)
            y = y + attn(h, ctx.astype(np.float64), P[op], H, None, C)
        else:
            call(92, two(5), **sp, M_WOFF=off[op], M_A0=at['M_H'], M_A1=F // 32, M_OPT=fb)
            W1, c1, W2, c2 = P[op]; m = h @ W1.T + c1
            m = 0.5 * m * (1 + np.tanh(np.sqrt(2 / np.pi) * (m + 0.044715 * m ** 3)))
            y = y + (m @ W2.T + c2) * row(5)
    np.array([len(calls), meta_id['M_NMETA']] + [v for o, n, m in calls for v in [o, n] + m], np.int32).tofile(d + '/calls.i32')
    for n, b in (('wts', wts or b'\0' * 4096), ('blob', blob), ('mod', mods)): open(f'{d}/{n}.bin', 'wb').write(b)
    np.savez(d + '/ref.npz', x=x, y=y, h=h, at_x=at['M_X'], at_h=at['M_H'], only_h=all(o[0] == 'n' for o in ops))


def check(name, control, d):
    c = CASES[name]; r = np.load(d + '/ref.npz'); label = name + ('!' + control if control else '')
    try: out = open(d + '/out.bin', 'rb').read()
    except OSError: print(f'wan-sim {label}: no result'); return 2
    if r['only_h']: got, want = untiles16(out[int(r['at_h']):], c['T'], c['D']), r['h']
    else: got, want = untiles32(out[int(r['at_x']):], c['T'], c['D']) - r['x'], r['y'] - r['x']
    got, want = got[:c['V']], want[:c['V']]
    err = float(np.linalg.norm(got - want) / np.linalg.norm(want)); worst = float(np.abs(got - want).max() / np.sqrt((want ** 2).mean()))
    ok = np.isfinite(got).all() and err < LIMIT
    print(f'wan-sim {label}: rel-err {err:.5f}, worst {worst:.4f} of the rms, {"ok" if ok else "WRONG"}')
    return 0 if ok else 1


if __name__ == '__main__':
    name, _, control = sys.argv[2].partition('!')
    if sys.argv[1] == 'make': make(name, control, sys.argv[3], sys.argv[4])
    else: sys.exit(check(name, control, sys.argv[3]))

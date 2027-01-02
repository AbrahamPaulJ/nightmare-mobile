"""file_check.py SOURCE.safetensors MADE.safetensors : every layer of the made file against its source, by code that shares nothing with neutral.cc."""
import json, struct, sys
import numpy as np
def opened(p):
    f = open(p, 'rb'); n = struct.unpack('<Q', f.read(8))[0]; h = json.loads(f.read(n)); return f, h, 8 + n
(sf, sh, sb), (mf, mh, mb) = opened(sys.argv[1]), opened(sys.argv[2])
def raw(f, h, b, k):
    a, z = h[k]['data_offsets']; f.seek(b + a); return f.read(z - a)
def num(f, h, b, k):
    r, t = raw(f, h, b, k), h[k]['dtype']
    x = (np.frombuffer(r, '<u2').astype(np.uint32) << 16).view(np.float32) if t == 'BF16' else np.frombuffer(r, {'F16': '<f2', 'F32': '<f4', 'I8': 'i1'}[t])
    return x.reshape(h[k]['shape'])
src = lambda k: num(sf, sh, sb, k).astype(np.float32); got = lambda k: num(mf, mh, mb, k)
turn = np.concatenate([np.arange(0, 128, 2), np.arange(1, 128, 2)])
def order(x):  # q and k: the even rows of every head first
    y = x.reshape(-1, 128, *x.shape[1:])[:, turn]; return y.reshape(x.shape)
D, M, R = 3072, 9216, 'model.diffusion_model.'; seen = {'__metadata__'}; worst = 1e9; half = 0.0
for u in range(30):
    n = f'{R}blocks.{u}.'
    if u < 10:
        b = f'double_blocks.{u // 2}.' + ('txt_' if u % 2 else 'img_'); norm = b + 'attn.norm.'
        want = {'qkv': src(b + 'attn.qkv.weight'), 'proj': src(b + 'attn.proj.weight'), 'mlp1': src(b + 'mlp.0.weight'), 'mlp2': src(b + 'mlp.2.weight')}
    else:
        b = f'single_blocks.{u - 10}.'; norm = b + 'norm.'; one, two = src(b + 'linear1.weight'), src(b + 'linear2.weight')
        want = {'qkv': one[:3 * D], 'mlp1': one[3 * D:], 'proj': two[:, :D], 'mlp2': two[:, D:]}
    q = want['qkv'].copy(); q[:2 * D] = order(q[:2 * D]); want['qkv'] = q
    for k, x in want.items():
        name = f'{n}{k}.weight'; scale = [s for s in mh if s.startswith(f'{n}{k}.') and s != name]; assert len(scale) == 1, scale
        i, s = got(name), got(scale[0]).astype(np.float64); seen |= {name, scale[0]}
        assert i.dtype == np.int8 and i.shape == x.shape and i.min() >= -127 and s.min() >= 6.19e-5, name
        want_s = np.maximum(np.abs(x).max(1) / 127, np.float32(6.2e-5)); assert np.allclose(s, want_s, rtol=1e-6), name
        e = np.abs(i * s[:, None] - x); half = max(half, float((e / s[:, None]).max()))
        worst = min(worst, 10 * np.log10(float((x.astype('f8') ** 2).sum()) / float((e ** 2).sum())))
    for a, w in (('qn', 'query_norm'), ('kn', 'key_norm')):
        assert (got(f'{n}{a}.weight') == src(f'{norm}{w}.scale')[turn]).all(), n + a; seen.add(f'{n}{a}.weight')
rest = [k for k in sh if '_blocks.' not in k and k != '__metadata__']
for k in rest: assert raw(sf, sh, sb, k) == raw(mf, mh, mb, R + k) and sh[k]['dtype'] == mh[R + k]['dtype'], k; seen.add(R + k)
assert seen == set(mh) and len(rest) == 9, set(mh) ^ seen
assert half <= 0.5001, half
print(f'FILE RIGHT: 120 layers in 8 bit, at most {half:.4f} of a step from the source, the worst layer {worst:.1f} dB; 60 norms in their new order; {len(rest)} layers as they were'); print(json.dumps(mh['__metadata__']))

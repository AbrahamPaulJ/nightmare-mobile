"""neutral_check.py <fp8.safetensors> <neutral.safetensors>: some of the converter's layers made again in Python, byte for byte, and the sizes of all."""
import json, struct, sys
import numpy as np
class File:
    def __init__(self, p):
        self.f = open(p, 'rb'); n = struct.unpack('<Q', self.f.read(8))[0]; self.h = json.loads(self.f.read(n)); self.base = 8 + n; self.meta = self.h.pop('__metadata__', {})
    def get(self, k):
        e = self.h[k]; a, z = e['data_offsets']; self.f.seek(self.base + a)
        return np.frombuffer(self.f.read(z - a), {'F32': '<f4', 'I8': 'i1', 'F8_E4M3': 'u1', 'BF16': '<u2'}[e['dtype']]).reshape(e['shape'])
a, b = File(sys.argv[1]), File(sys.argv[2]); R = 'model.diffusion_model.'
i = np.arange(256); e, m = (i >> 3) & 15, i & 7
T = (np.where(i & 128, -1, 1) * np.where(e == 0, m * 2.0 ** -9, (1 + m / 8) * 2.0 ** (e - 7.0))).astype('f4')
fp8 = lambda k: T[a.get(k)] * a.get(k + '_scale').reshape(-1)[0]
order = np.concatenate([np.arange(0, 128, 2), np.arange(1, 128, 2)])
def turn(x, rows): i = np.arange(len(x)); i[:rows] = (np.arange(0, rows, 128)[:, None] + order).ravel(); return x[i]
def rows(x):
    s = np.maximum(np.abs(x).max(1) / np.float32(127), np.float32(6.2e-5)).astype('f4'); return np.clip(np.rint(x / s[:, None]), -127, 127).astype('i1'), s
D, M = 3072, 9216; l1, l2 = fp8('single_blocks.7.linear1.weight'), fp8('single_blocks.7.linear2.weight')
want = {'0.qkv': turn(fp8('double_blocks.0.img_attn.qkv.weight'), 2 * D), '9.mlp1': fp8('double_blocks.4.txt_mlp.0.weight'), '5.proj': fp8('double_blocks.2.txt_attn.proj.weight'),
        '17.qkv': turn(l1[:3 * D], 2 * D), '17.mlp1': l1[3 * D:], '17.proj': l2[:, :D], '17.mlp2': l2[:, D:]}
for k, x in want.items():
    q, s = rows(x); gq, gs = b.get(f'{R}blocks.{k}.weight'), b.get(f'{R}blocks.{k}.scale')
    assert np.array_equal(s, gs), (k, 'scales'); assert np.array_equal(q, gq), (k, int((q != gq).sum()))
f = lambda k: (a.get(k).astype('u4') << 16).view('f4')
assert np.array_equal(f('single_blocks.7.norm.key_norm.scale')[order], b.get(R + 'blocks.17.kn.weight'))
assert np.array_equal(a.get('txt_in.weight'), b.get(R + 'txt_in.weight'))
n = sum(v['dtype'] == 'I8' for v in b.h.values()); assert n == 120 and len(b.h) == 120 * 2 + 60 + 9, (n, len(b.h))
print(f'converter: {len(want)} layers, a norm and a copied layer are right, {n} layers in 8 bit; {b.meta}')

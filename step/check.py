# Two objects beside each other, and an object without colours against the one with them. Usage: check.py OUT_DIR
import json, struct, sys, os, glob
import numpy as np
def glb(p):
    b = open(p, 'rb').read(); n = struct.unpack('<I', b[12:16])[0]; j = json.loads(b[20:20 + n]); d = b[28 + n:]
    pr = j['meshes'][0]['primitives'][0]; out = []
    def acc(i, t, w):
        a = j['accessors'][i]; v = j['bufferViews'][a['bufferView']]; o = v.get('byteOffset', 0) + a.get('byteOffset', 0); return np.frombuffer(d[o:o + a['count'] * w * np.dtype(t).itemsize], t).reshape(-1, w)
    it = {5125: '<u4', 5123: '<u2'}[j['accessors'][pr['indices']]['componentType']]
    return j, acc(pr['attributes']['POSITION'], '<f4', 3), acc(pr['attributes']['NORMAL'], '<f4', 3), acc(pr['indices'], it, 1).reshape(-1, 3)
def cells(p, k=128): return set(map(tuple, np.floor(p * k).astype(int)))
def same(a, b):   # share of the places of one that the other has too, or a neighbour of it
    g = lambda s, t: sum(any((x + i, y + j, z + k) in t for i in (-1, 0, 1) for j in (-1, 0, 1) for k in (-1, 0, 1)) for x, y, z in s) / len(s)
    A, B = cells(a), cells(b); return min(g(A, B), g(B, A))
d = sys.argv[1]; f = {os.path.basename(p)[:-4]: glb(p) for p in glob.glob(d + '/**/*.glb', recursive=True)}; bad = 0
def want(ok, s):
    global bad; print('ok  ' if ok else 'FAIL', s); bad += not ok
for n, (j, p, q, t) in sorted(f.items()): print(n, 'points', len(p), 'triangles', len(t), 'box', p.min(0).round(3), p.max(0).round(3))
s = same(f['object-npu'][1], f['object-cpu'][1]); want(s > .98, f'the decoders on the processor give the same object: {s:.4f} of its places')
s = same(f['object-cpu'][1], f['object-bare'][1]); want(s > .98, f'without colours it is the same form: {s:.4f}')
j, p, q, t = f['object-bare']; l = np.linalg.norm(q, axis=1)
want('images' not in j and 'textures' not in j, 'no texture in it'); want(abs(l - 1).max() < 1e-3, 'every point has a direction'); want(t.max() < len(p), 'the triangles name points that are there')
want(0 < len(t) <= 105000 and len(t) > 50000, f'as many triangles as were asked for: {len(t)}')
e = np.cross(p[t[:, 1]] - p[t[:, 0]], p[t[:, 2]] - p[t[:, 0]]); c = p[t].mean(1); v = (c * e).sum() / 6; want(v > 0, f'the surface looks outwards (volume {v:.4f})')
want(j['materials'][0]['pbrMetallicRoughness']['metallicFactor'] == 0, 'grey, not metal')
s = same(f['box-whole'][1], f['box-cut'][1]); want(s > .99, f'a large level in pieces gives the same object: {s:.4f}')
print('FAILED' if bad else 'PASS'); sys.exit(bad != 0)

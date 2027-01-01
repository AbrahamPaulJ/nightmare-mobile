# neutral_check.py SOURCE NEUTRAL : is every row of the neutral file the source's row, rounded? Reckoned here on its own, not with the program's code.
import json, struct, sys
import numpy as np


def load(path):
    with open(path, 'rb') as f:
        n = struct.unpack('<Q', f.read(8))[0]
        h = json.loads(f.read(n))
    return h.pop('__metadata__', {}), h, np.memmap(path, 'u1', 'r', offset=8 + n)


def get(t, name):
    h, m = t
    a, b = h[name]['data_offsets']
    raw, kind, shape = m[a:b], h[name]['dtype'], h[name]['shape']
    if kind == 'I8':
        return raw.view('i1').reshape(shape)
    if kind == 'F32':
        return raw.view('<f4').reshape(shape)
    return (raw.view('<u2').astype('<u4') << 16).view('<f4').reshape(shape)


_, sh, sm = load(sys.argv[1])
meta, nh, nm = load(sys.argv[2])
src, new = (sh, sm), (nh, nm)
root = 'model.diffusion_model.'
want = {k for k in sh if k.startswith(root) and not k.startswith(root + 'llm_adapter.')}
have = {k for k in nh if not k.endswith('.scale')}
assert want == have, want ^ have
assert 'CircleStone Labs LLC' in meta['notice'] and 'rounded' in meta['changed']
rows = lifted = worst = 0
for k in sorted(want):
    if nh[k]['dtype'] != 'I8':
        a, b = sh[k]['data_offsets'], nh[k]['data_offsets']
        assert nh[k]['dtype'] == sh[k]['dtype'] and nh[k]['shape'] == sh[k]['shape'] and (sm[a[0]:a[1]] == nm[b[0]:b[1]]).all(), k
        continue
    w, q, s = get(src, k), get(new, k), get(new, k.rsplit('.', 1)[0] + '.scale')
    top = np.abs(w).max(1)
    exact = np.where(top > 0, np.maximum(top / np.float32(127), np.float32(6.2e-5)), np.float32(1))
    assert (exact == s).all(), k
    assert (np.clip(np.rint(w / s[:, None]), -127, 127) == q).all(), k
    worst = max(worst, float((np.abs(q * s[:, None] - w).max(1) / s).max()))
    rows += len(s)
    lifted += int((top / 127 < 6.2e-5).sum())
layers = sum(v['dtype'] == 'I8' for v in nh.values())
assert layers == 448 and worst <= .5001
print(f'=== neutral file: {layers} layers, {rows} rows right, {lifted} of them lifted; a weight is at most {worst:.4f} of a step off')

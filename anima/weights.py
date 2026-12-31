"""weights.py <in.safetensors> <out.safetensors> f16|w8: the same file in half precision, and for w8 every weight of the
28 blocks' linear layers rounded to 8 bit with one scale a row (as gpu_check does it), kept as half precision so that the
two runs differ in nothing else."""
import json, re, struct, sys
import numpy as np
src, dst, kind = sys.argv[1:4]
f = open(src, 'rb'); n = struct.unpack('<Q', f.read(8))[0]; head = json.loads(f.read(n)); base = 8 + n
new, at, names = {}, 0, [k for k in head if k != '__metadata__']
for k in names:
    h = head[k]; size = int(np.prod(h['shape'], dtype=np.int64)) * 2
    assert h['dtype'] in ('BF16', 'F16', 'F32'), (k, h)
    new[k] = {'dtype': 'F16', 'shape': h['shape'], 'data_offsets': [at, at + size]}; at += size
b = json.dumps(new).encode(); b += b' ' * (-len(b) % 8)
o = open(dst, 'wb'); o.write(struct.pack('<Q', len(b)) + b)
done, worst, lost = 0, 0.0, 0.0
for k in names:
    h = head[k]; f.seek(base + h['data_offsets'][0]); raw = f.read(h['data_offsets'][1] - h['data_offsets'][0])
    if h['dtype'] == 'BF16': x = (np.frombuffer(raw, '<u2').astype(np.uint32) << 16).view(np.float32)
    else: x = np.frombuffer(raw, '<f2' if h['dtype'] == 'F16' else '<f4').astype(np.float32)
    x = x.reshape(h['shape'])
    if kind == 'w8' and len(h['shape']) == 2 and re.search(r'^model\.diffusion_model\.(net\.)?blocks\.\d+\..*\.weight$', k):
        s = np.abs(x).max(1, keepdims=True) / 127; s[s == 0] = 1
        q = np.clip(np.rint(x / s), -127, 127) * s
        e = 10 * np.log10((x ** 2).sum() / max(((q - x) ** 2).sum(), 1e-30)); worst = min(worst or e, e); done += 1; x = q
    y = x.astype('<f2'); assert np.isfinite(y).all(), k
    o.write(y.tobytes())
o.close(); print(f'{kind}: {len(names)} tensors, {done} rounded to 8 bit' + (f', the worst layer {worst:.1f} dB' if done else ''))
assert done == (448 if kind == 'w8' else 0), done

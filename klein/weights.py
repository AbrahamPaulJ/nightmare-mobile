"""weights.py <in.safetensors> <out.safetensors> f16|w8: Klein in half precision, from the 16-bit file or from its maker's FP8 one. For w8 every weight of the
80 linear layers in the blocks is rounded to 8 bit with one scale a row, as check/weights_file.h does it, kept as half precision so that the runs differ in nothing else."""
import json, re, struct, sys
import numpy as np
src, dst, kind = sys.argv[1:4]
LEAST = float(re.search(r'kLeastScale\s*=\s*([0-9.e+-]+)f?', open(sys.argv[4]).read())[1])
f = open(src, 'rb'); n = struct.unpack('<Q', f.read(8))[0]; head = json.loads(f.read(n)); base = 8 + n; head.pop('__metadata__', None)
extra = [k for k in head if k.endswith(('.input_scale', '.weight_scale'))]; names = [k for k in head if k not in extra]
b = np.arange(256); e, m = (b >> 3) & 15, b & 7
E4M3 = (np.where(b & 128, -1, 1) * np.where(e == 0, m * 2.0 ** -9, (1 + m / 8) * 2.0 ** (e - 7.0))).astype(np.float32); E4M3[[127, 255]] = np.nan
def raw(k):
    a, z = head[k]['data_offsets']; f.seek(base + a); return f.read(z - a)
new, at = {}, 0
for k in names:
    size = int(np.prod(head[k]['shape'], dtype=np.int64)) * 2; new[k] = {'dtype': 'F16', 'shape': head[k]['shape'], 'data_offsets': [at, at + size]}; at += size
j = json.dumps(new).encode(); j += b' ' * (-len(j) % 8)
o = open(dst, 'wb'); o.write(struct.pack('<Q', len(j)) + j)
layers = fp8 = rows = tiny = lifted = 0; worst, least = 1e9, 1e9
for k in names:
    h = head[k]; r = raw(k)
    if h['dtype'] == 'BF16': x = (np.frombuffer(r, '<u2').astype(np.uint32) << 16).view(np.float32)
    elif h['dtype'] == 'F8_E4M3':
        x = E4M3[np.frombuffer(r, 'u1')] * np.frombuffer(raw(k + '_scale'), '<f4')[0]; fp8 += 1
    else: raise SystemExit(f'{k} is {h["dtype"]}')
    assert np.isfinite(x).all(), k
    x = x.reshape(h['shape'])
    if re.match(r'(double|single)_blocks\.\d+\..*\.weight$', k):
        layers += 1; s = np.abs(x).max(1, keepdims=True) / 127; some = s > 0
        rows += s.size; tiny += int((some & (s < 2.0 ** -14)).sum()); lifted += int((some & (s < LEAST)).sum()); least = min(least, float(s[some].min()))
        if kind == 'w8':
            s = np.where(some, np.maximum(s, np.float32(LEAST)), 1); q = np.clip(np.rint(x / s), -127, 127) * s
            worst = min(worst, 10 * np.log10(float((x ** 2).sum()) / max(float(((q - x) ** 2).sum()), 1e-30))); x = q
    y = x.astype('<f2'); assert np.isfinite(y).all(), k
    o.write(y.tobytes())
o.close()
print(f'WEIGHTS {kind}: {len(names)} tensors, {layers} layers in the blocks, {fp8} of them from FP8; {rows} rows, the smallest scale {least:.3e}, {tiny} under 2^-14, {lifted} under the least of {LEAST:.3e}' + (f'; the worst layer after rounding {worst:.1f} dB' if kind == 'w8' else ''))
assert layers == 80 and fp8 in (0, 80)

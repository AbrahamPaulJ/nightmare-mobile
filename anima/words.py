# words.py FOLDER OUT.safetensors : a prompt's text as numbers, its noise, and the latent after the first and the last step, out of a run of the ggml engine.
import json, struct, sys
import numpy as np

src, out = sys.argv[1:3]
rd = lambda n: np.fromfile(f'{src}/{n}.f32', '<f4')
noise = rd('latent')
k = int((noise.size // 16) ** .5)
parts = {'text': (rd('text'), [512, 1024]), 'noise': (noise, [16, k, k]), 'after1': (rd('latent.1'), [16, k, k]), 'final': (rd('final'), [16, k, k])}
head, at = {}, 0
for n, (v, shape) in parts.items():
    assert v.size == np.prod(shape) and np.isfinite(v).all(), n
    head[n] = {'dtype': 'F32', 'shape': shape, 'data_offsets': [at, at + v.nbytes]}
    at += v.nbytes
h = json.dumps(head, separators=(',', ':')).encode()
h += b' ' * (-len(h) % 8)
with open(out, 'wb') as f:
    f.write(struct.pack('<Q', len(h)) + h + b''.join(v.tobytes() for v, _ in parts.values()))
print(out, at, 'bytes')

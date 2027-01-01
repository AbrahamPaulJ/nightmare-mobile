# prompt_check.py REF_FOLDER GOT.safetensors : the program's text and noise against what the whole engine used in its first step. 0: the same, or as good as.
import json, struct, sys
import numpy as np
d = open(sys.argv[2], 'rb').read(); n = struct.unpack('<Q', d[:8])[0]; head = json.loads(d[8:8 + n])
get = lambda k: np.frombuffer(d[8 + n:][slice(*head[k]['data_offsets'])], '<f4')
bad = 0
for k, name in (('text', 'text'), ('noise', 'latent')):
    a, b = get(k).astype('f8'), np.fromfile(f'{sys.argv[1]}/{name}.f32', '<f4').astype('f8')
    assert a.size == b.size and np.abs(b).sum() > 0, (k, a.size, b.size)
    off = ((a - b) ** 2).sum(); db = 10 * np.log10((b ** 2).sum() / off) if off else np.inf
    print(f'{k}: {"the same bytes" if (a == b).all() else f"{db:.1f} dB, at most {np.abs(a - b).max():.2e} apart"}')
    bad |= db < 60
sys.exit(bad)

# prompt_check.py REF_FOLDER GOT.safetensors [JUDGE.safetensors] : the program's text and noise against what the whole engine used in its first step. 0: the same, or as good as.
# Two processors round differently. With a JUDGE, the same words in 32 bit, the text is right when it is as near to that as the engine's own is, within 1 dB.
import json, struct, sys
import numpy as np
d = open(sys.argv[2], 'rb').read(); n = struct.unpack('<Q', d[:8])[0]; head = json.loads(d[8:8 + n])
get = lambda k: np.frombuffer(d[8 + n:][slice(*head[k]['data_offsets'])], '<f4')
judge = np.frombuffer(open(sys.argv[3], 'rb').read()[8 + n:][slice(*head['text']['data_offsets'])], '<f4').astype('f8') if len(sys.argv) > 3 else None
to = lambda a, b: 10 * np.log10((b ** 2).sum() / ((a - b) ** 2).sum())
bad = 0
for k, name in (('text', 'text'), ('noise', 'latent')):
    a, b = get(k).astype('f8'), np.fromfile(f'{sys.argv[1]}/{name}.f32', '<f4').astype('f8')
    assert a.size == b.size and np.abs(b).sum() > 0, (k, a.size, b.size)
    off = ((a - b) ** 2).sum(); db = 10 * np.log10((b ** 2).sum() / off) if off else np.inf
    print(f'{k}: {"the same bytes" if (a == b).all() else f"{db:.1f} dB, at most {np.abs(a - b).max():.2e} apart"}')
    if k == 'text' and judge is not None:
        mine, theirs = to(a, judge), to(b, judge); print(f'text against 32 bit: {mine:.1f} dB, the engine\'s own {theirs:.1f} dB'); bad |= mine < theirs - 1 or theirs < 20
        continue
    bad |= db < 60
sys.exit(int(bad))  # a numpy 0 would count as a failure

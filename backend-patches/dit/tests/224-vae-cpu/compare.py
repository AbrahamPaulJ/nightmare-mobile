"""compare.py <folder> <what> <names...>: the values of run.sh's builds against each other."""
import sys
import numpy as np

B, what, N = sys.argv[1], sys.argv[2], sys.argv[3:]
V = {n: np.fromfile(f'{B}/{n}.bin', np.float32) for n in N}


def e(a, b):
    return float(np.sqrt(((a - b) ** 2).mean() / (b ** 2).mean()))


a, b = V['old'], V['new']
assert np.isfinite(b).all() and b.std() > 0 and a.shape == b.shape
bad = []
print(f'{what}: with against without {e(b, a):.1e}, largest {np.abs(a - b).max():.1e} (rms of the values {a.std():.2f})')
if what == 'real':
    def q(x): return np.rint((np.clip(x, -1, 1) + 1) * 127.5)
    s = q(a) - q(b)
    print(f'in 8 bit levels: largest {np.abs(s).max():.0f}, values that differ {100 * (s != 0).mean():.2f} %, {10 * np.log10(65025 / max((s ** 2).mean(), 1e-9)):.1f} dB')
if 'ref' in V:
    f = V['ref']
    print(f'error against f32 sums: without {e(a, f):.1e}, with {e(b, f):.1e}')
    if e(b, f) > 1.1 * e(a, f): bad.append('the patch is further from the f32 sums than the code it replaces')
if 'bad' in V:
    print(f'the copy that forgets the frame before: {e(V["bad"], a):.1e}')
    if e(V['bad'], a) < 10 * max(e(b, a), 1e-6): bad.append('a skipped frame is not seen')
if e(b, a) > 2e-2: bad.append('the values are not the same')
for x in bad: print('::error::' + what + ': ' + x)
sys.exit(1 if bad else 0)

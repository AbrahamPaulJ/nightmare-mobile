"""The one real step that a phone draws after the download, and what it should give.
step_data.py inputs TEXT.f32 FOLDER              step_text.f16 and step_x.f16: the words, and a start of 512 x 512
step_data.py answer GPU_STEPS ROWS_FILE FOLDER NAME   step_NAME.f16: the answer of the software GPU; twice, once with the words in another order as a control"""
import os, subprocess, sys
import numpy as np
if sys.argv[1] == 'inputs':
    t = np.fromfile(sys.argv[2], '<f4').reshape(512, 1024); d = sys.argv[3]; os.makedirs(d, exist_ok=True)
    t.astype('<f2').tofile(f'{d}/step_text.f16'); np.random.default_rng(1).standard_normal((16, 64, 64)).astype('<f2').tofile(f'{d}/step_x.f16')
    sys.exit(0)
new, rows, d, name = sys.argv[2:6]
x, text = (np.fromfile(f'{d}/{n}.f16', '<f2').astype('<f4') for n in ('step_x', 'step_text')); w = 'call'; os.makedirs(w, exist_ok=True)
p = subprocess.Popen([new, 'type=int8f32', 'prio=normal', f'model={rows}', 'sum=0.0625', 'parts=2', 'seconds=3000'], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
print(p.stdout.readline().strip(), flush=True)
def step(words):
    x.tofile(f'{w}/x.f32'); words.tofile(f'{w}/text.f32'); np.array([1], '<f4').tofile(f'{w}/t.f32'); open(f'{w}/x.shape', 'w').write('64 64 16\n')
    p.stdin.write(f'dit {os.path.abspath(w)}\n'); p.stdin.flush(); a = p.stdout.readline().strip(); print(a, flush=True)
    if not a.startswith('done'): sys.exit('FAILED')
    return np.fromfile(f'{w}/out.f32', '<f4')
def db(a, b): return 10 * np.log10((a ** 2).sum() / max(((a - b) ** 2).sum(), 1e-30))
a = step(text); b = step(text.reshape(512, 1024)[::-1].copy()); s = np.roll(a.reshape(16, 64, 64), 1, 2).ravel(); a.astype('<f2').tofile(f'{d}/step_{name}.f16')
print(f'{name}: size {np.abs(a).mean():.3f}; in 16 bit {db(a, a.astype("<f2")):.1f} dB; controls: one point to the side {db(a, s):.1f}, the words in another order {db(a, b):.1f}')
p.stdin.close()
if not (np.isfinite(a).all() and db(a, a.astype('<f2')) > 60 and db(a, s) < 20): sys.exit('FAILED')

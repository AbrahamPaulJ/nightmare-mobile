"""Pictures of other shapes: one step of each, against the ggml engine's own numbers.  sizes_test.py GPU_STEPS ROWS_FILE REFERENCES FOLDER PARTS WxH...
REFERENCES/WxH holds what the engine's model saw and gave at its second step. The first size is a square that is known to be right: the others may be 4 dB worse."""
import os, subprocess, sys, time
import numpy as np
new, model, refs, tmp, parts = sys.argv[1:6]; sizes = sys.argv[6:]
channels, scale = (128, 16) if os.path.getsize(f'{refs}/{sizes[0]}/text.f32') == 512 * 7680 * 4 else (16, 8)
os.makedirs(tmp, exist_ok=True)
p = subprocess.Popen([new, f'model={model}', 'type=int8f32', 'prio=normal', 'sum=0.0625', f'parts={parts}', f'store={tmp}/ready.bin', 'seconds=7000'], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                     stderr=open(f'{tmp}/log', 'w'), text=True, bufsize=1)
def ask(x, t, text, w, h):
    x.tofile(f'{tmp}/x.f32'); t.tofile(f'{tmp}/t.f32'); text.tofile(f'{tmp}/text.f32'); open(f'{tmp}/x.shape', 'w').write(f'{w} {h} {channels}\n')
    p.stdin.write(f'dit {tmp}\n'); a = p.stdout.readline().strip()
    if not a.startswith('done'): print(open(f'{tmp}/log').read()[-3000:]); sys.exit(f'FAILED: "{a}"')
    return np.fromfile(f'{tmp}/out.f32', '<f4').astype('f8')
db = lambda want, got: 10 * np.log10((want ** 2).sum() / ((want - got) ** 2).sum())
print(p.stdout.readline().strip(), flush=True)
least, bad = None, 0
for s in sizes:
    w, h = (int(v) // scale for v in s.split('x')); r = lambda n: np.fromfile(f'{refs}/{s}/{n}.f32', '<f4')
    x, t, text, want = r('latent.1'), r('timestep.1')[:1], r('text'), r('output.1').astype('f8'); t0 = time.time()
    assert x.size == want.size == w * h * channels, (s, x.size, want.size)
    got = ask(x, t, text, w, h); d = db(want, got); side = db(want, np.roll(got, 1))
    if least is None: least = d - 4
    good = d > least and side < least; bad += not good
    print('ok    ' if good else 'FAILED', f'{s}: {d:.1f} dB against the engine, at least {least:.1f}; control, one point to the side: {side:.1f} dB; {time.time() - t0:.0f} s', flush=True)
    if s == sizes[1]:  # a control: the same numbers, taken for a picture lying down
        d = db(want, ask(x, t, text, h, w)); good = d < least; bad += not good
        print('ok    ' if good else 'FAILED', f'control, {s} taken for {h * scale}x{w * scale}: {d:.1f} dB', flush=True)
sys.exit(1 if bad else 0)

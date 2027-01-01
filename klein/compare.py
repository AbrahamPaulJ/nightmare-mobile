"""compare.py <dir>: <dir>/<kind>/<n>.png and its first step and last latent, everything against f16. All drawn by the same small decoder."""
import pathlib, sys
import numpy as np
from PIL import Image, ImageDraw
d = pathlib.Path(sys.argv[1]); kinds = [k for k in ('f16', 'w8a8', 'fp8', 'fp8-w8a8') if (d / k).is_dir()]
db = lambda a, b: 10 * np.log10((a ** 2).sum() / max(((a - b) ** 2).sum(), 1e-30))
num = lambda k, n, f: np.fromfile(d / k / f'tap{n}' / f, '<f4').astype(np.float64)
pic = lambda k, n: Image.open(d / k / f'{n}.png').convert('RGB')
ns = sorted(p.stem for p in (d / 'f16').glob('*.png'))
s = 640; sheet = Image.new('RGB', (s * len(kinds), (s + 24) * len(ns)), 'white'); g = ImageDraw.Draw(sheet)
for r, n in enumerate(ns):
    A = np.asarray(pic('f16', n), np.float64)
    for c, k in enumerate(kinds):
        if not (d / k / f'{n}.png').exists(): print(f'picture {n} {k}: MISSING'); continue
        sheet.paste(pic(k, n).resize((s, s), Image.LANCZOS), (c * s, r * (s + 24) + 24)); g.text((c * s + 6, r * (s + 24) + 6), f'{n} {k}', fill='black')
        if k == 'f16': continue
        same = all((num(k, n, f) == num('f16', n, f)).all() for f in ('latent.f32', 'text.f32', 'timestep.f32'))
        B = np.asarray(pic(k, n), np.float64)
        print(f'picture {n} {k:8}: same start {same}, first step {db(num("f16", n, "output.f32"), num(k, n, "output.f32")):5.1f} dB, last latent {db(num("f16", n, "final.f32"), num(k, n, "final.f32")):5.1f} dB, picture {10 * np.log10(255 ** 2 / max(((A - B) ** 2).mean(), 1e-9)):5.1f} dB')
sheet.save(d / 'sheet.png')

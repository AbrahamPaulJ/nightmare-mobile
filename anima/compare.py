"""compare.py <dir>: <dir>/<kind>/<n>.png and <dir>/<kind>/tap<n>/output.f32, everything against f16."""
import pathlib, sys
import numpy as np
from PIL import Image, ImageDraw
d = pathlib.Path(sys.argv[1]); kinds = [k for k in ('f16', 'bf16', 'q8_0', 'w8', 'w8a8') if (d / k).is_dir()]
db = lambda a, b: 10 * np.log10((a ** 2).sum() / max(((a - b) ** 2).sum(), 1e-30))
ns = sorted(p.stem for p in (d / 'f16').glob('*.png'))
for n in ns:
    A = np.asarray(Image.open(d / 'f16' / f'{n}.png').convert('RGB'), np.float64); ta = np.fromfile(d / 'f16' / f'tap{n}' / 'output.f32', '<f4').astype(np.float64)
    for k in kinds[1:]:
        B = np.asarray(Image.open(d / k / f'{n}.png').convert('RGB'), np.float64); tb = np.fromfile(d / k / f'tap{n}' / 'output.f32', '<f4').astype(np.float64)
        print(f'picture {n} {k:5}: first step {db(ta, tb):5.1f} dB, picture {10 * np.log10(255 ** 2 / max(((A - B) ** 2).mean(), 1e-9)):5.1f} dB')
s = 640; sheet = Image.new('RGB', (s * len(kinds), (s + 24) * len(ns)), 'white'); g = ImageDraw.Draw(sheet)
for r, n in enumerate(ns):
    for c, k in enumerate(kinds):
        sheet.paste(Image.open(d / k / f'{n}.png').convert('RGB').resize((s, s), Image.LANCZOS), (c * s, r * (s + 24) + 24)); g.text((c * s + 6, r * (s + 24) + 6), f'{n} {k}', fill='black')
sheet.save(d / 'sheet.png')

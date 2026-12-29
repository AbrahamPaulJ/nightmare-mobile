"""pictures.py W H FOLDER: a start picture, a hole on whole latent cells, and a shaded coloured body on black, all drawn here."""
import sys
import numpy as np
from PIL import Image
W, H, out = int(sys.argv[1]), int(sys.argv[2]), sys.argv[3]
y, x = np.mgrid[0:H, 0:W].astype('f4'); u, v = x / W, y / H
wall = np.stack([200 - 60 * v, 180 - 40 * u, 150 + 40 * v], 2)
floor = np.stack([120 + 30 * np.sin(u * 40), 90 + 20 * np.sin(u * 40), 60 + 0 * u], 2)
scene = np.where((v > .7)[..., None], floor, wall)
window = (u > .08) & (u < .3) & (v > .12) & (v < .45); scene[window] = (170, 215, 245)
mask = np.zeros((H, W), 'u1'); mask[H // 8 // 16 * 16:H * 15 // 16 // 16 * 16, W // 4 // 16 * 16:W * 3 // 4 // 16 * 16] = 255
body = np.zeros((H, W, 3), 'f4')
def limb(a, b, r, c):  # a capsule lit from the front
    a, b = np.array(a) * (W, H), np.array(b) * (W, H); d = b - a; r = r * H
    t = np.clip(((x - a[0]) * d[0] + (y - a[1]) * d[1]) / max(d @ d, 1e-6), 0, 1)
    q = np.hypot(x - a[0] - t * d[0], y - a[1] - t * d[1]) / r
    on = q < 1; body[on] = (np.array(c, 'f4') * (.35 + .65 * np.sqrt(np.clip(1 - q[on] ** 2, 0, 1)))[:, None])
limb((.45, .55), (.43, .72), .035, (60, 90, 230)); limb((.43, .72), (.43, .9), .028, (80, 60, 200))
limb((.55, .55), (.57, .72), .035, (60, 200, 230)); limb((.57, .72), (.57, .9), .028, (60, 230, 160))
limb((.5, .33), (.5, .54), .07, (220, 60, 60))
limb((.41, .32), (.34, .44), .024, (230, 150, 40)); limb((.34, .44), (.4, .54), .02, (230, 220, 60))
limb((.59, .32), (.66, .22), .024, (120, 230, 60)); limb((.66, .22), (.62, .13), .02, (60, 230, 60))
limb((.5, .19), (.5, .22), .045, (230, 80, 200))
for n, p, k in (('scene', scene.clip(0, 255).astype('u1'), 'ppm'), ('body', body.clip(0, 255).astype('u1'), 'ppm'), ('mask', mask, 'pgm')):
    i = Image.fromarray(p); i.save(f'{out}/{n}.png'); i.save(f'{out}/{n}.{k}')

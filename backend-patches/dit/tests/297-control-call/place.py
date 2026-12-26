"""place.py depth PLACE.png OUT.png       the depth of the empty place (Depth Anything V2 Small, Apache-2.0), near is bright
place.py shot NAME PLACE.png DEPTH.png   NAME-place.ppm, NAME-depth.ppm, NAME-mask.pgm: one crop of the place and its figures
place.py look OUT.jpg SEED...            the sheet, and what changed outside the masks
Every figure stands in the PLACE's own coordinates, so each crop shows it where the wide picture has it."""
import sys
import numpy as np
from PIL import Image, ImageChops, ImageDraw, ImageFilter
W, H = 1216, 832
# name: crop in the place (left, top, width), the picture's size, the figures in it (x of the feet, y of the feet, height, pose)
SHOTS = {'wide': ((0, 0, 1216), (1216, 832), [(250, 770, 500, 'stand'), (620, 760, 490, 'wave'), (960, 775, 500, 'reach')]),
         'medium': ((430, 150, 660), (1024, 1024), [(620, 760, 490, 'reach'), (930, 765, 490, 'stand')]),
         'close': ((505, 245, 240), (832, 1216), [(625, 760, 490, 'wave')])}
# hands and elbows in head-to-foot units from the feet's middle, y up
ARMS = {'stand': [((-.13, .62), (-.12, .47)), ((.13, .62), (.12, .47))], 'wave': [((-.13, .62), (-.12, .47)), ((.17, .79), (.19, .98))],
        'reach': [((-.13, .62), (-.12, .47)), ((.14, .68), (.29, .70))]}
def figure(size, at, scale, fx, fy, h, pose):
    m = Image.new('L', size, 0); d = ImageDraw.Draw(m)
    q = lambda x, y: ((fx + x * h - at[0]) * scale, (fy - y * h - at[1]) * scale); u = h * scale
    def limb(a, b, r):
        a, b, r = q(*a), q(*b), r * u; d.line([a, b], fill=255, width=max(1, int(2 * r)))
        for x, y in (a, b): d.ellipse([x - r, y - r, x + r, y + r], fill=255)
    x, y = q(0, .93); d.ellipse([x - .052 * u, y - .07 * u, x + .052 * u, y + .07 * u], fill=255); limb((0, .82), (0, .88), .025)
    d.polygon([q(-.105, .81), q(.105, .81), q(.075, .62), q(.09, .5), q(-.09, .5), q(-.075, .62)], fill=255)
    for s, (elbow, hand) in zip((-1, 1), ARMS[pose]): limb((s * .095, .795), elbow, .028); limb(elbow, hand, .022)
    for s in (-1, 1): limb((s * .05, .5), (s * .055, .27), .042); limb((s * .055, .27), (s * .06, .03), .03); limb((s * .06, .02), (s * .09, .012), .02)
    return m
def shot(name, place, depth):
    (x, y, w), size, people = SHOTS[name]; s = size[0] / w; box = (x, y, x + w, y + round(size[1] / s)); assert box[2] <= W and box[3] <= H, box
    Image.open(place).convert('RGB').resize(size, Image.LANCZOS, box).save(f'{name}-place.ppm')
    full = Image.open(depth).convert('L'); z = full.resize(size, Image.BICUBIC, box); mask = Image.new('L', size, 0)
    for fx, fy, h, pose in people:
        m = figure(size, (x, y), s, fx, fy, h, pose); near = min(250, full.getpixel((fx, min(H - 1, fy))) + 12)
        z.paste(near, (0, 0), m); r = int(.03 * h * s) | 1   # room for hair and clothes round the bare figure
        mask = ImageChops.lighter(mask, m.filter(ImageFilter.GaussianBlur(r)).point(lambda v: 255 if v > 14 else 0))
    z.convert('RGB').save(f'{name}-depth.ppm'); mask.save(f'{name}-mask.pgm')
    n = np.asarray(mask) > 0; print(name, 'crop', box, 'enlarged x%.2f' % s, 'mask %.0f %%' % (100 * n.mean()))
def look(out, seeds):
    rows = []
    for name in SHOTS:
        p = Image.open(f'{name}-place.ppm').convert('RGB'); m = np.asarray(Image.open(f'{name}-mask.pgm')) > 0; row = [p, Image.open(f'{name}-depth.ppm').convert('RGB')]
        sharp = lambda im: np.abs(np.asarray(im.convert('L').filter(ImageFilter.Kernel((3, 3), [0, 1, 0, 1, -4, 1, 0, 1, 0], 1, 128))).astype(int) - 128)[~m].mean()
        for s in seeds:
            g = Image.open(f'{name}-{s}.ppm').convert('RGB'); row.append(g); d = np.abs(np.asarray(g).astype(int) - np.asarray(p))[~m]
            print(f'{name} seed {s}: outside the masks the mean change is {d.mean():.2f} of 255, {100 * (d.max(1) > 40).mean():.1f} % of the pixels moved by more than 40; fine detail {sharp(p):.2f} in the crop, {sharp(g):.2f} drawn')
        rows.append([i.resize((int(i.width * 560 / i.height), 560), Image.LANCZOS) for i in row])
    sheet = Image.new('RGB', (max(sum(i.width + 8 for i in r) for r in rows), 568 * len(rows)), 'white')
    for k, r in enumerate(rows):
        x = 0
        for i in r: sheet.paste(i, (x, 568 * k)); x += i.width + 8
    sheet.save(out, quality=90)
if __name__ == '__main__':
    a = sys.argv[2:]
    if sys.argv[1] == 'depth':
        from transformers import pipeline
        d = np.asarray(pipeline('depth-estimation', model='depth-anything/Depth-Anything-V2-Small-hf')(Image.open(a[0]).convert('RGB'))['predicted_depth'].squeeze(), dtype=float)
        d = (d - d.min()) / (d.max() - d.min()); Image.fromarray((d * 235).astype('uint8')).resize((W, H), Image.BICUBIC).save(a[1])
    elif sys.argv[1] == 'shot': shot(*a)
    else: look(a[0], a[1:])

"""depth.py OUT W H: a plain depth picture: a floor, a wall and one standing figure with a raised arm. Near is bright."""
import sys
from PIL import Image, ImageDraw
out, w, h = sys.argv[1], int(sys.argv[2]), int(sys.argv[3])
im = Image.new('L', (w, h), 40); d = ImageDraw.Draw(im); u = h / 100
for y in range(int(h * .7), h): d.line([(0, y), (w, y)], fill=int(40 + 130 * (y - h * .7) / (h * .3)))
x = w / 2
d.ellipse([x - 7 * u, 14 * u, x + 7 * u, 30 * u], fill=200)
d.rounded_rectangle([x - 9 * u, 31 * u, x + 9 * u, 60 * u], int(5 * u), fill=195)
for s in (-1, 1): d.line([(x + s * 4 * u, 58 * u), (x + s * 7 * u, 90 * u)], fill=195, width=int(7 * u))
d.line([(x + 8 * u, 34 * u), (x + 24 * u, 16 * u)], fill=200, width=int(5 * u)); d.line([(x - 8 * u, 34 * u), (x - 14 * u, 58 * u)], fill=190, width=int(5 * u))
im.convert("RGB").save(out)   # the tool takes no picture of one channel

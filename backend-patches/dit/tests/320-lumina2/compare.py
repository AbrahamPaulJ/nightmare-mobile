import sys, numpy as np
from PIL import Image
W = sys.argv[1]; rd = lambda n: np.asarray(Image.open('%s/%s.png' % (W, n)).convert('RGB')).astype('f8'); bad = 0
def db(a, b): e = ((rd(a) - rd(b)) ** 2).mean(); return 99. if e == 0 else 10 * np.log10(255 ** 2 / e)
for a, b, least, most in (('our-cfg', 'ref-cfg', 30, 99), ('our-half', 'ref-half', 30, 99), ('our-plain', 'ref-plain', 30, 99), ('our-otherseed', 'ref-cfg', 0, 20), ('our-half', 'ref-cfg', 0, 29.9),
                          ('our-q8', 'ref-cfg', 22, 99), ('our-q4', 'ref-cfg', 12, 99)):
    d = db(a, b); ok = least <= d <= most; bad += not ok; print('%s  %-14s against %-10s %.1f dB (wanted %s to %s)' % ('OK ' if ok else 'BAD', a, b, d, least, most))
sys.exit(bad > 0)

import os, sys, numpy as np
from PIL import Image
W = sys.argv[1]; rd = lambda n: np.asarray(Image.open('%s/%s.png' % (W, n)).convert('RGB')).astype('f8'); bad = 0
def db(a, b): e = ((rd(a) - rd(b)) ** 2).mean(); return 99. if e == 0 else 10 * np.log10(255 ** 2 / e)
for a, least, most in (('our-cfg', 45, 99), ('our-otherseed', 0, 25), ('our-q8', 25, 99), ('our-q4', 12, 99), ('emu16', 30, 99), ('emu8', 20, 99)):
    if not os.path.exists('%s/%s.png' % (W, a)): print('BAD  %-14s no picture' % a); bad += 1; continue
    d = db(a, 'ref-cfg'); ok = least <= d <= most; bad += not ok; print('%s  %-14s against the reference %.1f dB (wanted %s to %s)' % ('OK ' if ok else 'BAD', a, d, least, most))
broke = os.path.exists(W + '/emu16old.broken'); bad += not broke; print('%s  emu16old, without the division by token, %s' % (('OK ', 'breaks as it must') if broke else ('BAD', 'did not break')))
sys.exit(bad > 0)

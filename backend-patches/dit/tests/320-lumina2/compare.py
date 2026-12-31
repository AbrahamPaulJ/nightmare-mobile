import os, sys, numpy as np
from PIL import Image
# the error as a share of the reference's own variance: decibels flatter a dark picture (another seed's had 26.5 dB)
W = sys.argv[1]; rd = lambda n: np.asarray(Image.open('%s/%s.png' % (W, n)).convert('RGB')).astype('f8'); bad = 0; r = rd('ref-cfg')
for a, least, most in (('our-cfg', 0, 1), ('our-otherseed', 50, 999), ('our-q8', 0, 10), ('our-q4', 0, 60), ('emu16', 0, 1), ('k8', 0, 15), ('k8dit', 0, 999), ('k8nr', 0, 999), ('k4', 0, 60), ('k4turn', 0, 999)):
    if not os.path.exists('%s/%s.png' % (W, a)): print('BAD  %-14s no picture' % a); bad += 1; continue
    x = rd(a); e = ((x - r) ** 2).mean(); p = 100 * e / r.var(); ok = least <= p <= most; bad += not ok
    print('%s  %-14s error %.1f %% of the reference (wanted %s to %s), %.1f dB, correlation %.4f' % ('OK ' if ok else 'BAD', a, p, least, most, 10 * np.log10(255 ** 2 / max(e, 1e-9)), np.corrcoef(x.ravel(), r.ravel())[0, 1]))
if os.path.exists(W + '/ref-cfg-30.png'):
    r = rd('ref-cfg-30')
    for a in ('emu16-30', 'k8-30', 'k4-30', 'half-30'):
        if os.path.exists('%s/%s.png' % (W, a)): x = rd(a); print('     %-14s 30 steps: error %.1f %%, correlation %.4f' % (a, 100 * ((x - r) ** 2).mean() / r.var(), np.corrcoef(x.ravel(), r.ravel())[0, 1]))
broke = os.path.exists(W + '/emu16old.broken'); bad += not broke; print('%s  emu16old, without the division by token, %s' % (('OK ', 'breaks as it must') if broke else ('BAD', 'did not break')))
sys.exit(bad > 0)

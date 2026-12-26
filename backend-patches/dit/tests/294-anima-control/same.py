"""same.py A.png B.png ...: every picture has the pixels of the first; one named -X must differ from it."""
import sys
import numpy as np
from PIL import Image
r = lambda p: np.asarray(Image.open(p).convert('RGB')).astype(int)
a = r(sys.argv[1]); bad = 0
for p in sys.argv[2:]:
    d = np.abs(r(p.lstrip('-')) - a); same = not d.any(); good = same != p.startswith('-'); bad += not good
    print(f"{p.lstrip('-')}: {'the same pixels' if same else 'mean difference %.3f' % d.mean()} {'OK' if good else 'WRONG'}")
sys.exit(bad != 0)

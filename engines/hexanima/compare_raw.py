"""Compare two raw fp32 files: python compare_raw.py A.bin B.bin  ->  max abs, relative L2 error, PSNR (peak = max |B|).
--min-psnr N: exit 1 below N dB, or on a NaN."""
import sys

import numpy as np

a = np.fromfile(sys.argv[1], dtype=np.float32)
b = np.fromfile(sys.argv[2], dtype=np.float32)
print("elements: %d vs %d" % (a.size, b.size))
if a.size != b.size:
    sys.exit("size mismatch")
d = a.astype(np.float64) - b.astype(np.float64)
mse = float(np.mean(d * d))
peak = float(np.max(np.abs(b)))
rel = float(np.linalg.norm(d) / max(np.linalg.norm(b.astype(np.float64)), 1e-12))
psnr = 99.0 if mse == 0 else 10 * np.log10(peak * peak / mse)
print("max abs diff %.5f, relative L2 %.5f, PSNR %.2f dB (peak %.3f)" % (float(np.max(np.abs(d))), rel, psnr, peak))
# "not >=": a NaN fails too.
if "--min-psnr" in sys.argv and not psnr >= float(sys.argv[sys.argv.index("--min-psnr") + 1]):
    sys.exit("PSNR %.2f dB is under the limit" % psnr)

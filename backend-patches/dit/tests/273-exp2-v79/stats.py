"""stats.py <file>: the error the carry adds to an attention's output, by op size, as a share of the output (root of the summed squares)."""
import sys, collections, math
g = collections.defaultdict(lambda: [0.0] * 5); one = collections.defaultdict(lambda: [0.0] * 3)
for l in open(sys.argv[1]):
    p = l.strip().split("|")
    if len(p) != 9: continue
    v = [float(x) for x in p[4:9]]
    for i in range(5): g[tuple(map(int, p[1:4]))][i] += v[i]
for (nq, nk, bc), (o, n, s, t, c) in sorted(g.items()):
    print(f"queries {nq} keys {nk} in blocks of {bc}: old {math.sqrt(o / s):.5f}  fixed {math.sqrt(n / s):.5f}  of the output; the old carry {t / max(c, 1):+.4f} too much on average")

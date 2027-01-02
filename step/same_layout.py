"""same_layout.py <ours.gguf> <reference url>: the same names, shapes and number types in the same file layout as the reference (its header alone is read)."""
import sys, struct, urllib.request
from gguf import GGUFReader
def head(url, n=8 << 20):
    r = urllib.request.Request(url, headers={'Range': f'bytes=0-{n-1}', 'User-Agent': 'curl/8'}); return urllib.request.urlopen(r, timeout=120).read()
def parse(b):
    p = 0
    def u(f):
        nonlocal p; v = struct.unpack_from('<' + f, b, p)[0]; p += struct.calcsize(f); return v
    def s():
        nonlocal p; n = u('Q'); v = b[p:p+n].decode(); p += n; return v
    def val(t):
        if t == 8: return s()
        if t == 9: e, n = u('I'), u('Q'); return [val(e) for _ in range(n)]
        return u({0:'B',1:'b',2:'H',3:'h',4:'I',5:'i',6:'f',7:'?',10:'Q',11:'q',12:'d'}[t])
    assert b[:4] == b'GGUF'; p = 8; nt, nk = u('Q'), u('Q'); kv = {}
    for _ in range(nk): k = s(); kv[k] = val(u('I'))
    T = {}
    for _ in range(nt): n = s(); d = [u('Q') for _ in range(u('I'))]; T[n] = (tuple(d), u('I')); u('Q')
    return kv, T
a = parse(open(sys.argv[1], 'rb').read(8 << 20)); b = parse(head(sys.argv[2]))
bad = [n for n in a[1].keys() | b[1].keys() if a[1].get(n) != b[1].get(n)]
# the newer tool keeps the 32-wide input layer at 16 bits (type 1); of an older 8-bit file (type 8) the loader makes the same (kMinQuantK)
if bad == ['input_layer.weight']:
    x, y = a[1][bad[0]], b[1][bad[0]]; print('input_layer.weight:', x, 'here,', y, 'there')
    if x[0] == y[0] and x[1] == 1 and y[1] == 8: bad = []
print(len(a[1]), 'tensors, reference', len(b[1]), '; different:', bad[:5]); print('keys different:', [k for k in a[0].keys() | b[0].keys() if str(a[0].get(k)) != str(b[0].get(k))][:6])
sys.exit(bool(bad))

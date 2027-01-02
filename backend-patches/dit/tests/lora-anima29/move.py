"""move.py <in> <out>: an Anima 2B LoRA's block numbers moved for Anima 2.9B, the same table as LoraAnima29.kt (#261). Header only."""
import json, re, struct, sys
PLACES = [0, 1, 3, 4, 6, 7, 9, 10, 12, 13, 15, 16, 18, 19, 20, 22, 23, 25, 26, 28, 29, 31, 32, 34, 35, 37, 38, 39]
B = re.compile(r'(?<![A-Za-z])blocks([._])(\d+)(?=[._])')
def moved(k):
    m = B.search(k)
    if not m or 'llm_adapter' in k[:m.start()] or int(m[2]) >= len(PLACES): return k
    return k[:m.start()] + 'blocks' + m[1] + str(PLACES[int(m[2])]) + k[m.end():]
if __name__ == '__main__':
    d = open(sys.argv[1], 'rb').read(); n = struct.unpack('<Q', d[:8])[0]; h = json.loads(d[8:8 + n])
    new = {moved(k): v for k, v in h.items()}
    assert len(new) == len(h)
    j = json.dumps(new).encode(); j += b' ' * (-len(j) % 8)
    open(sys.argv[2], 'wb').write(struct.pack('<Q', len(j)) + j + d[8 + n:])
    print('moved', sum(k != moved(k) for k in h), 'of', len(h))

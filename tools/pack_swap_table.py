"""The character table behind Character swap, in the form the app reads, and back.
  python tools/pack_swap_table.py pack <table.tsvz> <table.nmsw>
  python tools/pack_swap_table.py back <table.nmsw>  > <text>       the text again, byte for byte
  python tools/pack_swap_table.py hash <table.nmsw or .tsvz>        the sha256 of its text
The text (app/src/test/resources/charswap/table.tsvz, gzipped) has a line per character: tag, more name words, words about them, picture count,
sex, series, looks. The words about them are 9 of its 12 MB, alphabetical and each once, so they are kept the other way round: each word, and
whose it is. That packs to less than half, and it is what the app looks things up in (vlm/SwapNames.kt reads it).
All numbers big-endian; "number" is 7 bits a byte, lowest first, the high bit set while more follow:
  "NMSW", rows (4 bytes)
  the five short columns, one after the other, a line each   (its length in 4 bytes, then the text)
  the looks' own words, the commonest first                  (the same)
  how many looks each row has (a byte each); of every look in order its place among those words: all low bytes, then all high bytes
  the words about them, alphabetical                         (length, text)
  in how many rows each stands (a number each)
  words in more than an eighth of the rows: a bit per row, lowest first; then the others: the rows skipped before each of theirs (a number)
"""
import collections, gzip, hashlib, io, struct, sys

MAGIC = b'NMSW'


def number(n, out):
    while n > 127:
        out.append(n & 127 | 128); n >>= 7
    out.append(n)


def text(lines):
    b = '\n'.join(lines).encode('ascii')
    return struct.pack('>i', len(b)) + b


def pack(raw):
    rows = [l.split('\t') for l in raw.decode('ascii').split('\n')]
    n = len(rows)
    if {len(r) for r in rows} != {7}: sys.exit('STOPPED: a line without 7 fields')
    out = bytearray(MAGIC + struct.pack('>i', n)) + text([r[c] for c in (0, 1, 3, 4, 5) for r in rows])
    looks = [r[6].split(',') if r[6] else [] for r in rows]
    much = collections.Counter(w for l in looks for w in l)
    names = sorted(much, key=lambda w: (-much[w], w))
    place = {w: i for i, w in enumerate(names)}
    if len(names) > 65536 or max(map(len, looks)) > 255: sys.exit('STOPPED: more looks than the form holds')
    order = [place[w] for l in looks for w in l]
    out += text(names) + bytes(map(len, looks)) + bytes(i & 255 for i in order) + bytes(i >> 8 for i in order)
    whose = collections.defaultdict(list)
    for i, r in enumerate(rows):
        for w in r[2].split(' ') if r[2] else []: whose[w].append(i)
    words = sorted(whose)
    out += text(words)
    for w in words: number(len(whose[w]), out)
    often = [w for w in words if len(whose[w]) * 8 > n]
    for w in often:
        bits = bytearray((n + 7) // 8)
        for i in whose[w]: bits[i >> 3] |= 1 << (i & 7)
        out += bits
    for w in words:
        if len(whose[w]) * 8 > n: continue
        last = -1
        for i in whose[w]: number(i - last - 1, out); last = i
    # ⚠ The proof stands here, not in a test alone: a line the form cannot hold (words out of order, one twice) ends the packing.
    if back(bytes(out)) != raw: sys.exit('STOPPED: the text does not come back the same')
    return bytes(out)


def back(b):
    """The text of a packed table. Raises on anything left over or missing."""
    f = io.BytesIO(b)

    def take(k):
        x = f.read(k)
        if len(x) != k: raise ValueError('the table ends early')
        return x

    def lines(): return take(struct.unpack('>i', take(4))[0]).decode('ascii').split('\n')

    def num():
        v = s = 0
        while True:
            x = take(1)[0]; v |= (x & 127) << s; s += 7
            if x < 128: return v

    if take(4) != MAGIC: raise ValueError('not a packed table')
    n = struct.unpack('>i', take(4))[0]
    col = lines()
    if len(col) != 5 * n: raise ValueError('not five columns')
    names, many = lines(), take(n)
    low = take(sum(many)); high = take(sum(many))
    looks, at = [], 0
    for m in many:
        looks.append(','.join(names[low[i] | high[i] << 8] for i in range(at, at + m))); at += m
    words = lines(); counts = [num() for _ in words]
    about = [[] for _ in range(n)]
    held = {}
    for w, c in zip(words, counts):
        if c * 8 > n:
            bits = take((n + 7) // 8); held[w] = [i for i in range(n) if bits[i >> 3] >> (i & 7) & 1]
            if len(held[w]) != c: raise ValueError(f'{w}: another count')
    for w, c in zip(words, counts):
        if c * 8 <= n:
            last, own = -1, []
            for _ in range(c): last += num() + 1; own.append(last)
            held[w] = own
        for i in held[w]: about[i].append(w)
    if f.read(1): raise ValueError('something follows the table')
    return '\n'.join('\t'.join((col[i], col[n + i], ' '.join(about[i]), col[2 * n + i], col[3 * n + i], col[4 * n + i], looks[i])) for i in range(n)).encode('ascii')


def plain(file_bytes):
    """The text in either form of the file, both gzipped."""
    b = gzip.decompress(file_bytes)
    return back(b) if b[:4] == MAGIC else b


if __name__ == '__main__':
    do, src = sys.argv[1:3]
    data = open(src, 'rb').read()
    if do == 'pack':
        raw = plain(data); new = gzip.compress(pack(raw), 9, mtime=0)
        open(sys.argv[3], 'wb').write(new)
        print(f'{len(data):,} to {len(new):,} bytes; the text comes back the same, sha256 {hashlib.sha256(raw).hexdigest()}')
    elif do == 'back': sys.stdout.buffer.write(plain(data))
    elif do == 'hash': print(hashlib.sha256(plain(data)).hexdigest())
    else: sys.exit(__doc__)

"""MOSS-Image SFT's transformer as a Q8_0 GGUF, straight from OpenMOSS-Team/MOSS-Image-SFT's own BF16 weights (Apache-2.0).

The 252 matrices of the 42 blocks become Q8_0; everything else stays F16 (rope.bands F32), as in the GGUF our 8 Gen 1 route was
tried with. Nothing is kept on disk but the output, and one tensor at a time in memory. The same bytes every time: [Q8] is also a
readable, seekable file over the network, so an upload needs no copy of the model.

  python make_q8.py write OUT.gguf          the file and its sha256
  python make_q8.py compare OUT.gguf URL    each tensor against another GGUF of the same model
"""
import hashlib, io, json, struct, sys, time, urllib.request
import numpy as np

REPO, REV = "OpenMOSS-Team/MOSS-Image-SFT", "f972bd4b4b9e3852133cc5da954d87bc32cd8fb9"
BASE = f"https://huggingface.co/{REPO}/resolve/{REV}/transformer/"
F32, F16, Q8_0, ALIGN = 0, 1, 8, 32
KV = [("general.architecture", "moss_image"), ("general.name", "MOSS-Image-SFT Q8_0"), ("general.license", "apache-2.0"),
      ("general.source.url", f"https://huggingface.co/{REPO}/tree/{REV}"), ("general.quantization_version", 2), ("general.file_type", 7)]


def get(url, a=None, b=None):
    for k in range(6):
        try:
            h = {} if a is None else {"Range": f"bytes={a}-{b - 1}"}
            r = urllib.request.urlopen(urllib.request.Request(url, headers=h), timeout=120).read()
            if a is None or len(r) == b - a:
                return r
            why = f"{len(r)} of {b - a} bytes"
        except OSError as e:
            why = str(e)
        time.sleep(2 ** k)
    raise IOError(f"{url}: {why}")


def q8_0(x):
    """ggml's quantize_row_q8_0_ref: blocks of 32, scale = largest magnitude / 127 as F16, halves rounded away from zero."""
    x = x.reshape(-1, 32)
    d = np.abs(x).max(1, keepdims=True) / np.float32(127)
    inv = np.divide(np.float32(1), d, out=np.zeros_like(d), where=d != 0)
    v = x * inv
    out = np.empty((x.shape[0], 34), np.uint8)
    out[:, :2] = d.astype("<f2").view(np.uint8)
    out[:, 2:] = np.trunc(v + np.copysign(np.float32(0.5), v)).astype(np.int8).view(np.uint8)
    return out.tobytes()


def nbytes(shape, t):
    n = int(np.prod(shape))
    return n // 32 * 34 if t == Q8_0 else n * (2 if t == F16 else 4)


class Q8(io.RawIOBase):
    def __init__(self):
        src = {}
        for f in sorted(set(json.loads(get(BASE + "diffusion_pytorch_model.safetensors.index.json"))["weight_map"].values())):
            n = struct.unpack("<Q", get(BASE + f, 0, 8))[0]
            for k, v in json.loads(get(BASE + f, 8, 8 + n)).items():
                if k != "__metadata__":
                    src[k] = (BASE + f, v["dtype"], v["shape"], 8 + n + v["data_offsets"][0], 8 + n + v["data_offsets"][1])
        self.t, off, info = [], 0, b""
        for k in sorted(src):
            url, dt, shape, a, b = src[k]
            t = F32 if dt == "F32" else Q8_0 if k.startswith("layers.") and ".proj." in k else F16
            assert dt in ("F32", "BF16") and (t != Q8_0 or shape[-1] % 32 == 0), (k, dt, shape)
            info += struct.pack("<Q", len(k)) + k.encode() + struct.pack("<I", len(shape))
            info += b"".join(struct.pack("<Q", s) for s in reversed(shape)) + struct.pack("<IQ", t, off)
            size = nbytes(shape, t)
            self.t.append((k, url, dt, a, b, t, off, size))
            off += (size + ALIGN - 1) // ALIGN * ALIGN
        s = lambda v: struct.pack("<Q", len(v.encode())) + v.encode()
        kv = b"".join(s(k) + (struct.pack("<I", 8) + s(v) if isinstance(v, str) else struct.pack("<II", 4, v)) for k, v in KV)
        h = b"GGUF" + struct.pack("<IQQ", 3, len(self.t), len(KV)) + kv + info
        self.head = h + b"\0" * (-len(h) % ALIGN)
        self.size, self.pos, self.last = len(self.head) + off, 0, (None, b"")

    def tensor(self, i):
        if self.last[0] != i:
            k, url, dt, a, b, t, _, size = self.t[i]
            self.last = (None, b"")
            raw, out = get(url, a, b), bytearray()
            if dt == "BF16":
                for p in range(0, len(raw), 4 << 20):  # 2M values at a time: a whole matrix as floats took 900 MB
                    x = (np.frombuffer(raw[p:p + (4 << 20)], "<u2").astype("<u4") << 16).view("<f4")
                    assert np.isfinite(x).all(), k
                    out += q8_0(x) if t == Q8_0 else x.astype("<f2").tobytes()
            else:
                out += raw
            assert len(out) == size, k
            self.last = (i, bytes(out + b"\0" * (-size % ALIGN)))
        return self.last[1]

    def readable(self): return True
    def seekable(self): return True
    def tell(self): return self.pos

    def seek(self, o, w=0):
        self.pos = o if w == 0 else self.pos + o if w == 1 else self.size + o
        return self.pos

    def read(self, n=-1):
        end = self.size if n is None or n < 0 else min(self.size, self.pos + n)
        out = []
        while self.pos < end:
            if self.pos < len(self.head):
                c = self.head[self.pos:end]
            else:
                p = self.pos - len(self.head)
                lo, hi = 0, len(self.t)
                while hi - lo > 1:
                    m = (lo + hi) // 2
                    lo, hi = (m, hi) if self.t[m][6] <= p else (lo, m)
                c = self.tensor(lo)[p - self.t[lo][6]:][:end - self.pos]
            out.append(c)
            self.pos += len(c)
        return b"".join(out)


def tensors(read):
    """{name: (type, absolute start, bytes)} of a GGUF, `read(a, b)` giving its bytes."""
    b, p = read(0, 1 << 20), 4
    def u(f):
        nonlocal p
        v = struct.unpack_from("<" + f, b, p)[0]; p += struct.calcsize("<" + f); return v
    def s():
        nonlocal p
        n = u("Q"); v = b[p:p + n].decode(); p += n; return v
    assert b[:4] == b"GGUF" and u("I") == 3
    nt, nk = u("Q"), u("Q")
    for _ in range(nk):
        s(); t = u("I"); s() if t == 8 else u({4: "I", 5: "i", 6: "f", 7: "?", 10: "Q"}[t])
    r = {}
    for _ in range(nt):
        k = s(); d = [u("Q") for _ in range(u("I"))]; t = u("I"); r[k] = (t, u("Q"), nbytes(d, t), d)
    start = (p + ALIGN - 1) // ALIGN * ALIGN
    return {k: (t, start + o, n, d) for k, (t, o, n, d) in r.items()}


def values(raw, t):
    if t != Q8_0:
        return np.frombuffer(raw, "<f2" if t == F16 else "<f4").astype("f4")
    b = np.frombuffer(raw, np.uint8).reshape(-1, 34)
    return (b[:, :2].copy().view("<f2").astype("f4") * b[:, 2:].view(np.int8)).ravel()


if __name__ == "__main__":
    if sys.argv[1] == "write":
        q, h, t0 = Q8(), hashlib.sha256(), time.time()
        with open(sys.argv[2], "wb") as f:
            while c := q.read(64 << 20):
                h.update(c); f.write(c)
        print(f"{q.size} bytes, sha256 {h.hexdigest()}, {len(q.t)} tensors, {time.time() - t0:.0f} s")
    else:
        f = open(sys.argv[2], "rb")
        def mine(a, b): f.seek(a); return f.read(b - a)
        A, B = tensors(mine), tensors(lambda a, b: get(sys.argv[3], a, b))
        assert {k: (v[0], v[3]) for k, v in A.items()} == {k: (v[0], v[3]) for k, v in B.items()}, "names, types or shapes differ"
        same = 0; worst = (0.0, "")
        for k in A:
            x, y = mine(A[k][1], A[k][1] + A[k][2]), get(sys.argv[3], B[k][1], B[k][1] + B[k][2])
            if x == y: same += 1; continue
            n = int((np.frombuffer(x, np.uint8) != np.frombuffer(y, np.uint8)).sum()); u, v = values(x, A[k][0]), values(y, B[k][0])
            e = float(np.sqrt(((u - v) ** 2).mean() / max(float((v ** 2).mean()), 1e-30))); worst = max(worst, (e, k))
            print(f"{k}: {n} of {len(x)} bytes differ, relative error {e:.2e}")
        print(f"{same} of {len(A)} tensors byte for byte the same; the largest relative error {worst[0]:.2e} {worst[1]}")
        assert worst[0] < 2e-3

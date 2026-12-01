#!/usr/bin/env python3
"""Fetch the parts of Qualcomm's QAIRT SDK the backend is compiled against, and nothing else.

The backend needs two folders of the SDK: the QNN headers (include/QNN, 2.8 MB) and the SampleApp
sources (examples/QNN/SampleApp/SampleApp, 0.5 MB), which CMake copies and patches with
backend/SampleApp.patch. The SDK zip is 2.4 GB. Qualcomm's download server honours HTTP range
requests, so this reads the zip's central directory and then only those members, about 3 MB in
all, and checks every file against the SHA-256 list committed beside this script.

    python3 backend/fetch_qairt.py                      # -> backend/3rdparty/qairt/<version>/
    python3 backend/fetch_qairt.py --zip v2.49.0.260730.zip   # from a zip already on disk
    python3 backend/fetch_qairt.py --app-headers         # also copy include/QNN for the app's libnmqnn.so

The files are Qualcomm's, under the SDK's own licence (LICENSE.pdf inside the SDK); they are fetched
at build time and never committed. The QNN runtime libraries are not fetched: the app downloads
QAIRT's runtime for the phone's own NPU at first run.

Standard library only (Python 3.8+).
"""
import argparse
import hashlib
import io
import os
import shutil
import sys
import urllib.request
import zipfile

VERSION = "2.49.0.260730"
URL = ("https://softwarecenter.qualcomm.com/api/download/software/sdks/"
       "Qualcomm_AI_Runtime_Community/All/{v}/v{v}.zip")
WANTED = ("include/QNN/", "examples/QNN/SampleApp/SampleApp/")
UA = {"User-Agent": "nightmare-backend-build/1"}


class HttpRangeFile(io.RawIOBase):
    """A read-only, seekable view of a remote file, one HTTP range request per 1 MiB block."""

    BLOCK = 1 << 20

    def __init__(self, url):
        req = urllib.request.Request(url, headers=dict(UA, Range="bytes=0-0"))
        with urllib.request.urlopen(req, timeout=60) as r:
            if r.status != 206:
                raise IOError(f"server ignored the range request (HTTP {r.status}); use --zip")
            self.size = int(r.headers["Content-Range"].rsplit("/", 1)[1])
            self.url = r.geturl()  # after the redirect
        self.pos = 0
        self.cache = {}
        self.requests = 0

    def readable(self):
        return True

    def seekable(self):
        return True

    def tell(self):
        return self.pos

    def seek(self, off, whence=io.SEEK_SET):
        base = {io.SEEK_SET: 0, io.SEEK_CUR: self.pos, io.SEEK_END: self.size}[whence]
        self.pos = max(0, base + off)
        return self.pos

    def _block(self, i):
        if i not in self.cache:
            lo = i * self.BLOCK
            hi = min(self.size, lo + self.BLOCK) - 1
            req = urllib.request.Request(self.url, headers=dict(UA, Range=f"bytes={lo}-{hi}"))
            with urllib.request.urlopen(req, timeout=120) as r:
                data = r.read()
            if len(data) != hi - lo + 1:
                raise IOError(f"short range read at {lo}: {len(data)} bytes")
            self.requests += 1
            if len(self.cache) > 64:
                self.cache.clear()
            self.cache[i] = data
        return self.cache[i]

    def read(self, n=-1):
        if n is None or n < 0:
            n = self.size - self.pos
        n = min(n, self.size - self.pos)
        out = bytearray()
        while n > 0:
            i, off = divmod(self.pos, self.BLOCK)
            chunk = self._block(i)[off:off + n]
            out += chunk
            self.pos += len(chunk)
            n -= len(chunk)
        return bytes(out)

    def readinto(self, b):
        data = self.read(len(b))
        b[:len(data)] = data
        return len(data)


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--version", default=VERSION)
    ap.add_argument("--zip", help="a QAIRT SDK zip already downloaded (skips the network)")
    ap.add_argument("--dest", default=os.path.join(here, "3rdparty", "qairt"))
    ap.add_argument("--app-headers", action="store_true",
                    help="also copy include/QNN to app/src/main/cpp/include/QNN (libnmqnn.so)")
    args = ap.parse_args()

    root = os.path.join(args.dest, args.version)
    manifest = os.path.join(here, f"qairt-{args.version}.sha256")
    expected = {}
    if os.path.exists(manifest):
        with open(manifest, encoding="utf-8") as f:
            for line in f:
                if line.strip() and not line.startswith("#"):
                    digest, rel = line.rstrip("\n").split("  ", 1)
                    expected[rel] = digest
    else:
        print(f"!! no {os.path.basename(manifest)}: files will not be verified", file=sys.stderr)

    stamp = os.path.join(root, ".nm-complete")
    if os.path.exists(stamp):
        print(f"ok      QAIRT {args.version} parts already in {root}")
    else:
        if args.zip:
            src = open(args.zip, "rb")
            print(f"reading {args.zip}")
        else:
            url = URL.format(v=args.version)
            print(f"reading the central directory of {url}")
            src = HttpRangeFile(url)
        with zipfile.ZipFile(src) as z:
            anchor = next((n for n in z.namelist() if n.endswith("/include/QNN/QnnTypes.h")), None)
            if anchor is None:
                sys.exit("!! this zip has no include/QNN/QnnTypes.h; is it a QAIRT SDK?")
            prefix = anchor[: -len("include/QNN/QnnTypes.h")]
            members = [i for i in z.infolist() if not i.is_dir()
                       and any(i.filename.startswith(prefix + w) for w in WANTED)]
            if os.path.isdir(root):
                shutil.rmtree(root)
            for info in members:
                rel = info.filename[len(prefix):]
                out = os.path.join(root, *rel.split("/"))
                os.makedirs(os.path.dirname(out), exist_ok=True)
                with z.open(info) as fi, open(out, "wb") as fo:
                    shutil.copyfileobj(fi, fo)
            got = len(members)
        if isinstance(src, HttpRangeFile):
            print(f"fetched {got} files in {src.requests} range requests")
        src.close()

        # Verify against the committed list: same set of files, same bytes.
        have = {}
        for d, _, files in os.walk(root):
            for fn in files:
                if fn.startswith(".nm-"):
                    continue
                p = os.path.join(d, fn)
                have[os.path.relpath(p, root).replace(os.sep, "/")] = sha256(p)
        if expected:
            bad = sorted(k for k in set(have) | set(expected) if have.get(k) != expected.get(k))
            if bad:
                shutil.rmtree(root)
                sys.exit("!! QAIRT files differ from " + os.path.basename(manifest) + ":\n  "
                         + "\n  ".join(bad[:20]))
            print(f"verified {len(have)} files against {os.path.basename(manifest)}")
        with open(stamp, "w") as f:
            f.write(args.version + "\n")

    if args.app_headers:
        app = os.path.join(os.path.dirname(here), "app", "src", "main", "cpp", "include", "QNN")
        if os.path.isdir(app):
            shutil.rmtree(app)
        shutil.copytree(os.path.join(root, "include", "QNN"), app)
        print(f"QNN headers -> {app}")
    print("QNN_SDK_ROOT=" + root.replace(os.sep, "/"))


if __name__ == "__main__":
    main()

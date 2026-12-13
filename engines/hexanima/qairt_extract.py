#!/usr/bin/env python3
"""Extract some folders of a QAIRT SDK zip from Qualcomm's public download server, without downloading the 2.6 GB zip.

    python3 qairt_extract.py VERSION OUTDIR PREFIX [PREFIX...]
    python3 qairt_extract.py 2.50.0.260828 /tmp/qairt include/QNN/ lib/aarch64-android/libQnnHtp.so

PREFIX is relative to the SDK root inside the zip (qairt/<VERSION>/). Files land in OUTDIR/<relative path>.
Uses HTTP range requests (the server honours them), the same trick as backend/fetch_qairt.py, which this reuses.
The files are Qualcomm's, under the SDK's own licence; nothing here is committed.
"""
import io
import os
import sys
import zipfile

here = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(here, "..", "..", "backend"))
import fetch_qairt  # noqa: E402

version, out = sys.argv[1], sys.argv[2]
prefixes = sys.argv[3:]
url = fetch_qairt.URL.format(v=version)
src = fetch_qairt.HttpRangeFile(url)
print("zip %s: %d bytes" % (url, src.size))
z = zipfile.ZipFile(io.BufferedReader(src, 1 << 20))
root = "qairt/%s/" % version
n = size = 0
for info in z.infolist():
    if info.is_dir() or not info.filename.startswith(root):
        continue
    rel = info.filename[len(root):]
    if not any(rel.startswith(p) for p in prefixes):
        continue
    dest = os.path.join(out, rel)
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    with open(dest, "wb") as f:
        f.write(z.read(info))
    n += 1
    size += info.file_size
print("extracted %d files, %d bytes, %d range requests" % (n, size, src.requests))
if n == 0:
    sys.exit("nothing matched " + " ".join(prefixes))

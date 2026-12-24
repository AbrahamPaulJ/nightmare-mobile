#!/usr/bin/env python3
"""Every engine DitEngine.kt pins is on BOTH of its hosts: the GitHub release and Hugging Face, same name, size and sha256.

    python tools/check_engine_sources.py [path/to/DitEngine.kt]

Exit 1 with a line per fault. Without the second host, a phone whose network blocks github.com cannot fetch a new engine, and every DiT
model stops on it (2026-12-24: a pin was one push from main with nothing on Hugging Face). Nothing is downloaded: Hugging Face names the
sha256 and size of an LFS file in its headers, GitHub in the release's assets. Runs on a push that touches DitEngine.kt
(.github/workflows/engine-sources.yml).
"""
import json
import os
import re
import sys
import urllib.error
import urllib.request

HF = "https://huggingface.co/AbrahamPJ/nightmare-dit-engine/resolve/main/"
KT = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), "..", "app/src/main/java/com/abrah/nightmare/DitEngine.kt")


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a):
        return None


def hf(name):
    """(size, sha256) from the headers of the answer itself, or None when the file is not there."""
    try:
        r = urllib.request.build_opener(NoRedirect).open(urllib.request.Request(HF + name, method="HEAD"), timeout=60)
    except urllib.error.HTTPError as e:
        if e.code not in (301, 302, 303, 307, 308):
            return None if e.code == 404 else sys.exit(f"huggingface.co answered {e.code} for {name}")
        r = e
    return int(r.headers.get("x-linked-size") or 0), (r.headers.get("x-linked-etag") or "").strip('"')


def github(url):
    owner, repo, tag, name = re.fullmatch(r"https://github\.com/([^/]+)/([^/]+)/releases/download/([^/]+)/([^/]+)", url).groups()
    q = urllib.request.Request(f"https://api.github.com/repos/{owner}/{repo}/releases/tags/{tag}")
    if os.environ.get("GITHUB_TOKEN"):
        q.add_header("Authorization", "Bearer " + os.environ["GITHUB_TOKEN"])
    try:
        assets = json.load(urllib.request.urlopen(q, timeout=60))["assets"]
    except urllib.error.HTTPError as e:
        return None if e.code == 404 else sys.exit(f"api.github.com answered {e.code} for {tag}")
    a = next((a for a in assets if a["name"] == name), None)
    return a and (a["size"], (a.get("digest") or "").removeprefix("sha256:"))


def main():
    kt = open(KT, encoding="utf-8").read()
    if HF not in kt:
        sys.exit("DitEngine.kt names another Hugging Face folder than this check: move HF here")
    bad = 0
    for v in ("NPU", "GPU", "GPU_V82"):
        url, size, sha = (re.search(p, kt) for p in (rf'const val {v}_URL =\s*"([^"]+)"', rf"const val {v}_BYTES = ([0-9_]+)L", rf'const val {v}_SHA256 = "([0-9a-f]{{64}})"'))
        if not (url and size and sha):
            sys.exit(f"no {v} pin found in {KT}")
        want = int(size[1].replace("_", "")), sha[1]
        for host, got in (("github.com", github(url[1])), ("huggingface.co", hf(url[1].rsplit("/", 1)[1]))):
            ok = got == want
            bad += not ok
            print(f"{'ok ' if ok else 'BAD'} {v:8} {host:15} {url[1].rsplit('/', 1)[1]}" + ("" if ok else f": {'NOT THERE' if not got else f'{got}, the pin says {want}'}"))
    sys.exit(1 if bad else 0)


main()

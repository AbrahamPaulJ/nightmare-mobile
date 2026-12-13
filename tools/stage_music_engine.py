"""Stage the music engine (ace-synth, ace-lm and their Hexagon skels) into jniLibs for the GitHub build.

The files come from the private `ace-ci` CI run that `MusicEngine.BUILD` names, unpacked (`gh run download`). Each is
checked against `MusicEngine.FILES` (exact size and sha256) and copied as `MusicEngine.jniName`:
`ace-synth` -> `libace_synth.so`, `libggml-htp-v79.so` -> `libace_ggml-htp-v79.so`.

    python tools/stage_music_engine.py [--ace <dir>]
"""
import argparse
import hashlib
import os
import re
import shutil
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "app", "src", "main", "java", "com", "abrah", "nightmare", "music", "MusicEngine.kt")
JNI = os.path.join(ROOT, "app", "src", "main", "jniLibs", "arm64-v8a")


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def jni_name(name):
    if name.startswith("ace-"):
        return "libace_" + name[len("ace-"):] + ".so"
    if name.startswith("yue-"):
        return "libyue_" + name[len("yue-"):] + ".so"
    return "libace_" + name[len("lib"):]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--ace", default=os.path.join(ROOT, "..", "acestep", "ace-ci-49103032284", "ace-engine-hexagon"))
    ap.add_argument("--yue", default=os.path.join(ROOT, "..", "acestep", "yue-ci-49103040318", "yue-engine-hexagon"))
    a = ap.parse_args()
    kt = open(SRC, encoding="utf-8").read()
    files = re.findall(r'Triple\((MAIN|LM|YUE|TRANSCRIBE|"lib[\w-]+\.so"), ([\d_]+)L, "([0-9a-f]{64})"\)', kt)
    if not files:
        sys.exit("no FILES found in MusicEngine.kt")
    os.makedirs(JNI, exist_ok=True)
    for n, size, sha in files:
        name = {"MAIN": "ace-synth", "LM": "ace-lm", "YUE": "yue-synth", "TRANSCRIBE": "yue-transcribe"}.get(n, n.strip('"'))
        src = os.path.join(a.yue if name.startswith("yue-") else a.ace, name)
        if not os.path.isfile(src):
            sys.exit(f"{src} missing: download the ace-ci artifact first")
        if os.path.getsize(src) != int(size.replace("_", "")) or sha256(src) != sha:
            sys.exit(f"{name}: size or sha256 differs from MusicEngine.FILES")
        dst = os.path.join(JNI, jni_name(name))
        if not (os.path.isfile(dst) and os.path.getsize(dst) == os.path.getsize(src) and sha256(dst) == sha):
            shutil.copyfile(src, dst)
        print(f"staged {jni_name(name)} ({os.path.getsize(dst)} bytes)")


if __name__ == "__main__":
    main()

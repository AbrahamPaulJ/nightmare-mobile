"""Pack the music engines for their release: `music-engine-<n>.zip` (ACE-Step 1.5 and YuE2) and `flash-engine-<n>.zip` (ACE-Music V1
Flash), which the app downloads at the first use of Music (`MusicEngine.kt`).

    python tools/pack_music_engine.py --out <folder> [--ace <dir>] [--yue <dir>] [--yue-synth <dir>] [--flash <dir>] [--ndk <dir>]
    python tools/pack_music_engine.py --stage <jniLibs/arm64-v8a of a build that carries them>

Every input is the file of the CI run named below, checked by sha256, then stripped with the NDK's `llvm-strip` (28 MB to 2.5 MB; the Hexagon
libraries and libomp.so stay byte for byte). The results must be the ones `MusicEngine.FILES` and `FLASH_FILES` pin, and the archives the
ones `MusicEngine.MUSIC` and `FLASH_PACK` pin: when they are not, the lines to put there are printed and the exit code is 1.
The archives come out the same byte for byte each time. An archive that is on a release is never replaced: a new engine gets the next number.
"""
import argparse
import hashlib
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "app", "src", "main", "java", "com", "abrah", "nightmare", "music", "MusicEngine.kt")
CC = os.path.join(ROOT, "..")

# (folder option, file of the CI run, its sha256 there, name in the archive). `ace` is run 51776487689, `yue` 51491233958, `yue_synth`
# built by hand with run 52038692320's source, patches and flags and yue patches 009 to 011 (docs/MUSIC.md 7a), `flash` 51491687746 (flash-ci).
MUSIC = [
    ("ace", "ace-synth", "d9438a6ca4d4be5ef408b5e7013b1a45a2a935872c5409f6e0a8e049eae8769e", "libace_synth.so"),
    ("ace", "ace-lm", "823638118f1667a7a42b53c031bd45c60b93af2d20e786faa960b8a5896f1a0a", "libace_lm.so"),
    ("yue_synth", "yue-synth", "8ec6479fd7458c4dd1fb53cbec15153f56d8be8cc85bdf4b36e8ab170527120e", "libyue_synth.so"),
    ("yue", "yue-transcribe", "1e8e19195ca78acc4955926b3008a6ba905628657988928d337d4d2d42fd1cb6", "libyue_transcribe.so"),
    ("ace", "libggml-htp-v73.so", "fbad3966e5d719e49c9cdd2066560251e4d13b4554babf5cc60317aab0b3a958", None),
    ("ace", "libggml-htp-v75.so", "b0daf0c699093e41faa0ad16f7e191bec1b5f8bea2dcc10547ac2f5850e6b7c7", None),
    ("ace", "libggml-htp-v79.so", "c4f254eb37e06b2f7c610ce2abd07dea7f4d6bd7ad3ccf618daba020d11f95e0", None),
    ("ace", "libggml-htp-v81.so", "fe4ee4731a28001567cb28347bad4385b8bb8782f762e7f873553fc6df931679", None),
]
# ACE-Step 1.5's two programs for cores without the int8 matrix instructions (`MusicEngine.V82_FILES`): the same source, patches and flags as `ace`
# but `-DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16`, built and stripped by hand (docs/MUSIC.md). Never staged: no build carries them.
V82 = [
    ("ace_v82", "v82-ace-synth", "0a3caae81297d8f5f61b19a4d22b1f677a4fcbe02418c93494dd1f9199e7385d", "libace_synth.so"),
    ("ace_v82", "v82-ace-lm", "ad024a0534359557c5a278fec98698f4bd2d530da615a155886a086089478729", "libace_lm.so"),
]
FLASH = [
    ("flash", "audiocpp_cli", "eade229367e044baf94bd1a482d33d2d0bdd17726718d515a27cb875aae8cc21", "libflash_cli.so"),
    ("flash", "libomp.so", "b0b507bb9e89360304272ba335d5fb2f6661f88842c2b3c749474cb7b8acda76", None),
    ("flash", "libggml-htp-v73.so", "0f77bc78ae61aaa80ba389e6adde82fa0653b8bc8de052193469c1ff1e30e1a6", None),
    ("flash", "libggml-htp-v75.so", "3dbd76012158a9faf3acdb99a63025d17ae625c6af640f6419eb845e179332ad", None),
    ("flash", "libggml-htp-v79.so", "cdf78b43203cb233d8179b8656682f91753bd049dbb6056f37dda0e3b696d158", None),
    ("flash", "libggml-htp-v81.so", "f96ea1862e7d3b15c60d9b79678f041de31f67b6482cefab494546092442402a", None),
]


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def make(files, folders, strip, to):
    """[files] into [to], checked, stripped where they are programs, under their names in the archive."""
    os.makedirs(to)
    for opt, name, sha, exe in files:
        src = os.path.join(folders[opt], name)
        if not os.path.isfile(src):
            sys.exit(f"{src} missing: download that CI run's artifact first")
        if sha256(src) != sha:
            sys.exit(f"{src} is not the file this script names")
        dst = os.path.join(to, exe or name)
        if exe:
            subprocess.run([strip, "--strip-unneeded", "-o", dst, src], check=True)
        else:
            shutil.copyfile(src, dst)


def pack(folder, licence, out):
    text = open(os.path.join(ROOT, "tools", "music-engine-licences", licence), encoding="utf-8").read().replace("\r\n", "\n")
    entries = [("LICENSES.txt", text.encode("utf-8"))] + [(n, open(os.path.join(folder, n), "rb").read()) for n in sorted(os.listdir(folder))]
    with zipfile.ZipFile(out, "w") as z:
        for name, data in entries:
            i = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))
            i.create_system, i.external_attr, i.compress_type = 3, 0o644 << 16, zipfile.ZIP_DEFLATED
            z.writestr(i, data, compresslevel=9)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--ace", default=os.path.join(CC, "acestep", "ace-ci-51776487689", "ace-engine-hexagon"))
    ap.add_argument("--yue", default=os.path.join(CC, "acestep", "yue-ci-51491233958", "yue-engine-hexagon"))
    ap.add_argument("--yue-synth", default=os.path.join(CC, "acestep", "yue-011-1"))
    ap.add_argument("--ace-v82", default=os.path.join(CC, "acestep", "ace-v82-1"))
    ap.add_argument("--only", choices=("music", "music-v82", "flash"), help="this archive alone")
    ap.add_argument("--flash", default=os.path.join(CC, "LocalDream", "flash-f2", "ci-51491687746-p010", "hex"))
    ap.add_argument("--ndk", default=os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk", "ndk", "29.0.14206865"))
    ap.add_argument("--out")
    ap.add_argument("--stage")
    a = ap.parse_args()
    if not (a.out or a.stage):
        ap.error("--out or --stage")
    pre = os.path.join(a.ndk, "toolchains", "llvm", "prebuilt")
    host = os.path.join(pre, os.listdir(pre)[0], "bin")
    strip = next(p for p in (os.path.join(host, "llvm-strip.exe"), os.path.join(host, "llvm-strip")) if os.path.isfile(p))
    kt = open(SRC, encoding="utf-8").read()
    bad = False
    with tempfile.TemporaryDirectory() as tmp:
        for key, files, licence in (("music", MUSIC, "music.txt"), ("music-v82", V82, "music.txt"), ("flash", FLASH, "flash.txt")):
            if (a.only and key != a.only) or (key == "music-v82" and not a.out):
                continue
            made = os.path.join(tmp, key)
            make(files, vars(a), strip, made)
            for n in sorted(os.listdir(made)):
                p = os.path.join(made, n)
                size, sha = f"{os.path.getsize(p):_}L", sha256(p)
                ok = re.search(rf'{size}, "{sha}"', kt) is not None
                bad |= not ok
                print(f"{key}  {n}  {size}, \"{sha}\"  {'pinned' if ok else 'NOT WHAT MusicEngine.kt PINS'}")
                if a.stage and key != "music-v82":
                    # A build that carries the engines keeps them under names of their own: both have a libggml-htp-v79.so.
                    to = n if n.startswith(("libace_", "libyue_", "libflash_")) else ("libace_" if key == "music" else "libflash_") + n[3:]
                    os.makedirs(a.stage, exist_ok=True)
                    shutil.copyfile(p, os.path.join(a.stage, to))
            if a.out:
                name = re.search(r'/(music-engine-\d+-v82\.zip)", [\d_]+L' if key == "music-v82" else rf'/({key}-engine-\d+\.zip)", [\d_]+L', kt)  # the pinned one
                if not name:
                    sys.exit(f"MusicEngine.kt names no archive for {key}")
                os.makedirs(a.out, exist_ok=True)
                out = os.path.join(a.out, name.group(1))
                pack(made, licence, out)
                size, sha = f"{os.path.getsize(out):_}L", sha256(out)
                ok = re.search(rf'{size},\s*"{sha}"', kt) is not None
                bad |= not ok
                print(f"{out}  {size}, \"{sha}\"  {'pinned' if ok else 'NOT WHAT MusicEngine.kt PINS'}")
    sys.exit(1 if bad else 0)


if __name__ == "__main__":
    main()

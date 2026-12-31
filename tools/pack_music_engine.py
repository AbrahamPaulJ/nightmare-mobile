"""Pack the music engines for their release: `music-engine-<n>.zip` (ACE-Step 1.5 and YuE2) and `flash-engine-<n>.zip` (ACE-Music V1
Flash), which the app downloads at the first use of Music (`MusicEngine.kt`).

    python tools/pack_music_engine.py --out <folder> [--ace <dir>] [--ace-skels <dir>] [--yue <dir>] [--yue-synth <dir>] [--flash <dir>] [--ndk <dir>]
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
# built by hand with run 52038692320's source, patches and flags and yue patches 009 and 012 (docs/MUSIC.md 7a), `ace_skels` run 52914233559 (`ace` and patches 016 to 018), `flash` 52887668025 (flash-ci-012).
MUSIC = [
    ("ace", "ace-synth", "d9438a6ca4d4be5ef408b5e7013b1a45a2a935872c5409f6e0a8e049eae8769e", "libace_synth.so"),
    ("ace", "ace-lm", "823638118f1667a7a42b53c031bd45c60b93af2d20e786faa960b8a5896f1a0a", "libace_lm.so"),
    ("yue_synth", "yue-synth", "31869acc343f677399787bcbf6b56092ed7d97e21ca3217d93ee71724c0ec911", "libyue_synth.so"),
    ("yue", "yue-transcribe", "1e8e19195ca78acc4955926b3008a6ba905628657988928d337d4d2d42fd1cb6", "libyue_transcribe.so"),
    ("ace_skels", "libggml-htp-v73.so", "a3005cae56457f960d93db9554525a3af946d748dc1ee1823a4c65f858c03513", None),
    ("ace_skels", "libggml-htp-v75.so", "dfd56ee856286bd19ba599a93353e2827307f65558ad2a2b57c4af6b07cbefb8", None),
    ("ace_skels", "libggml-htp-v79.so", "b13cba4436accfe9ba238769ed706b190869d71c7e17d8610f8ad92a9e7163df", None),
    ("ace_skels", "libggml-htp-v81.so", "804f6e057e0260283b8633962af2fbe64840710110679a4a4ba7dda7c51a3a0a", None),
]
# ACE-Step 1.5's two programs for cores without the int8 matrix instructions (`MusicEngine.V82_FILES`): the same source, patches and flags as `ace`
# but `-DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16`, built and stripped by hand (docs/MUSIC.md). Never staged: no build carries them.
V82 = [
    ("ace_v82", "v82-ace-synth", "0a3caae81297d8f5f61b19a4d22b1f677a4fcbe02418c93494dd1f9199e7385d", "libace_synth.so"),
    ("ace_v82", "v82-ace-lm", "ad024a0534359557c5a278fec98698f4bd2d530da615a155886a086089478729", "libace_lm.so"),
]
FLASH = [
    ("flash", "audiocpp_cli", "7b8e407c63ebe2621c6bd8a7abba6c2c82e925c8a227e1b05a3bb5226565c864", "libflash_cli.so"),
    ("flash", "libomp.so", "b0b507bb9e89360304272ba335d5fb2f6661f88842c2b3c749474cb7b8acda76", None),
    ("flash", "libggml-htp-v73.so", "86c157da52bec5a94443f7124cd584ebb8689c397a0e90323128ca5bf51e2439", None),
    ("flash", "libggml-htp-v75.so", "50ba853cc4393f50c70ae40089d334cd0492b810eb0c05fc16ea714faa6c2634", None),
    ("flash", "libggml-htp-v79.so", "ab37967293d89d8589f2a93308551e5d3c197ce3454685dbd3bb92ee9d68b58d", None),
    ("flash", "libggml-htp-v81.so", "3eb5c976fdc4c9c2f0763c24f8f895a608ad630f0b85f2978e98cfcdf79f5626", None),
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
    ap.add_argument("--ace-skels", default=os.path.join(CC, "acestep", "ace-ci-52914233559"))
    ap.add_argument("--yue", default=os.path.join(CC, "acestep", "yue-ci-51491233958", "yue-engine-hexagon"))
    ap.add_argument("--yue-synth", default=os.path.join(CC, "acestep", "yue-009-012"))
    ap.add_argument("--ace-v82", default=os.path.join(CC, "acestep", "ace-v82-1"))
    ap.add_argument("--only", choices=("music", "music-v82", "flash"), help="this archive alone")
    ap.add_argument("--flash", default=os.path.join(CC, "LocalDream", "flash-f2", "ci-52887668025-p013", "hex"))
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
                name = re.search(r'/(music-engine-\d+-v82\.zip)"' if key == "music-v82" else rf'/({key}-engine-\d+\.zip)"', kt)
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

#!/usr/bin/env bash
# Build Foxlet (prompt translation, docs/TRANSLATE.md) from source into
# app/libs/foxlet-release.aar. One-time per Foxlet version, or after a fresh
# clone. Run from Git Bash: Foxlet ships no gradlew.bat.
#
#   tools/build_foxlet.sh            # clone beside this repo if missing, build, copy
#
# ⚠ Built FROM SOURCE on purpose: a young one-person project's prebuilt native
# binary was judged not worth shipping unseen.
#
# ⚠ tools/foxlet-overrides.patch holds the four local overrides this toolchain
# needs (NDK/CMake versions + CMake 4 policy floor, compileSdk 35, Kotlin 2.1
# metadata for our 2.0 compiler, `python` instead of `python3`). Applied once;
# a clone that already carries them is left alone.
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${FOXLET_DIR:-$HERE/../foxlet-translate}"
REPO=https://github.com/yinvoke/foxlet-translate
# v0.6.0 -- bump deliberately, and re-measure (docs/TRANSLATE.md). ⚠ The full hash: a tag or branch may carry a short one.
COMMIT=3e6b7b006ff3837e45338eeac16698a504a51d02

if [ ! -d "$SRC/.git" ]; then
    git clone "$REPO" "$SRC"
    git -C "$SRC" checkout "$COMMIT"
fi
head="$(git -C "$SRC" rev-parse HEAD)"
if [ "$head" != "$COMMIT" ]; then
    echo "!! $SRC is at $head, not $COMMIT -- not building it. Check out $COMMIT there" >&2
    exit 1
fi

# The second patch keeps the name of the folder this is built in out of the library.
for p in foxlet-overrides foxlet-names; do
    if git -C "$SRC" apply --check "$HERE/tools/$p.patch" 2>/dev/null; then
        git -C "$SRC" apply "$HERE/tools/$p.patch"
        echo "applied $p.patch"
    elif git -C "$SRC" apply --reverse --check "$HERE/tools/$p.patch" 2>/dev/null; then
        echo "$p.patch already applied"
    else
        echo "!! $p.patch neither applies nor is applied -- fix it by hand" >&2
        exit 1
    fi
done

# ⚠ Forward slashes: a backslash path in local.properties is read as escapes.
if [ ! -f "$SRC/local.properties" ]; then
    sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-${LOCALAPPDATA:-}/Android/Sdk}}"
    echo "sdk.dir=$(echo "$sdk" | tr '\\' '/')" > "$SRC/local.properties"
fi

# ⚠ PYTHONUTF8: Windows' cp1252 default chokes on the licence files the AAR
# packages (package_notices.py).
(cd "$SRC" && PYTHONUTF8=1 ./gradlew :foxlet:assembleRelease)

AAR="$SRC/foxlet/build/outputs/aar/foxlet-release.aar"
# ⚠ -c, not -q: -q ends early, unzip then fails on the closed pipe, and pipefail would call a hit a miss.
if unzip -p "$AAR" jni/arm64-v8a/libfoxlet.so | grep -caF "$(cd "$SRC" && (pwd -W 2>/dev/null || pwd))" > /dev/null; then
    echo "!! the library names the folder it was built in -- not copied" >&2
    exit 1
fi
mkdir -p "$HERE/app/libs"
rm -f "$HERE/app/libs/foxlet-release.aar"      # it may be a hard link shared with another worktree
cp "$AAR" "$HERE/app/libs/"
ls -l "$HERE/app/libs/foxlet-release.aar"

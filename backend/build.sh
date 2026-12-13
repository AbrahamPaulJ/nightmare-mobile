#!/usr/bin/env bash
# Build libstable_diffusion_core.so, the app's C++ backend, from a clean clone, and stage it into
# app/src/main/jniLibs/arm64-v8a/ where the APK build picks it up.
#
#   bash backend/build.sh                # fetch what is missing, configure, build, stage
#   bash backend/build.sh --no-stage     # build only
#
# Linux, WSL, or Git Bash on Windows (docs/BUILDING.md has the full list of prerequisites).
# Environment, all optional:
#   ANDROID_NDK_ROOT  the NDK (default: <Android SDK>/ndk/27.2.12479018, the version it is tested with)
#   NM_QAIRT_SDK      a full QAIRT 2.49.0.260730 install; without it fetch_qairt.py fetches the ~3 MB needed.
#                     (QNN_SDK_ROOT is deliberately NOT read: Qualcomm's envsetup sets it to whatever SDK
#                     was set up last, and headers from another version compile and then disagree.)
#   NM_BUILD_DIR      build directory (default backend/build/android, about 1.5 GB)
#   NM_JOBS           parallel compile jobs (default: all cores)
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(dirname "$HERE")"
NDK_VERSION=27.2.12479018
STAGE=1
[ "${1:-}" = "--no-stage" ] && STAGE=0

is_windows=0
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) is_windows=1 ;; esac
# CMake and the NDK on Windows are native programs: give them C:/... paths, not /c/...
native() { if [ $is_windows = 1 ]; then cygpath -m "$1"; else printf '%s' "$1"; fi; }

die() { echo "!! $*" >&2; exit 1; }

# --- tools ------------------------------------------------------------------------------------
export PATH="$HOME/.cargo/bin:$PATH"
for t in git cmake ninja cargo patch; do
    command -v "$t" >/dev/null || die "$t is not on PATH (docs/BUILDING.md, Prerequisites)"
done
PY=""
for p in python3 python; do
    if command -v "$p" >/dev/null && "$p" -c 'import sys; sys.exit(sys.version_info < (3, 8))' 2>/dev/null; then
        PY="$p"; break
    fi
done
[ -n "$PY" ] || die "Python 3.8 or newer is not on PATH"
# --- Rust: the release toolchain, and no build paths in the binary ----------------------------
# Reproducible builds (GitHub #166): CI and a local Linux build give the same bytes only with the same
# rustc (other versions compile the tokenizer differently) and with the folders this was cloned and
# cargo downloaded into remapped to fixed names. CMakeLists.txt does the same for the C++ half.
RUST_VERSION=1.91.0
if command -v rustup >/dev/null && rustup toolchain list | grep -q "^$RUST_VERSION-"; then
    export RUSTUP_TOOLCHAIN=$RUST_VERSION
fi
have_rust="$(rustc --version | cut -d' ' -f2)"
[ "$have_rust" = "$RUST_VERSION" ] \
    || echo "note: rustc $have_rust; release builds use $RUST_VERSION (rustup toolchain install $RUST_VERSION) and others build different bytes"
if command -v rustup >/dev/null; then
    rustup target list --installed | grep -qx aarch64-linux-android \
        || die "Rust target missing: rustup target add aarch64-linux-android"
fi
# CARGO_ENCODED_RUSTFLAGS (0x1f between flags) so a path with a space survives; it overrides RUSTFLAGS.
export CARGO_ENCODED_RUSTFLAGS="--remap-path-prefix=$(native "${CARGO_HOME:-$HOME/.cargo}")=/cargo"$'\x1f'"--remap-path-prefix=$(native "$HERE")=backend"
unset RUSTFLAGS

# --- NDK --------------------------------------------------------------------------------------
if [ -n "${ANDROID_NDK_ROOT:-}" ] && [ ! -f "$ANDROID_NDK_ROOT/build/cmake/android.toolchain.cmake" ]; then
    die "ANDROID_NDK_ROOT=$ANDROID_NDK_ROOT is not an NDK; unset it to search the Android SDK for $NDK_VERSION"
fi
if [ -z "${ANDROID_NDK_ROOT:-}" ]; then
    for sdk in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "${LOCALAPPDATA:+$(native "$LOCALAPPDATA")/Android/Sdk}" \
               "$HOME/Android/Sdk" "$HOME/Library/Android/sdk"; do
        if [ -n "$sdk" ] && [ -d "$sdk/ndk/$NDK_VERSION" ]; then ANDROID_NDK_ROOT="$sdk/ndk/$NDK_VERSION"; break; fi
    done
fi
[ -n "${ANDROID_NDK_ROOT:-}" ] && [ -f "$ANDROID_NDK_ROOT/build/cmake/android.toolchain.cmake" ] \
    || die "NDK $NDK_VERSION not found: install it (sdkmanager \"ndk;$NDK_VERSION\") or set ANDROID_NDK_ROOT"
ANDROID_NDK_ROOT="$(native "$ANDROID_NDK_ROOT")"
export ANDROID_NDK_ROOT
have_ndk="$(sed -n 's/^Pkg.Revision *= *//p' "$ANDROID_NDK_ROOT/source.properties" | tr -d '\r')"
[ "$have_ndk" = "$NDK_VERSION" ] || echo "note: NDK $have_ndk, tested with $NDK_VERSION"
echo "NDK     $ANDROID_NDK_ROOT"

# --- sources ----------------------------------------------------------------------------------
bash "$HERE/fetch_deps.sh"
if [ -n "${NM_QAIRT_SDK:-}" ]; then
    grep -q '2.49.0' "$NM_QAIRT_SDK/sdk.yaml" 2>/dev/null || echo "note: $NM_QAIRT_SDK may not be QAIRT 2.49.0.260730"
    QNN_SDK_ROOT="$(native "$NM_QAIRT_SDK")"
else
    "$PY" "$HERE/fetch_qairt.py"
    QNN_SDK_ROOT="$(native "$HERE/3rdparty/qairt/2.49.0.260730")"
fi

# --- build ------------------------------------------------------------------------------------
BUILD="${NM_BUILD_DIR:-$HERE/build/android}"
JOBS="${NM_JOBS:-$( (nproc || sysctl -n hw.ncpu || echo 4) 2>/dev/null | head -1)}"
cd "$HERE"
start=$(date +%s)
cmake --preset android-release -B "$(native "$BUILD")" -DQNN_SDK_ROOT="$QNN_SDK_ROOT"
cmake --build "$(native "$BUILD")" -j "$JOBS"
echo "built in $(( $(date +%s) - start )) s"

SO="$BUILD/bin/arm64-v8a/libstable_diffusion_core.so"
[ -f "$SO" ] || die "the build finished without $SO"
echo "libstable_diffusion_core.so  $(wc -c < "$SO") bytes  sha256 $(sha256sum "$SO" | cut -d' ' -f1)"

if [ $STAGE = 1 ]; then
    JNI="$REPO/app/src/main/jniLibs/arm64-v8a"
    mkdir -p "$JNI"
    cp "$SO" "$JNI/"
    echo "staged  $JNI/libstable_diffusion_core.so"
fi

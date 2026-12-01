#!/usr/bin/env bash
# Put the two prebuilt asset sets the APK carries but a clean clone lacks into app/src/main/assets/,
# taken from a published release APK and checked byte for byte:
#
#   assets/ditlibs/libggml-htp-v69..v85.so   the DiT engine's Hexagon DSP skels (ggml, MIT). The engine
#                                            itself (libdit_engine.so) is downloaded by the app at run time;
#                                            the skels must match it, so they come from the same release.
#   assets/npu/canary_*                      the 58 KB NPU canary that gates the video route on v79.
#
#   bash tools/fetch_prebuilt_assets.sh
#
# Rebuilding them instead: the skels come out of .github/workflows/dit-engine.yml (Hexagon SDK in a
# container) with the patch series in backend-patches/dit/series; see docs/BUILDING.md. Both are optional:
# without the skels the DiT models cannot run on the NPU, without the canary the NPU video route
# stays off; everything else works.
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
TAG=v1.6.358
APK_URL="https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/$TAG/nightmare-1.6.358.apk"
APK_SHA=6e8d8ea8931db06ca94048548cb20901e92ec6722e1d58e94d4f66f366ed58bb

# sha256 and path inside the APK
FILES="
c47794de9ca64b7569febf8d7ebb82437b415ae6ba0d2d3dee4ac309fef5dbd6 assets/ditlibs/libggml-htp-v69.so
3009cb4941acf77d95928ddf301bc4f0a4af7ea9b4111131b05fd19ae20f8413 assets/ditlibs/libggml-htp-v73.so
bc391b8fb3571393b8c5708d92f58b1a4ff8d49f64c17040ff67738c4e01075f assets/ditlibs/libggml-htp-v75.so
f6e8fa02099a02a7b192975c5b8b6e766a51a6236af5b061375c9a8401a6ce08 assets/ditlibs/libggml-htp-v79.so
8769aaed07083b38138fc60e32b9a2b7c6a29a85d94547570373f0064ccdfa3b assets/ditlibs/libggml-htp-v81.so
a93122155d2877b5dd33acfb5fe6eef6c1732250c131c69f927b340f08e56cea assets/ditlibs/libggml-htp-v85.so
efd3a47179d8d477ffeb8776c5b491bd97d07aaf49957d0278334a323ee3fe0a assets/npu/canary_in.raw
7aaa9490f0b57b72316de594968d3f3db88a9b5e2d057e3627b94e992503e284 assets/npu/canary_ref.raw
fdcdec00c2d16909eca2090eeab79fcf32ddb5c7045d9ef79f4924a6f5fc3a8d assets/npu/canary_v79.bin
"

for t in curl unzip sha256sum; do command -v "$t" >/dev/null || { echo "!! $t is not on PATH" >&2; exit 1; }; done
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

echo "downloading $APK_URL"
curl -fL --retry 3 -o "$TMP/app.apk" "$APK_URL"
echo "$APK_SHA  $TMP/app.apk" | sha256sum -c --quiet - || { echo "!! the release APK changed" >&2; exit 1; }

echo "$FILES" | while read -r sum path; do
    [ -n "$path" ] || continue
    unzip -oq "$TMP/app.apk" "$path" -d "$TMP/x"
    echo "$sum  $TMP/x/$path" | sha256sum -c --quiet - || { echo "!! $path does not match" >&2; exit 1; }
    mkdir -p "$HERE/app/src/main/$(dirname "$path")"
    cp "$TMP/x/$path" "$HERE/app/src/main/$path"
    # A fresh mtime, or Gradle's asset merge can keep an older copy of the same size.
    touch "$HERE/app/src/main/$path"
    echo "ok      app/src/main/$path"
done

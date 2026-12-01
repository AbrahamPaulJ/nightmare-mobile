#!/usr/bin/env bash
# Bash twin of tools/fetch_quickjs.ps1 (same tag, same SHA-256): QuickJS for the plugin runtime,
# into app/src/main/cpp/third_party/quickjs/. Fetched, never vendored.
set -euo pipefail

TAG=v0.16.2
SHA256=97c80625b26775a4c7ca618c004d4ea24cf99cbf867e4eba78bd927a8b23d106
URL="https://github.com/quickjs-ng/quickjs/archive/refs/tags/$TAG.tar.gz"
HERE="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$HERE/app/src/main/cpp/third_party/quickjs"

if [ -f "$DEST/quickjs.c" ] && [ "$(tr -d '\r\n' < "$DEST/VERSION" 2>/dev/null)" = "$TAG" ]; then
    echo "quickjs $TAG already present at $DEST"; exit 0
fi
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
curl -fL --retry 3 -o "$TMP/q.tar.gz" "$URL"
echo "$SHA256  $TMP/q.tar.gz" | sha256sum -c --quiet - || { echo "!! sha256 mismatch for quickjs $TAG" >&2; exit 1; }
rm -rf "$DEST"
mkdir -p "$DEST"
tar -xzf "$TMP/q.tar.gz" -C "$DEST" --strip-components=1
printf '%s\n' "$TAG" > "$DEST/VERSION"
for f in quickjs.c quickjs.h libregexp.c libunicode.c dtoa.c; do
    [ -f "$DEST/$f" ] || { echo "!! quickjs $TAG is missing $f" >&2; exit 1; }
done
echo "quickjs $TAG extracted to $DEST"

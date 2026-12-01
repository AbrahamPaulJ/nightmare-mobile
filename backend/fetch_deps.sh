#!/usr/bin/env bash
# Fetch the backend's vendor sources into backend/3rdparty/, each at the commit pinned in
# backend/deps.lock. Idempotent: a dependency already at its pinned commit is left alone.
#
#   bash backend/fetch_deps.sh
#
# Linux, WSL, macOS, or Git Bash on Windows. Needs git (2.25 or newer) and network access to GitHub.
# About 330 MB on disk once fetched (MNN is most of it).
#
# Nothing fetched here is committed: backend/3rdparty/ is gitignored. The QAIRT SDK parts the build
# needs (QNN headers, SampleApp) come from backend/fetch_qairt.py, not from here.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
DEST="${NM_3RDPARTY_DIR:-$HERE/3rdparty}"
mkdir -p "$DEST"

# Plain bytes from upstream: a Windows git with core.autocrlf=true would otherwise rewrite line endings.
GIT=(git -c core.autocrlf=false -c advice.detachedHead=false)

fetch_one() {
    local name="$1" commit="$2" url="$3"
    local dir="$DEST/$name"
    if [ -f "$dir/.nm-commit" ] && [ "$(cat "$dir/.nm-commit")" = "$commit" ]; then
        echo "ok      $name ${commit:0:12}"
        return
    fi
    echo "fetch   $name ${commit:0:12} from $url"
    rm -rf "$dir"
    mkdir -p "$dir"
    "${GIT[@]}" -C "$dir" init -q
    "${GIT[@]}" -C "$dir" remote add origin "$url"
    # GitHub serves a commit by its id, so a shallow fetch of exactly the pinned commit works.
    "${GIT[@]}" -C "$dir" fetch -q --depth 1 origin "$commit"
    "${GIT[@]}" -C "$dir" checkout -q FETCH_HEAD
    local got
    got="$(git -C "$dir" rev-parse HEAD)"
    if [ "$got" != "$commit" ]; then
        echo "!! $name: checked out $got, expected $commit" >&2
        exit 1
    fi
    if [ -f "$dir/.gitmodules" ]; then
        "${GIT[@]}" -C "$dir" submodule update -q --init --recursive --depth 1
    fi
    if [ "$name" = "tokenizers-cpp" ]; then
        # Two lines in rust/src/lib.rs that newer rustc rejects (a borrow through a raw pointer).
        "${GIT[@]}" -C "$dir" apply "$HERE/patches/tokenizers-cpp-rustc.patch"
        grep -q '(&(\*handle).decode_str).len()' "$dir/rust/src/lib.rs" || {
            echo "!! tokenizers-cpp-rustc.patch did not apply" >&2; exit 1; }
    fi
    echo "$commit" > "$dir/.nm-commit"
}

while read -r name commit _licence url; do
    case "$name" in ''|'#'*) continue ;; esac
    fetch_one "$name" "$commit" "$url"
done < "$HERE/deps.lock"

echo "vendor sources ready in $DEST"

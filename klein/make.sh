#!/usr/bin/env bash
# make.sh OUT.safetensors [IN.safetensors] : FLUX.2 klein 4B in 8 bit, one scale a row, made once from its makers' 16-bit file. The same file every time.
# Run from the top of this branch. Needs g++, curl, sha256sum, and about 12 GB of storage.
set -euo pipefail
OUT=$1; IN=${2:-$OUT.source}
REV=e7b7dc27f91deacad38e78976d1f2b499d76a294
SUM=ec3d4e733a771f61c052fb4856c48b336c55eaf2c65487c2a1faeb9bbda7a343
[ -s "$IN" ] || curl -fL --retry 5 -C - -o "$IN" "https://huggingface.co/black-forest-labs/FLUX.2-klein-4B/resolve/$REV/flux-2-klein-4b.safetensors"
echo "$SUM  $IN" | sha256sum -c -
B=$(mktemp -d); trap 'rm -rf "$B"' EXIT
# No fused sums: they round otherwise, and not every processor has them.
g++ -O2 -std=c++17 -ffp-contract=off -o "$B/neutral" check/neutral.cc
"$B/neutral" "$IN" "$OUT"
sha256sum "$OUT"; wc -c < "$OUT"

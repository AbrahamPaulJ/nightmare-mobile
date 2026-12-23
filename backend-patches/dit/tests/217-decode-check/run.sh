#!/bin/bash
# run.sh <stable-diffusion.cpp tree>: when the decode check of dit/159 asks for a second decode. Its own lines, taken out of diffusion_engine.cpp.
set -e
H=$(cd "$(dirname "$0")" && pwd); B=$(mktemp -d); E=$1/src/pipeline/diffusion_engine.cpp
tr -d '\r' < "$E" | grep -E '^        const int64_t W = decoded\.shape\(\)\[0\]|^        const int64_t frames = decode_video|^        const size_t bad +=' > $B/lines.inc
grep -q 'size_t bad' $B/lines.inc && grep -q 'int64_t W' $B/lines.inc || { echo "the check's lines were not found"; exit 3; }
cp "$H/t.cpp" $B; ${CXX:-g++} -std=c++17 -O2 -I$B -I"$1/src" $B/t.cpp ${CFLAGS_EXTRA:-} -o $B/t
if [ -z "$SYNTAX_ONLY" ]; then $B/t; fi

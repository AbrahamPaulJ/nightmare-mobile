#!/bin/bash
# run.sh <stable-diffusion.cpp tree>: dit/314, a picture joined from the clean parts of two or three decodes. The engine's own block, with a decoder that is a script.
set -e
H=$(cd "$(dirname "$0")" && pwd); B=$(mktemp -d); E=$1/src/pipeline/diffusion_engine.cpp
tr -d '\r' < "$E" | awk '/^sd::Tensor<float> StableDiffusionGGML::decode_first_stage/ {f=1} f && /^    if \(decode_retry > 0/ {p=1} f && /dit\/250/ {exit} p' > $B/block.inc
grep -q 'nm_static_cells' $B/block.inc || { echo "the check's block was not found"; exit 3; }
${CXX:-g++} -std=c++17 -O2 -I$B -I"$1/src" "$H/t.cpp" -o $B/t || exit 3
$B/t

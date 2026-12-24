#!/bin/bash
# run.sh <stable-diffusion.cpp tree>: dit/232, when a Wan clip's NPU pictures are used and when the CPU's (t.cpp). About 15 s: one case waits for a hang.
set -e
H=$(cd "$(dirname "$0")" && pwd); B=$(mktemp -d)
${CXX:-g++} -std=c++17 -O1 -w -DGGML_MAX_NAME=160 -I"$1/src" -I"$1/include" -I"$1/ggml/include" -I"$1/thirdparty" "$H/t.cpp" -o $B/t; $B/t

#!/bin/bash
# run.sh <stable-diffusion.cpp tree>: dit/250's rule, and that the engine asks it for every decode.
set -e
H=$(cd "$(dirname "$0")" && pwd); B=$(mktemp -d); E=$1/src/pipeline/diffusion_engine.cpp
[ "$(tr -d '\r' < "$E" | grep -c 'spread <= NM_FLAT_SPREAD')" = 1 ] || { echo "the engine does not ask for a flat decode"; exit 1; }
${CXX:-g++} -std=c++17 -O2 -Wall -I"$1/src" "$H/t.cpp" -o $B/t; $B/t

#!/bin/bash
# run.sh <stable-diffusion.cpp tree> [link flags: libggml-base.a -lpthread -lm]: dit/342, the tiles of a clip compared where they overlap. The engine's own tiling.cpp.
set -e
H=$(cd "$(dirname "$0")" && pwd); B=$(mktemp -d); T=$1; shift
grep -q 'tile_check.run<sd::Tensor<float>>(tile_limit / 255.f, once)' "$T/src/model/vae/minimax_h3_vae.hpp" && grep -q 'decode_graph ? nm_tile_worst : nullptr' "$T/src/model/vae/vae.hpp" && grep -q 'LOG_INFO("tile check: %s", tile_check.alarm.c_str())' "$T/src/model/vae/minimax_h3_vae.hpp" || { echo "the check is not wired into H3's decode"; exit 3; }
make() {  # tiling.cpp, tiling.h's folder, out
  ${CXX:-g++} -w -std=c++17 -O2 -DGGML_MAX_NAME=160 -I"$2" -I"$T/src" -I"$T/include" -I"$T/ggml/include" "$1" "$H/t.cpp" "${@:4}" -o "$3" || exit 3
}
make "$T/src/runtime/tiling.cpp" "$T/src" $B/t "$@"; $B/t
broken() {  # name, file, sed
  local n=$1 f=$2 e=$3; shift 3; rm -rf $B/x; mkdir -p $B/x/runtime; cp "$T/src/runtime/tiling.cpp" "$T/src/runtime/tiling.h" $B/x/runtime/
  sed -i "$e" $B/x/runtime/$f; cmp -s $B/x/runtime/$f "$T/src/runtime/$f" && { echo "broken copy '$n': nothing changed"; exit 3; }
  make $B/x/runtime/tiling.cpp $B/x $B/x/t "$@"; if $B/x/t > /dev/null 2>&1; then echo "FAIL: the broken copy '$n' passed"; exit 1; fi; echo "broken copy '$n' is caught"
}
broken "the weight is not taken off" tiling.cpp 's#\[p \* W \* H + at\] / q)#[p * W * H + at])#' "$@"
broken "only the first plane" tiling.cpp 's/for (int64_t p = 0; p < planes; ++p) {$/for (int64_t p = 0; p < 1; ++p) {/' "$@"
broken "the second is always kept" tiling.h 's/if (differ \&\& two < one)/if (!second.empty())/' "$@"
broken "the same bytes are called others" tiling.h 's/differ ? "other" : "the same"/"other"/' "$@"

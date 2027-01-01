#!/bin/bash
# dit/327 without any model file: Anima's empty text rows as a few with a weight. usage: run.sh <the folder tests/326-anima-text-once/run.sh was given>: its program is used.
# Must hold: nothing changes without NM_ANIMA_EMPTY_ROWS=1; with it every picture has the numbers of the 512 rows to 0.1 %, and keeping the text over the steps gives the same bytes;
# a copy without the weight, and one with it on the text's rows, are caught.
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd); w=$(cd "$1" && pwd); cd "$w/t" || exit 1; o=$w/327; mkdir -p "$o"; A=src/model/diffusion/anima.hpp
libs=$(find bc -name '*.a' | sort | tr '\n' ' '); I="-Isrc -Isrc/core -Iinclude -Iggml/include -Ithirdparty"
broken() {  # broken <name> <text> <instead>
  mkdir -p "$o/$1/model/diffusion"; python3 - "$A" "$o/$1/model/diffusion/anima.hpp" "$2" "$3" <<'P' || return 1
import sys
f, t, a, b = sys.argv[1:]; s = open(f).read(); assert s.count(a) == 1, (s.count(a), a); open(t, "w").write(s.replace(a, b))
P
  g++ -std=c++17 -O1 -w -fno-access-control -DGGML_MAX_NAME=160 -I"$o/$1" $I "$here/../326-anima-text-once/t.cpp" -o "$o/t-$1" -Wl,--start-group $libs -Wl,--end-group -fopenmp -lpthread -ldl; }
broken no-weight 'ggml_flash_attn_ext_set_key_bias(out, (int32_t)rows, weight);' '' & a=$!
broken rows-behind 'ggml_concat(ctx->ggml_ctx, pad_ctx, adapted_context, 1);' 'ggml_concat(ctx->ggml_ctx, adapted_context, pad_ctx, 1);' & b=$!
wait $a && wait $b || { echo "FAIL a copy did not compile"; exit 1; }
tell() { DUMP="$o/$2.bin" NM_ANIMA_TEXT_CACHE=$3 NM_ANIMA_EMPTY_ROWS=$4 NM_ANIMA_CROSS_FUSED=${5:-0} "$1" > "$o/$2.txt" 2> "$o/$2.log" || { echo "FAIL $2 ended badly"; tail -5 "$o/$2.log"; exit 1; }; }
G=$w/326/t-good; export ONLY=plain,prompt,strength,control  # two lengths of text, a LoRA, the control branch: 17 calls
env -u NM_ANIMA_EMPTY_ROWS NM_ANIMA_TEXT_CACHE=0 "$G" > "$o/unset.txt" 2> /dev/null
tell "$G" full 0 0; tell "$G" few 0 1; tell "$G" few-kept 1 1; tell "$G" full-fused 0 0 1; tell "$G" few-fused 0 1 1; tell "$G" few-fused-kept 1 1 1
tell "$o/t-no-weight" no-weight 0 1; tell "$o/t-rows-behind" rows-behind 0 1
python3 "$here/check.py" "$o/"

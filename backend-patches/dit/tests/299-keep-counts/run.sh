#!/bin/bash
# run.sh <ggml tree>: are INT8 weights still stored after pictures whose weights came in pieces? The host's own rule (ggml_hexagon_keep_weights) and
# its count, taken out of ggml-hexagon.cpp, with the batches of rows its own solver chooses.
# LIST: another list than `series` may leave dit/336 and dit/337 out (tests/gpu-list/omitted.txt), and is then not asked for them. `series` always is.
set -e
LEFT=; L=${LIST:-series}
if [ "$L" != series ]; then for p in 336 337; do grep -q "/$p-" "$(dirname "$0")/../../$L" || LEFT="$LEFT -DNO_$p"; done; fi
H=$(cd "$(dirname "$0")" && pwd); B=$(mktemp -d); S="$1/src/ggml-hexagon"; tr -d '\r' < "$S/ggml-hexagon.cpp" > $B/h.cpp
{ grep -E '^(static .*(opt_w8a8|opt_w8a8_keep|nm_w8a8_force|nm_keep_wasted|nm_keep_allowed)[ {=]|#define NM_KEEP_MAX_WASTED)' $B/h.cpp
  sed -n '/^struct ggml_hexagon_tensor_extra {/,/^};/p' $B/h.cpp
  sed -n '/^static bool ggml_hexagon_keep_name(/,/^}/p' $B/h.cpp  # dit/336
  sed -n '/^static size_t ggml_hexagon_keep_tail_size(/,/^}/p' $B/h.cpp
  sed -n '/^static bool ggml_hexagon_keeps(/,/^}/p' $B/h.cpp  # dit/337
  grep -q '^static bool ggml_hexagon_keeps(' $B/h.cpp && echo '#define HAS_KEEPS 1'
  sed -n '/^static void ggml_hexagon_keep_weights(/,/^}/p' $B/h.cpp; } > $B/keep.inc
[ "$(grep -c 'drop_kept()\|HTP_MM_W8A8_KEEP_STORE\|^static size_t ggml_hexagon_keep_tail_size' $B/keep.inc)" -ge 4 ] || { echo "the host's code was not found"; exit 3; }
cp "$H/t.cpp" $B; ${CXX:-g++} -std=c++17 -O1 -w -fpermissive -I$B -I"$1/include" -I"$S" -I"$S/htp" $B/t.cpp $LEFT ${CFLAGS_EXTRA:-} -o $B/t || exit 3
[ -z "$SYNTAX_ONLY" ] || exit 0
if grep -q '^static bool ggml_hexagon_keeps(' $B/h.cpp; then  # dit/337: every solver's caller (a third with dit/344) asks the rule, none asks 331's choice past it
  grep -q 'HEADS_ROWNORM || r_tot ? htp_mm_w8a8_choice{ 0, 0 }' $B/h.cpp || { echo "FAIL a product with a LoRA takes 331's chunks: other bytes on the S25"; exit 1; }
  [ "$(grep -c 'solve_by(.*nm_w8a8_choice_for(src0)\|: nm_w8a8_choice_for(w),' $B/h.cpp)" = $((2 + $(grep -c '^static uint32_t nm_w8a8_slices(' $B/h.cpp))) ] && [ "$(grep -c 'solve_by(.*nm_w8a8_choice()\|: nm_w8a8_choice(),' $B/h.cpp)" = 0 ] ||
    { echo "FAIL a product chooses its chunks without dit/337's rule"; exit 1; }
fi
$B/t

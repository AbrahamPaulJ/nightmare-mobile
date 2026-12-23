#!/bin/bash
# run.sh <ggml tree> [libggml-base.a]: every weight type's fast repack against the plain loops, both from ggml-hexagon.cpp itself, then the control (one bit flipped), which must fail.
# An ARM machine is needed for the NEON half; elsewhere it tests the threads and the fp8 words.
set -e
H=$(cd "$(dirname "$0")" && pwd); B=$(mktemp -d); tr -d '\r' < "$1/src/ggml-hexagon/ggml-hexagon.cpp" > $B/h.cpp
awk '/^static void unpack_q4_0_quants\(/{p=1} /^static bool ggml_hexagon_is_conv2d_hmx_weight\(/{exit} p{print}' $B/h.cpp > $B/fast.inc
sed -e 's/^#if defined(__ARM_NEON) && defined(__aarch64__)/#if 0/' -e 's/^    const int n_threads = .*/    const int n_threads = 1; (void) bytes; const int nm_unused = 0 * (int) (/' -e 's/getenv("NM_F8_REPACK_SLOW") != nullptr/true/' $B/fast.inc > $B/plain.inc
sed -i '/nm_unused/{n;s/.*/        n);/}' $B/plain.inc
grep -q nm_unused $B/plain.inc && grep -q '|| true' $B/plain.inc && grep -q '^#if 0' $B/plain.inc || { echo "the host's code was not found"; exit 3; }
X="$1/src/ggml-hexagon"; grep -rhE '^ *#define HTP_MM_WEIGHT_TILE_SIZE' "$X" --include='*.h' | tr -d '\r' | sort -u > $B/need.inc
F=$(grep -rlE '^static inline .*hex_round_up\(' "$X" | head -1); tr -d '\r' < "$F" | awk '/^static inline .*hex_round_up\(/{p=1} p{print} p&&/}/{exit}' >> $B/need.inc
I="-std=c++17 -O2 -w -fpermissive -I$B -I$1/include -I$1/src -I$1/src/ggml-hexagon -I$1/src/ggml-hexagon/htp"
${CXX:-g++} $I "$H/t.cpp" $2 -lpthread -lm -o $B/t || exit 3
$B/t
${CXX:-g++} $I -DCONTROL "$H/t.cpp" $2 -lpthread -lm -o $B/c || exit 3
if $B/c > $B/c.txt; then echo "the control passed: the check is blind"; exit 1; fi; echo "control: $(grep -c FAIL $B/c.txt) failures, as it must"

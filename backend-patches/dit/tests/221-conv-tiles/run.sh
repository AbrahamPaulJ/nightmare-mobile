#!/bin/bash
# run.sh <ggml tree>: are a convolution's weights stored as HMX tiles exactly when the NPU session takes convolutions? The host's own conditions, taken
# out of ggml-hexagon.cpp, for each way the app starts a session.
set -e
H=$(cd "$(dirname "$0")" && pwd); B=$(mktemp -d); tr -d '\r' < "$1/src/ggml-hexagon/ggml-hexagon.cpp" > $B/h.cpp
for f in ggml_hexagon_is_conv2d_hmx_weight ggml_hexagon_conv2d_can_run repack_conv2d_f16_hmx_data; do
  awk "/^static .*$f\\(/{p=1} p{print} p&&/^}/{exit}" $B/h.cpp; done > $B/fns.inc
cond() { awk "/^static void ggml_backend_hexagon_buffer_$1_tensor\\(/{p=1} p&&/is_conv2d_hmx_weight\\(tensor\\)/{sub(/^ */,\"\"); sub(/\\) \\{\$/,\"\"); print; exit}" $B/h.cpp; }
for f in set get; do C=$(cond $f); [ -n "$C" ] || { echo "$f: condition not found"; exit 3; }
  echo "static bool ${f}_tiles(const ggml_tensor * tensor, const ggml_hexagon_session * sess) { return $C; }"; done > $B/cond.inc
awk '/^static bool ggml_hexagon_supported_conv2d\(/{p=1} p&&/A batch of images/{print "    return true;\n}"; exit} p{print}' $B/h.cpp > $B/supp.inc
grep -q 'return true' $B/supp.inc && grep -q repack_conv2d $B/fns.inc || { echo "the host's code was not found"; exit 3; }
cp "$H/t.cpp" $B; ${CXX:-g++} -std=c++17 -O1 -w -I$B -I"$1/include" $B/t.cpp ${CFLAGS_EXTRA:-} -o $B/t
[ -z "$SYNTAX_ONLY" ] || exit 0
BAD=0; for m in "0 79 0" "0 73 0" "0 69 1" "1 79 0" "1 73 1" "1 69 1"; do $B/t $m || BAD=1; done; NM_CONV_I8=0 $B/t 1 75 1 || BAD=1; exit $BAD

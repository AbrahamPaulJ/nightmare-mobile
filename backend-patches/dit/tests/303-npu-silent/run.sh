#!/bin/bash
# run.sh <ggml tree>: the NPU lives and never answers. The host's own flush_pending, taken out of ggml-hexagon.cpp, against a queue with a clock of its
# own: a silent NPU must end the run, and slow batches, an app Android had stopped and the limit switched off must not.
set -e
H=$(cd "$(dirname "$0")" && pwd); B=$(mktemp -d); tr -d '\r' < "$1/src/ggml-hexagon/ggml-hexagon.cpp" > $B/h.cpp
sed -n '/^void ggml_hexagon_session::flush_pending/,/^}/p' $B/h.cpp > $B/flush.inc
grep -E '^static int opt_(silence_s|test_silent)' $B/h.cpp > $B/opts.inc || echo 'static int opt_silence_s = 0, opt_test_silent = -1;' > $B/opts.inc
[ -s $B/flush.inc ] || { echo "the host's code was not found"; exit 3; }
sed -n '/^enum htp_status/,/^};/p' "$1/src/ggml-hexagon/htp/htp-ops.h" | tr -d '\r' > $B/status.inc
cp "$H/t.cpp" $B; ${CXX:-g++} -std=c++17 -O1 -w -I$B $B/t.cpp -o $B/t || exit 3
$B/t

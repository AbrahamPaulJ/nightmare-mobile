#!/bin/bash
# run.sh <ggml tree>: the NPU process dies while the host waits for its reply. The host's own flush_pending, dspqueue_create call and error callback,
# taken out of ggml-hexagon.cpp, against a queue that only times out. For the NPU series (dit/105) and the GPU one (dit/218).
set -e
H=$(cd "$(dirname "$0")" && pwd); B=$(mktemp -d); tr -d '\r' < "$1/src/ggml-hexagon/ggml-hexagon.cpp" > $B/h.cpp
sed -n '/^void ggml_hexagon_session::flush_pending/,/^}/p' $B/h.cpp > $B/flush.inc
sed -n '/^static void ggml_hexagon_queue_error/,/^}/p' $B/h.cpp > $B/callback.inc
sed -n '/^    err = dspqueue_create(/,/&queue);$/p' $B/h.cpp > $B/create.inc
[ -s $B/flush.inc ] && [ "$(grep -c dspqueue_create $B/create.inc)" = 1 ] || { echo "the host's code was not found"; exit 3; }
sed -n '/^enum htp_status/,/^};/p' "$1/src/ggml-hexagon/htp/htp-ops.h" | tr -d '\r' > $B/status.inc
cp "$H/t.cpp" $B; ${CXX:-g++} -std=c++17 -O1 -w -I$B $B/t.cpp ${CFLAGS_EXTRA:-} -o $B/t
if [ -z "$SYNTAX_ONLY" ]; then $B/t; fi

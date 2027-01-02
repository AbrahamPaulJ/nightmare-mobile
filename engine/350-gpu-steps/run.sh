#!/bin/bash
# run.sh <stable-diffusion.cpp tree>: dit/350, the steps a program of its own computes (t.cpp). About 25 s: some cases wait for a hang.
# With a second word, "faults", it also breaks the header in seven places, and the test has to notice each.
set -e
H=$(cd "$(dirname "$0")" && pwd); B=$(mktemp -d); mkdir -p $B/inc/pipeline
go() { ${CXX:-g++} -std=c++17 -O1 -w -pthread -DGGML_MAX_NAME=160 -I$B/inc -I"$1/src" -I"$1/include" -I"$1/ggml/include" -I"$1/thirdparty" "$H/t.cpp" -o $B/t && $B/t; }
go "$1"; [ "$2" = faults ] || exit 0
n=0; F="$1/src/pipeline/gpu_extern.hpp"
while IFS='~' read -r what from to; do
  python3 - "$F" $B/inc/pipeline/gpu_extern.hpp "$from" "$to" <<'P'
import sys
s = open(sys.argv[1], encoding='utf-8').read(); assert s.count(sys.argv[3]) == 1, sys.argv[3]; open(sys.argv[2], 'w', encoding='utf-8').write(s.replace(sys.argv[3], sys.argv[4]))
P
  if go "$1" > $B/log 2>&1; then echo "FAIL not noticed: $what"; n=1; elif grep -q ^FAIL $B/log; then echo "ok   noticed: $what: $(grep -m1 ^FAIL $B/log)"; else echo "FAIL it does not build or run: $what"; tail -5 $B/log; n=1; fi
done <<'L'
the program is never told to stop~MossExtern::write_all(s.p.to, "stop\n") && ~
the program stays after a picture~if (!MossExtern::env("NM_GPU_KEEP")) end(s, true);~
a short answer is taken~if (!ok) return lost("its answer cannot be read");~
Cancel does not reach the step~s.hooks.cancelled = std::move(cancelled);~
it waits without an end~if (waitpid(p.pid, nullptr, WNOHANG) != 0) return true;~if (waitpid(p.pid, nullptr, 0) != 0) return true;
another model gets the program that was kept~if (MossExtern::alive(s.p) && s.p.key != key) end(s, true);~
another model's weights draw~if (s.mark != mark) return lost(~if (false) return lost(
L
exit $n

#!/bin/bash
# run.sh <stable-diffusion.cpp tree> [faults]: dit/350, the steps a program of its own computes (t.cpp). About 30 s: some cases wait for a hang.
# With a second word, "faults", it also breaks the header in nine places, all at the same time, and the test has to notice each.
H=$(cd "$(dirname "$0")" && pwd); B=$(mktemp -d)
go() { mkdir -p "$2/inc/pipeline"; ${CXX:-g++} -std=c++17 -O1 -w -pthread -DGGML_MAX_NAME=160 -I"$2/inc" -I"$1/src" -I"$1/include" -I"$1/ggml/include" -I"$1/thirdparty" "$H/t.cpp" -o "$2/t" && "$2/t"; }
go "$1" "$B/0" || exit 1; [ "$2" = faults ] || exit 0
T=$1; F="$1/src/pipeline/gpu_extern.hpp"; n=0
broken() { # <number> <what> <from> <to>
  local D="$B/$1"; mkdir -p "$D/inc/pipeline"
  python3 - "$F" "$D/inc/pipeline/gpu_extern.hpp" "$3" "$4" <<'P' || { echo "FAIL not there to be broken: $2"; return; }
import sys
s = open(sys.argv[1], encoding='utf-8').read(); assert s.count(sys.argv[3]) == 1, sys.argv[3]; open(sys.argv[2], 'w', encoding='utf-8').write(s.replace(sys.argv[3], sys.argv[4]))
P
  if go "$T" "$D" > "$D/log" 2>&1; then echo "FAIL not noticed: $2"; elif grep -q ^FAIL "$D/log"; then echo "ok   noticed: $2: $(grep -m1 ^FAIL "$D/log")"; else echo "FAIL it does not build or run: $2"; tail -5 "$D/log"; fi
}
while IFS='~' read -r what from to; do n=$((n + 1)); broken $n "$what" "$from" "$to" > "$B/said-$n" & done <<'L'
the program is never told to stop~MossExtern::write_all(s.p.to, "stop\n") && ~
the program stays after a picture~if (!MossExtern::env("NM_GPU_KEEP")) end(s, true);~
a short answer is taken~if (!ok) return lost("its answer cannot be read");~
Cancel does not reach the step~s.hooks.cancelled = std::move(cancelled);~
it waits without an end~if (waitpid(p.pid, nullptr, WNOHANG) != 0) return true;~if (waitpid(p.pid, nullptr, 0) != 0) return true;
another model gets the program that was kept~if (MossExtern::alive(s.p) && s.p.key != key) end(s, true);~
another model's weights draw~if (s.mark != mark) return lost(~if (false) return lost(
the LoRAs are left out without a word~s.loras = list;~
the LoRAs of the picture before stay~unlink((dir + "/loras.txt").c_str());~
L
wait; cat "$B"/said-*; [ "$(cat "$B"/said-* | grep -c '^ok ')" = $n ] && ! grep -q ^FAIL "$B"/said-*

#!/bin/bash
# dit/333 without any model file: parts that write straight into the next part's input give the bytes of parts that are copied, and of the whole graph.
# usage: run.sh <folder of tests/253-wan-fused/run.sh: its KEEP, with the built tree t in it>
# Must hold: one hash a step, whole, copied and handed over; 7 of 9 outputs handed over, the two that share memory copied; all copied with
# NM_CUT_HANDOFF=0, and with ops that go through a scheduler (work on the processor between the NPU's); and a copy that writes into a buffer still read is caught.
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd); w=$(cd "$1" && pwd); cd "$w/t" || exit 1; o=$w/333; mkdir -p "$o"; bad=0
libs=$(find bc -name '*.a' | sort | tr '\n' ' '); F="-std=c++17 -O1 -w -fno-access-control -DGGML_MAX_NAME=160"; I="-I. -Isrc -Isrc/core -Iinclude -Iggml/include -Ithirdparty"
python3 - "$o" <<'P' || exit 1
import re, sys
o = sys.argv[1]
def copy(name, src, a, b):  # a regular expression that must fit exactly once
    s, n = re.subn(a, b, open(src).read(), flags=re.S); assert n == 1, (name, n); open(f"{o}/{name}.cpp", "w").write(s)
# the CPU never runs in parts by itself
copy("pieces", "src/core/ggml_runner.cpp", r"const bool segmented = .*?;", "const bool segmented = plan.valid && plan.has_cuts && plan.segments.size() > 1;")
copy("sched", "src/core/compute_workspace.cpp", r"(bool ComputeWorkspace::needs_scheduler\(ggml_cgraph\* graph\) const \{)", r"\1 return true;")
copy("early", "src/core/runner_cache.cpp", r"target->data( *)= entry->tensor->data;", "target->data = tensors_.empty() ? entry->tensor->data : tensors_.begin()->second->tensor->data;")
P
for f in pieces sched early; do g++ $F $I -c "$o/$f.cpp" -o "$o/$f.o" & done; wait
link() { g++ $F $I "$here/t.cpp" "${@:2}" -o "$o/t-$1" -Wl,--start-group $libs -Wl,--end-group -fopenmp -lpthread -ldl || { echo "FAIL $1 did not link"; exit 1; }; }
link whole; link pieces "$o/pieces.o"; link sched "$o/pieces.o" "$o/sched.o"; link early "$o/pieces.o" "$o/early.o"
tell() { env "${@:3}" "$o/t-$2" > "$o/$1.txt" 2> "$o/$1.log" || { echo "FAIL $1 ended badly"; tail -5 "$o/$1.log"; bad=1; }; echo "$1: $(tr '\n' ';' < "$o/$1.txt")"; }
tell whole whole -u NM_CUT_HANDOFF; tell copied pieces NM_CUT_HANDOFF=0; tell handed pieces -u NM_CUT_HANDOFF; tell sched sched -u NM_CUT_HANDOFF; tell early early -u NM_CUT_HANDOFF
head -1 "$o/handed.log"
hashes() { cut -d' ' -f1 "$o/$1.txt"; }
is() { if [ "$(cut -d' ' -f2- "$o/$1.txt" | sort -u)" = "$2" ]; then echo "ok   $1: handed over, copied = $2"; else echo "FAIL $1: not $2 at every step"; bad=1; fi; }
is whole "0 0"; is copied "0 9"; is handed "7 2"; is sched "0 9"
[ "$(hashes whole | sort -u | wc -l)" = 3 ] && echo "ok   three steps, three outputs" || { echo "FAIL the steps do not differ"; bad=1; }
for n in copied handed sched; do cmp -s <(hashes whole) <(hashes $n) && echo "ok   $n: the whole graph's bytes" || { echo "FAIL $n: other bytes than the whole graph"; bad=1; }; done
cmp -s <(hashes whole) <(hashes early) && { echo "FAIL a buffer overwritten while still read is not caught"; bad=1; } || echo "ok   a buffer overwritten while still read is caught"
[ $bad = 0 ] && echo PASS || echo FAIL; exit $bad

#!/bin/bash
# dit/338 without any model file: a model whose later parts pass another shape makes few new buffers, and its bytes stay those of the whole graph.
# usage: run.sh <folder of tests/253-wan-fused/run.sh: its KEEP, with the built tree t in it>
# Must hold: one hash a step, whole, copied and handed over; 6 new buffers a step for 32 outputs (2 for each of the 3 shapes), at most 4 spares at any time;
# the rule as it was, where the newest went, makes 20 or more; and a spare given out while it is still read is caught.
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd); w=$(cd "$1" && pwd); cd "$w/t" || exit 1; o=$w/338; mkdir -p "$o"; bad=0
libs=$(find bc -name '*.a' | sort | tr '\n' ' '); F="-std=c++17 -O1 -w -fno-access-control -DGGML_MAX_NAME=160"; I="-I. -Isrc -Isrc/core -Iinclude -Iggml/include -Ithirdparty"
python3 - "$o" <<'P' || exit 1
import re, sys
o = sys.argv[1]
def copy(name, src, *pairs):  # regular expressions that must fit exactly once
    s = open(src).read()
    for a, b in pairs:
        s, n = re.subn(a, b, s, flags=re.S); assert n == 1, (name, a, n)
    open(f"{o}/{name}.cpp", "w").write(s)
copy("pieces", "src/core/ggml_runner.cpp", (r"const bool segmented = .*?;", "const bool segmented = plan.valid && plan.has_cuts && plan.segments.size() > 1;"))  # the CPU never runs in parts by itself
push = r"if \(spare_\.size\(\) >= 4\) \{\s*spare_\.erase\(spare_\.begin\(\)\);\s*\}\s*spare_\.push_back\(std::move\(it->second\)\);"
copy("limit", "src/core/runner_cache.cpp", (push, "if (spare_.size() >= 4) { spare_.erase(spare_.begin()); } spare_.push_back(std::move(it->second)); GGML_ASSERT(spare_.size() <= 4);"))
copy("before", "src/core/runner_cache.cpp", (push, "if (spare_.size() < 4) { spare_.push_back(std::move(it->second)); }"))
copy("early", "src/core/runner_cache.cpp", (r"target->data( *)= entry->tensor->data;", "target->data = tensors_.empty() || ggml_nbytes(tensors_.begin()->second->tensor) < ggml_nbytes(target) ? entry->tensor->data : tensors_.begin()->second->tensor->data;"))
P
for f in pieces limit before early; do g++ $F $I -c "$o/$f.cpp" -o "$o/$f.o" & done; wait
link() { g++ $F $I "$here/t.cpp" "${@:2}" -o "$o/t-$1" -Wl,--start-group $libs -Wl,--end-group -fopenmp -lpthread -ldl || { echo "FAIL $1 did not link"; exit 1; }; }
link whole; link pieces "$o/pieces.o" "$o/limit.o"; link before "$o/pieces.o" "$o/before.o"; link early "$o/pieces.o" "$o/early.o"
tell() { env "${@:3}" "$o/t-$2" > "$o/$1.txt" 2> "$o/$1.log" || { echo "FAIL $1 ended badly"; tail -5 "$o/$1.log"; bad=1; }; echo "$1: $(tr '\n' ';' < "$o/$1.txt")"; }
tell whole whole -u NM_CUT_HANDOFF; tell copied pieces NM_CUT_HANDOFF=0; tell handed pieces -u NM_CUT_HANDOFF; tell before before -u NM_CUT_HANDOFF; tell early early -u NM_CUT_HANDOFF
is() { if [ "$(cut -d' ' -f2-4 "$o/$1.txt" | sort -u)" = "$2" ]; then echo "ok   $1: handed over, copied, new buffers = $2"; else echo "FAIL $1: not $2 at every step"; bad=1; fi; }
is whole "0 0 0"; is copied "0 32 6"; is handed "32 0 6"
[ "$(cut -d' ' -f4 "$o/before.txt" | sort -n | head -1)" -ge 20 ] 2>/dev/null && echo "ok   the rule as it was makes $(cut -d' ' -f4 "$o/before.txt" | paste -sd' ') new buffers" || { echo "FAIL the rule as it was does not show"; bad=1; }
grep -q BAD-NUMBERS "$o"/*.txt && { echo "FAIL numbers that are none"; bad=1; }
hashes() { cut -d' ' -f1 "$o/$1.txt"; }
[ "$(hashes whole | sort -u | wc -l)" = 3 ] && echo "ok   three steps, three outputs" || { echo "FAIL the steps do not differ"; bad=1; }
for n in copied handed before; do cmp -s <(hashes whole) <(hashes $n) && echo "ok   $n: the whole graph's bytes" || { echo "FAIL $n: other bytes than the whole graph"; bad=1; }; done
cmp -s <(hashes whole) <(hashes early) && { echo "FAIL a buffer overwritten while still read is not caught"; bad=1; } || echo "ok   a buffer overwritten while still read is caught"
[ $bad = 0 ] && echo PASS || echo FAIL; exit $bad

#!/bin/bash
# dit/339 without any model file: Krea 2 in parts makes the timestep's vectors once a step, and its picture stays the same to the byte.
# usage: run.sh <folder of tests/253-wan-fused/run.sh: its KEEP, with the built tree t in it>
# Must hold: one hash a step, whole and in parts, with the switch on and off, for a picture, other step counts, both kinds of edit (a reference with
# vectors of its own, and with the picture's) and LoRAs on the layers that make them, in turns in one run; one part that makes them (on by itself), six with
# NM_KREA_TIME_ONCE=0; and three broken copies are caught: the reference given the picture's vector, the last layer given the blocks', the vector kept over steps.
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd); w=$(cd "$1" && pwd); cd "$w/t" || exit 1; o=$w/339; mkdir -p "$o"; bad=0
libs=$(find bc -name '*.a' | sort | tr '\n' ' '); F="-std=c++17 -O1 -w -fno-access-control -DGGML_MAX_NAME=160"; I="-I. -Isrc -Isrc/core -Iinclude -Iggml/include -Ithirdparty"
python3 - "$o" <<'P' || exit 1
import os, re, sys
o = sys.argv[1]
def copy(name, src, *pairs):  # regular expressions that must fit exactly once
    s = open(src).read()
    for a, b in pairs:
        s, n = re.subn(a, b, s, flags=re.S); assert n == 1, (name, a, n)
    os.makedirs(os.path.dirname(f"{o}/{name}"), exist_ok=True); open(f"{o}/{name}", "w").write(s)
copy("pieces.cpp", "src/core/ggml_runner.cpp", (r"const bool segmented = .*?;", "const bool segmented = plan.valid && plan.has_cuts && plan.segments.size() > 1;"),  # the CPU never runs in parts by itself
     (r"(bool GGMLRunner::runner_start\(\) \{)", r"extern int nm_time_parts;\n\1"),
     (r"(\n        lap\(T_BIND\);)", r"""
        if (segmented) { for (int i = 0; i < ggml_graph_n_nodes(segment_graph); i++) { auto w = ggml_graph_node(segment_graph, i)->src[0]; if (w != nullptr && strstr(w->name, "tmlp.0.weight") != nullptr) { nm_time_parts++; break; } } }\1"""))
k = "src/model/diffusion/krea2.hpp"
copy("one-vector/model/diffusion/krea2.hpp", k, (r"mark_graph_cut\(tvec_0, \"krea2\.prelude\", \"tvec_0\"\);", 'mark_graph_cut(tvec_0, "krea2.prelude", "tvec_0"); tvec_0 = tvec_0 == nullptr ? nullptr : tvec;'))
copy("kept/model/diffusion/krea2.hpp", k, (r"mark_graph_cut\(tvec_0, \"krea2\.prelude\", \"tvec_0\"\);", 'mark_graph_cut(tvec_0, "krea2.prelude", "tvec_0"); if (auto was = ctx->get_cache_tensor("tv")) { tvec = was; } else { ctx->cache_tensor("tv", tvec); }'))
copy("wrong-last/model/diffusion/krea2.hpp", k, (r"hidden_states = last->forward\(ctx, hidden_states, t\);", "hidden_states = last->forward(ctx, hidden_states, ggml_view_3d(ctx->ggml_ctx, tvec, t->ne[0], 1, t->ne[2], tvec->nb[1], tvec->nb[2], 0));"))
P
g++ $F $I -c "$o/pieces.cpp" -o "$o/pieces.o" || { echo "FAIL the runner's copy did not compile"; exit 1; }
link() { g++ $F ${2:+-I"$2"} $I "$here/t.cpp" ${3:-} -o "$o/t-$1" -Wl,--start-group $libs -Wl,--end-group -fopenmp -lpthread -ldl || { echo "FAIL $1 did not link"; return 1; }; }
pids=(); link whole "" & pids+=($!); link pieces "" "$o/pieces.o" & pids+=($!); link one-vector "$o/one-vector" "$o/pieces.o" & pids+=($!); link wrong-last "$o/wrong-last" "$o/pieces.o" & pids+=($!); link kept "$o/kept" "$o/pieces.o" & pids+=($!)
for p in "${pids[@]}"; do wait "$p" || exit 1; done
tell() { env "${@:3}" "$o/t-$2" > "$o/$1.txt" 2> "$o/$1.log" || { echo "FAIL $1 ended badly"; tail -5 "$o/$1.log"; bad=1; }; echo "$1: $(tr '\n' ';' < "$o/$1.txt")"; }
tell whole whole -u NM_KREA_TIME_ONCE; tell off pieces NM_KREA_TIME_ONCE=0; tell on pieces -u NM_KREA_TIME_ONCE; tell one-vector one-vector -u NM_KREA_TIME_ONCE; tell wrong-last wrong-last -u NM_KREA_TIME_ONCE; tell kept kept -u NM_KREA_TIME_ONCE
parts() { grep -v '^lora' "$o/$1.txt" | cut -d' ' -f3 | sort -u | paste -sd' '; }
for x in "whole 0" "off 6" "on 1"; do set -- $x; [ "$(parts $1)" = "$2" ] && echo "ok   $1: $2 parts make the vectors, at every step" || { echo "FAIL $1: $(parts $1) parts make the vectors, not $2"; bad=1; }; done
hashes() { grep "^${2:-}" "$o/$1.txt" | cut -d' ' -f1,2; }
h() { grep "^$2 " "$o/$1.txt" | cut -d' ' -f2; }
# 16 steps; the same again are picture.1.00 = steps.1.00 = lora.none, and lora.one = lora.one-again: 13 different ones
[ "$(wc -l < "$o/whole.txt")" = 16 ] && [ "$(hashes whole | cut -d' ' -f2 | sort -u | wc -l)" = 13 ] && [ "$(h whole lora.none)" = "$(h whole picture.1.00)" ] && [ "$(h whole lora.one)" = "$(h whole lora.one-again)" ] && echo "ok   every time, edit and LoRA gives its own output" || { echo "FAIL times, edits or LoRAs do not differ as they must"; bad=1; }
grep -q BAD-NUMBERS "$o"/*.txt && { echo "FAIL numbers that are none"; bad=1; }
for n in off on; do cmp -s <(hashes whole) <(hashes $n) && echo "ok   $n: the whole graph's bytes" || { echo "FAIL $n: other bytes than the whole graph"; bad=1; }; done
cmp -s <(hashes whole picture) <(hashes one-vector picture) && ! cmp -s <(hashes whole zero) <(hashes one-vector zero) && echo "ok   a reference with the picture's vector is caught" || { echo "FAIL a reference with the picture's vector is not caught"; bad=1; }
cmp -s <(hashes whole picture) <(hashes wrong-last picture) && { echo "FAIL a last layer with the blocks' vector is not caught"; bad=1; } || echo "ok   a last layer with the blocks' vector is caught"
for x in picture.0.70 steps.0.85 lora.one; do [ "$(h whole $x)" != "$(h kept $x)" ] && echo "ok   a vector kept over the steps is caught: $x" || { echo "FAIL a vector kept over the steps is not caught: $x"; bad=1; }; done
[ $bad = 0 ] && echo PASS || echo FAIL; exit $bad

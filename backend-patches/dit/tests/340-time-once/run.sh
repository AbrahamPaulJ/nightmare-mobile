#!/bin/bash
# dit/340 without any model file: Wan and Qwen Image 2.1 in parts make the timestep's values once a step, and the output stays the same to the byte.
# usage: run.sh <folder of tests/253-wan-fused/run.sh: its KEEP, with the built tree t in it>
# Must hold, for each model: one hash a step, whole and in parts, with the switch on and off, for other times and step counts, a start image (Wan: a second
# pair of values) or a reference picture (Qwen), and LoRAs on the layers that make them, in turns in one run; one part that makes them (on by itself), six
# without NM_TIME_ONCE=1. Three broken copies are caught: the second time given the first one's values, the last layer given wrong ones, values kept over steps.
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd); w=$(cd "$1" && pwd); cd "$w/t" || exit 1; o=$w/340; mkdir -p "$o"; bad=0
libs=$(find bc -name '*.a' | sort | tr '\n' ' '); F="-std=c++17 -O1 -w -fno-access-control -DGGML_MAX_NAME=160"; I="-I. -Isrc -Isrc/core -Iinclude -Iggml/include -Ithirdparty"
python3 - "$o" <<'P' || exit 1
import os, re, sys
o = sys.argv[1]
def copy(name, src, *pairs):  # regular expressions that must fit exactly once
    s = open(src).read()
    for a, b in pairs:
        s, n = re.subn(a, lambda m: m.expand(b) if "\\1" in b else b, s, flags=re.S); assert n == 1, (name, a, n)
    os.makedirs(os.path.dirname(f"{o}/{name}"), exist_ok=True); open(f"{o}/{name}", "w").write(s)
copy("pieces.cpp", "src/core/ggml_runner.cpp", (r"const bool segmented = .*?;", "const bool segmented = plan.valid && plan.has_cuts && plan.segments.size() > 1;"),  # the CPU never runs in parts by itself
     (r"(bool GGMLRunner::runner_start\(\) \{)", r"extern int nm_time_parts;\n\1"),
     (r"(\n        lap\(T_BIND\);)", r"""
        if (segmented) { for (int i = 0; i < ggml_graph_n_nodes(segment_graph); i++) { auto w = ggml_graph_node(segment_graph, i)->src[0]; if (w != nullptr && (strstr(w->name, "time_embedding.0.weight") != nullptr || strstr(w->name, "timestep_embedder.linear_1.weight") != nullptr)) { nm_time_parts++; break; } } }\1"""))
d = "model/diffusion/"; q, v = "src/" + d + "qwen_image_2_1.hpp", "src/" + d + "wan.hpp"
qm, vm = 'mark_step_value(modulation, "qwen_image_2_1.prelude", "modulation");', 'mark_step_value(e0_rest, "wan.prelude", "e0_rest");'
keep = lambda x: f' if (auto was = ctx->get_cache_tensor("tv")) {{ {x} = was; }} else {{ ctx->cache_tensor("tv", {x}); }}'
copy("one-time/" + d + "qwen_image_2_1.hpp", q, (re.escape(qm), qm + " { auto row = ggml_view_2d(ctx->ggml_ctx, modulation, modulation->ne[0], 1, modulation->nb[1], 0); modulation = ggml_concat(ctx->ggml_ctx, row, row, 1); }"))
copy("one-time/" + d + "wan.hpp", v, (re.escape(vm), vm + " if (e0_rest != nullptr) { e0_rest = e0; }"))
copy("kept/" + d + "qwen_image_2_1.hpp", q, (re.escape(qm), qm + keep("modulation")))
copy("kept/" + d + "wan.hpp", v, (re.escape(vm), vm + keep("e0")))
copy("wrong-last/" + d + "qwen_image_2_1.hpp", q, (r"ggml_ext_chunk\(ctx->ggml_ctx, time, 2, 1\)\[0\]", "ggml_ext_chunk(ctx->ggml_ctx, time, 2, 1)[1]"))
copy("wrong-last/" + d + "wan.hpp", v, (r"head->forward\(ctx, x, e, e_rest, frame_tokens\)", "head->forward(ctx, x, ggml_view_2d(ctx->ggml_ctx, e0, e0->ne[0], 1, e0->nb[1], 0), e_rest, frame_tokens)"))
P
g++ $F $I -c "$o/pieces.cpp" -o "$o/pieces.o" || { echo "FAIL the runner's copy did not compile"; exit 1; }
link() { g++ $F ${2:+-I"$2"} $I "$here/t.cpp" ${3:-} -o "$o/t-$1" -Wl,--start-group $libs -Wl,--end-group -fopenmp -lpthread -ldl || { echo "FAIL $1 did not link"; return 1; }; }
pids=(); link whole "" & pids+=($!); link pieces "" "$o/pieces.o" & pids+=($!)
for p in "${pids[@]}"; do wait "$p" || exit 1; done; pids=()
for n in one-time wrong-last kept; do link $n "$o/$n" "$o/pieces.o" & pids+=($!); done
for p in "${pids[@]}"; do wait "$p" || exit 1; done
for m in wan qwen; do
  tell() { env "${@:3}" "$o/t-$2" $m > "$o/$m-$1.txt" 2> "$o/$m-$1.log" || { echo "FAIL $m $1 ended badly"; tail -5 "$o/$m-$1.log"; bad=1; }; echo "$m $1: $(tr '\n' ';' < "$o/$m-$1.txt")"; }
  tell whole whole -u NM_TIME_ONCE; tell off pieces -u NM_TIME_ONCE; tell on pieces NM_TIME_ONCE=1; for n in one-time wrong-last kept; do tell $n $n NM_TIME_ONCE=1; done
  parts() { grep -v '^lora' "$o/$m-$1.txt" | cut -d' ' -f3 | sort -u | paste -sd' '; }
  for x in "whole 0" "off 6" "on 1"; do set -- $x; [ "$(parts $1)" = "$2" ] && echo "ok   $m $1: $2 parts make the values, at every step" || { echo "FAIL $m $1: $(parts $1) parts make the values, not $2"; bad=1; }; done
  hashes() { grep "^${2:-}" "$o/$m-$1.txt" | cut -d' ' -f1,2; }
  h() { grep "^$2 " "$o/$m-$1.txt" | cut -d' ' -f2; }
  # 15 steps; the same again are plain.1.00 = steps.1.00 = lora.none, and lora.one = lora.one-again: 12 different ones
  [ "$(wc -l < "$o/$m-whole.txt")" = 15 ] && [ "$(hashes whole | cut -d' ' -f2 | sort -u | wc -l)" = 12 ] && [ "$(h whole lora.none)" = "$(h whole plain.1.00)" ] && [ "$(h whole lora.one)" = "$(h whole lora.one-again)" ] && echo "ok   $m: every time, picture and LoRA gives its own output" || { echo "FAIL $m: times, pictures or LoRAs do not differ as they must"; bad=1; }
  grep -qE "BAD-NUMBERS|FAILED" "$o/$m"-*.txt && { echo "FAIL $m: no output, or numbers that are none"; bad=1; }
  for n in off on; do cmp -s <(hashes whole) <(hashes $n) && echo "ok   $m $n: the whole graph's bytes" || { echo "FAIL $m $n: other bytes than the whole graph"; bad=1; }; done
  # at time 0 both times are the same, so there the copy is right: it is the values that tell, not the graph
  [ "$(h whole image.0.70)" != "$(h one-time image.0.70)" ] && [ "$(h whole image.0.00)" = "$(h one-time image.0.00)" ] && echo "ok   $m: the second time with the first one's values is caught" || { echo "FAIL $m: the second time with the first one's values is not caught"; bad=1; }
  [ "$(h whole plain.0.70)" != "$(h wrong-last plain.0.70)" ] && echo "ok   $m: a last layer with wrong values is caught" || { echo "FAIL $m: a last layer with wrong values is not caught"; bad=1; }
  for x in plain.0.70 steps.0.85 lora.one; do [ "$(h whole $x)" != "$(h kept $x)" ] && echo "ok   $m: values kept over the steps are caught: $x" || { echo "FAIL $m: values kept over the steps are not caught: $x"; bad=1; }; done
done
[ $bad = 0 ] && echo PASS || echo FAIL; exit $bad

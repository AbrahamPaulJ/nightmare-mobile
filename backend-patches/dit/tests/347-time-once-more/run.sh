#!/bin/bash
# dit/347 without any model file: FLUX.3, Ideogram 4 and MOSS-Image in parts make the timestep's values once a step, and the output stays the same to the byte.
# usage: run.sh <folder of tests/253-wan-fused/run.sh: its KEEP, with the built tree t in it>
# Must hold, for each model: one hash a step, whole and in parts, with the switch on and off, for other times and step counts, a reference picture, and LoRAs on
# the layers that make the values, in turns in one run; one part that makes them with NM_TIME_ONCE=1, every block and the last layer without.
# Broken copies are caught: the clean tokens given the noisy ones' time (FLUX.3, MOSS), the last layer given wrong values, values kept over steps.
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd); w=$(cd "$1" && pwd); cd "$w/t" || exit 1; o=$w/347; mkdir -p "$o"; bad=0
libs=$(find bc -name '*.a' | sort | tr '\n' ' '); F="-std=c++17 -O1 -w -fno-access-control -DGGML_MAX_NAME=160"; I="-I$o -I. -Isrc -Isrc/core -Iinclude -Iggml/include -Ithirdparty"
python3 - "$o" "$here" <<'P' || exit 1
import os, re, sys
o, here = sys.argv[1:]
def put(name, s):
    os.makedirs(os.path.dirname(f"{o}/{name}"), exist_ok=True); open(f"{o}/{name}", "w").write(s)
def copy(name, src, *pairs):  # texts that must be there exactly once
    s = open(src).read()
    for a, b in pairs:
        assert s.count(a) == 1, (name, a, s.count(a)); s = s.replace(a, b)
    put(name, s)
copy("base.cpp", f"{here}/../340-time-once/t.cpp", ("int main(int argc, char** argv) {", "int main_of_340(int argc, char** argv) {"), ('"../333-cut-handoff/t.cpp"', f'"{here}/../333-cut-handoff/t.cpp"'))
s = open("src/core/ggml_runner.cpp").read()
for a, b in ((r"const bool segmented = .*?;", "const bool segmented = plan.valid && plan.has_cuts && plan.segments.size() > 1;"),  # the CPU never runs in parts by itself
             (r"bool GGMLRunner::runner_start\(\) \{", "extern int nm_time_parts;\nbool GGMLRunner::runner_start() {"),
             (r"\n        lap\(T_BIND\);", """
        if (segmented) { for (int i = 0; i < ggml_graph_n_nodes(segment_graph); i++) { auto w = ggml_graph_node(segment_graph, i)->src[0]; if (w != nullptr && (strstr(w->name, ".time_in.in_layer.weight") != nullptr || strstr(w->name, "t_embedding.mlp_in.weight") != nullptr || strstr(w->name, "time_embedding.0.weight") != nullptr)) { nm_time_parts++; break; } } }
        lap(T_BIND);""")):
    s, n = re.subn(a, lambda m: b, s, flags=re.S); assert n == 1, (a, n)
put("pieces.cpp", s)
d = "model/diffusion/"; f, i, m = (d + n for n in ("flux3.hpp", "ideogram4.hpp", "moss_image.hpp"))
fm, im, mm = ('mark_step_value(image_vec, "flux3.prelude", "image_vec");', 'mark_step_value(adaln_input, "ideogram4.prelude", "adaln_input");', 'mark_step_value(head, "moss_image.prelude", "head");')
keep = lambda x: f' if (auto was = ctx->get_cache_tensor("tv")) {{ {x} = was; }} else {{ ctx->cache_tensor("tv", {x}); }}'
copy("one-time/" + f, "src/" + f, ("auto vec         = m == 0 ? image_vec : clean_vec;", "auto vec = image_vec;"))
copy("one-time/" + m, "src/" + m, ('mark_step_value(mod0, "moss_image.prelude", "mod0");', 'mark_step_value(mod0, "moss_image.prelude", "mod0"); mod0 = mod;'))
copy("one-time/" + i, "src/" + i)
copy("wrong-last/" + f, "src/" + f, ("token_slice(gc, joint, 0, lengths[0]), image_vec)", "token_slice(gc, joint, 0, lengths[0]), clean_vec)"))
copy("wrong-last/" + i, "src/" + i, ("h = final_layer->forward(ctx, h, adaln_input);", "h = final_layer->forward(ctx, h, ggml_scale(ctx->ggml_ctx, adaln_input, 1.5f));"))
copy("wrong-last/" + m, "src/" + m, ("auto shift = ggml_ext_slice(c, head, 0, 0, config.dim);", "auto shift = ggml_ext_slice(c, mod, 0, 0, config.dim);"))
copy("kept/" + f, "src/" + f, (fm, fm + keep("image_vec")))
copy("kept/" + i, "src/" + i, (im, im + keep("adaln_input")))
copy("kept/" + m, "src/" + m, (mm, mm + keep("mod")))
P
g++ $F $I -c "$o/pieces.cpp" -o "$o/pieces.o" || { echo "FAIL the runner's copy did not compile"; exit 1; }
link() { g++ $F ${2:+-I"$2"} $I "$here/t.cpp" ${3:-} -o "$o/t-$1" -Wl,--start-group $libs -Wl,--end-group -fopenmp -lpthread -ldl || { echo "FAIL $1 did not link"; return 1; }; }
pids=(); link whole "" & pids+=($!); link pieces "" "$o/pieces.o" & pids+=($!)
for p in "${pids[@]}"; do wait "$p" || exit 1; done; pids=()
for n in one-time wrong-last kept; do link $n "$o/$n" "$o/pieces.o" & pids+=($!); done
for p in "${pids[@]}"; do wait "$p" || exit 1; done
for m in flux3 ideogram moss; do
  tell() { env "${@:3}" "$o/t-$2" $m > "$o/$m-$1.txt" 2> "$o/$m-$1.log" || { echo "FAIL $m $1 ended badly"; tail -5 "$o/$m-$1.log"; bad=1; }; echo "$m $1: $(tr '\n' ';' < "$o/$m-$1.txt")"; }
  tell whole whole -u NM_TIME_ONCE; tell off pieces -u NM_TIME_ONCE; tell on pieces NM_TIME_ONCE=1; for n in one-time wrong-last kept; do tell $n $n NM_TIME_ONCE=1; done
  parts() { grep "^$2" "$o/$m-$1.txt" | cut -d' ' -f3 | sort -u | paste -sd' '; }  # words only, with a picture
  [ $m = flux3 ] && every="8 10" || every="6 6"
  for x in "whole 0 0" "off $every" "on 1 1"; do set -- $x
    [ "$(parts $1 plain)" = "$2" ] && [ "$(parts $1 steps)" = "$2" ] && [ "$(parts $1 image)" = "$3" ] && echo "ok   $m $1: $2 parts make the values, $3 with a picture, at every step" || { echo "FAIL $m $1: $(parts $1 plain) and $(parts $1 image) parts make the values, not $2 and $3"; bad=1; }
  done
  hashes() { cut -d' ' -f1,2 "$o/$m-$1.txt"; }
  h() { grep "^$2 " "$o/$m-$1.txt" | cut -d' ' -f2; }
  # 15 steps; the same again are plain.1.00 = steps.1.00 = lora.none, and lora.one = lora.one-again: 12 different ones
  [ "$(wc -l < "$o/$m-whole.txt")" = 15 ] && [ "$(hashes whole | cut -d' ' -f2 | sort -u | wc -l)" = 12 ] && [ "$(h whole lora.none)" = "$(h whole plain.1.00)" ] && [ "$(h whole lora.one)" = "$(h whole lora.one-again)" ] && echo "ok   $m: every time, picture and LoRA gives its own output" || { echo "FAIL $m: times, pictures or LoRAs do not differ as they must"; bad=1; }
  grep -qE "BAD-NUMBERS|FAILED" "$o/$m"-*.txt && { echo "FAIL $m: no output, or numbers that are none"; bad=1; }
  for n in off on; do cmp -s <(hashes whole) <(hashes $n) && echo "ok   $m $n: the whole graph's bytes" || { echo "FAIL $m $n: other bytes than the whole graph"; bad=1; }; done
  # at time 0 both times are the same, so there the copy is right: it is the values that tell, not the graph. Ideogram has one time only
  if [ $m != ideogram ]; then [ "$(h whole image.0.70)" != "$(h one-time image.0.70)" ] && [ "$(h whole image.0.00)" = "$(h one-time image.0.00)" ] && echo "ok   $m: clean tokens with the noisy ones' time are caught" || { echo "FAIL $m: clean tokens with the noisy ones' time are not caught"; bad=1; }; fi
  [ "$(h whole plain.0.70)" != "$(h wrong-last plain.0.70)" ] && echo "ok   $m: a last layer with wrong values is caught" || { echo "FAIL $m: a last layer with wrong values is not caught"; bad=1; }
  for x in plain.0.70 steps.0.85 lora.one; do [ "$(h whole $x)" != "$(h kept $x)" ] && echo "ok   $m: values kept over the steps are caught: $x" || { echo "FAIL $m: values kept over the steps are not caught: $x"; bad=1; }; done
done
[ $bad = 0 ] && echo PASS || echo FAIL; exit $bad

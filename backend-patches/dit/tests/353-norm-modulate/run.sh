#!/bin/bash
# dit/353 without any model file: a block of Krea 2 (a picture, and an edit with two sets of values), Anima, Klein, Z-Image and MOSS, its norms done inside the
# modulation against the separate ops. usage: run.sh <folder of tests/253-wan-fused/run.sh: its KEEP, with the built tree t in it>
# Must hold: nothing changes unless NM_NORM_MODULATE=1; with it every norm in front of a modulation is taken in, with its weights, and the block's output stays
# the same to 0.01 %; and three broken copies are caught in the models they touch: a wrong epsilon, the weights left out, the mean left in.
# And dit/354: NM_SIGMOID_GATE=1 makes Krea 2's gate one op (none without it, none in the other models), the same to 0.01 %, a gate with its inputs swapped is caught.
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd); w=$(cd "$1" && pwd); cd "$w/t" || exit 1; o=$w/353; mkdir -p "$o/inc"
printf '#define GGML_VERSION "t"\n#define GGML_COMMIT "t"\n' > "$o/inc/ggml-version.h"  # cmake writes this one
libs=$(find bc -name '*.a' | sort | tr '\n' ' '); D="-DGGML_MAX_NAME=160"; I="-I$o/inc -I. -Isrc -Isrc/core -Iinclude -Iggml/include -Iggml/src -Iggml/src/ggml-cpu -Ithirdparty"
python3 - "$o" <<'P' || exit 1
import sys
s = open("ggml/src/ggml.c").read()
for name, a, b in (("eps", "ggml_set_op_params_f32(m, 2, ggml_get_op_params_f32(n, 0));", "ggml_set_op_params_f32(m, 2, 0.05f);"), ("weight", "m->src[5] = w;", "m->src[5] = NULL;"),
                   ("mean", "ggml_set_op_params_i32(m, 1, n->op == GGML_OP_RMS_NORM ? 1 : 2);", "ggml_set_op_params_i32(m, 1, 1);")):
    assert s.count(a) == 1, name
    open(f"{sys.argv[1]}/{name}.c", "w").write(s.replace(a, b))
P
g++ -std=c++17 -O1 -w $D $I -c "$here/t.cpp" -o "$o/t.o" || { echo "FAIL the test did not compile"; exit 1; }
# only here the CPU offers the gate, and it is built with the two switches' own file
python3 - "$o" <<'P' || exit 1
import sys
p = "ggml/src/ggml-cpu/ggml-cpu.cpp"; s = open(p).read(); a = "return op->type == GGML_TYPE_F32 && ggml_get_op_params_i32(op, 1) == 0;"; assert s.count(a) == 1
open(f"{sys.argv[1]}/offer.cpp", "w").write(s.replace(a, "return op->type == GGML_TYPE_F32 && ggml_get_op_params_i32(op, 1) != 1;"))
s = open("ggml/src/ggml.c").read(); a = "    result->src[0] = x;\n    result->src[1] = g;"; assert s.count(a) == 1
open(f"{sys.argv[1]}/swap.c", "w").write(s.replace(a, "    result->src[0] = g;\n    result->src[1] = x;"))
P
g++ -std=c++17 -O1 -w $D $I -c "$o/offer.cpp" -o "$o/offer.o" || { echo "FAIL the CPU's file did not compile"; exit 1; }
link() { [ "$1" = good ] || gcc -O1 -w $D -D_GNU_SOURCE $I -c "$o/$1.c" -o "$o/$1.o" || return 1
  g++ "$o/t.o" "$o/offer.o" $([ "$1" = good ] || echo "$o/$1.o") -o "$o/t-$1" -Wl,--start-group $libs -Wl,--end-group -fopenmp -lpthread -ldl; }
for n in good eps weight mean swap; do link $n || { echo "FAIL $n did not link"; exit 1; }; done
python3 - "$o" <<'P'
import array, os, subprocess, sys
o, bad = sys.argv[1], 0
def run(copy, model, switch, gate=None):
    env = {k: v for k, v in os.environ.items() if k != "NM_NORM_MODULATE"}
    if switch is not None: env["NM_NORM_MODULATE"] = switch
    env.pop("NM_SIGMOID_GATE", None)
    if gate is not None: env["NM_SIGMOID_GATE"] = gate
    f = f"{o}/{model}-{copy}-{switch}.bin"
    p = subprocess.run([f"{o}/t-{copy}", model, f], env=env, capture_output=True, text=True)
    if p.returncode: print("FAIL", copy, model, switch, "ended with", p.returncode, p.stderr[-300:]); sys.exit(1)
    return [int(v) for v in p.stdout.split()[-6:]], array.array("f", open(f, "rb").read())
far = lambda a, b: (sum((x - y)**2 for x, y in zip(a, b)) / sum(y*y for y in b))**.5
# modulations, of them with an rms norm, with mean and variance, with weights; whole-row norms left beside them (Z-Image norms its two residuals apart)
want = {"krea": (2, 2, 0, 2, 0), "krea-edit": (2, 2, 0, 2, 0), "anima": (1, 0, 1, 0, 0), "klein-single": (1, 0, 1, 0, 0), "klein-double": (4, 0, 4, 0, 0), "z-image": (2, 2, 0, 2, 2), "moss": (2, 2, 0, 2, 0)}
def say(ok, text):
    global bad
    print("ok  " if ok else "FAIL", text); bad += not ok
for m, w in want.items():
    n0, a = run("good", m, None); n1, b = run("good", m, "0"); n2, c = run("good", m, "1")
    say(n0 == n1 == [w[0], 0, 0, 0, w[4] + w[1] + w[2], 0] and a == b, f"{m}: not set and 0, {n0}: no norm inside, the same bytes")
    say(n2 == [*w, 0] and 0 <= far(c, a) < 1e-4, f"{m}: 1, {n2}: every norm inside, {far(c, a)*100:.5f} % apart")
    for copy, hit in (("eps", True), ("weight", w[3] > 0), ("mean", w[2] > 0)):
        e = far(run(copy, m, "1")[1], a)
        say(e > 1e-3 if hit else e < 1e-4, f"{m}: the copy with a wrong {copy} is {e*100:.3f} % apart" + ("" if hit else ", it does not touch this model"))
    n3, d = run("good", m, None, "0"); n4, e = run("good", m, None, "1"); has = m.startswith("krea"); s = far(run("swap", m, None, "1")[1], a)
    say(n3 == n0 and d == a and n4 == [*n0[:5], int(has)] and far(e, a) < 1e-4, f"{m}: the gate in one op, {n4[5]} of them, {far(e, a)*100:.5f} % apart")
    say(s > 1e-3 if has else s == 0, f"{m}: the gate with its inputs swapped is {s*100:.3f} % apart")
print("FAIL" if bad else "PASS"); sys.exit(bad > 0)
P

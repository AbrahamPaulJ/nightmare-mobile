#!/bin/bash
# dit/293 without any model file: four MiniMax H3 blocks, fused against the separate ops. On the phone the MLP once stayed apart and nothing said so,
# so the ops are counted: 16 MUL_MAT_EX, 4 of them the MLP's, and 8 MODULATE (an op takes two ranges: 16 for a clip, which has 3 or 4, 24 and 32 for an edit of one picture and of two, 5 and 7). Broken copies must be caught. usage: run.sh <the tree 240's small.sh built with KEEP>
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); cd "$1"
trap 'echo "FAIL: line $LINENO, exit $?"' ERR
python3 "$here/cpu_ref.py"
cmake --build bc -j "${JOBS:-4}" > build293.txt || { tail -30 build293.txt; exit 1; }
libs=$(find bc -name '*.a' | sort | tr '\n' ' ')
link() { g++ -std=c++17 -O1 -g -w -DGGML_MAX_NAME=160 -I"$1" -Isrc -Isrc/core -Iinclude -Iggml/include -Ithirdparty "$here/t.cpp" -o "$2" -Wl,--start-group $libs -Wl,--end-group -fopenmp -lpthread -ldl; }
H=model/diffusion/minimax_h3.hpp
broken() { local H=${3:-$H}; mkdir -p "p293/$1/model/diffusion"; sed "$2" "src/$H" > "p293/$1/$H"; ! cmp -s "p293/$1/$H" "src/$H" || { echo "FAIL: $1 changed nothing"; exit 1; }; link "p293/$1" "b_$1"; }
link src t293
broken apart '/set_force_prec_f32(false)/d'   # as it was on the phone, 2026-12-27
broken halves 's/in_dim(), true)/in_dim(), false)/'
broken rope 's/ggml_mul_mat_ex_set_rope_part(out)/ggml_mul_mat_ex_set_rope_pairs(out)/'
broken pairs '/^            start += length;$/d' model/diffusion/flux.hpp   # a clip's second pair of ranges reads the first one's tokens
python3 - <<'P'
import array, os, subprocess, sys
def run(prog, k, on):
    e = {k: v for k, v in os.environ.items() if k != "NM_H3_FUSED"}
    if on: e["NM_H3_FUSED"] = on
    o = subprocess.run(["./" + prog, str(k), "o293.bin"], env=e, capture_output=True, text=True, check=True).stdout.split("\n")[-2]
    return dict(zip(o.split()[::2], map(int, o.split()[1::2]))), array.array("f", open("o293.bin", "rb").read())
def err(a, s): return (sum((x - y)**2 for x, y in zip(a, s)) / sum(y*y for y in s))**.5
bad = 0; none = dict(ex=0, swiglu=0, modulate=0, gated=0)
for k in (1, 2, 3, 4, 5, 7):
    want = dict(ex=16, swiglu=4, modulate=8 * ((k + 1) // 2), gated=8 * ((k + 1) // 2))
    so, s = run("t293", k, "0"); fo, f = run("t293", k, "1"); e = err(f, s)
    if run("t293", k, "") != (so, s): print(k, "ranges: unset is not the separate graph"); bad += 1
    ok = so == none and fo == want and e < .01
    print(k, "ranges: separate", so, "fused", fo, "relative error %.5f" % e, "ok" if ok else "WRONG, wanted %s" % want); bad += not ok
    n = run("b_apart", k, "1")[0]; ok = n == dict(want, ex=12, swiglu=0)
    print("broken apart:", n, "caught" if ok else "NOT CAUGHT"); bad += not ok
    for prog in ("b_halves", "b_rope") + ("b_pairs",) * (k > 2):
        e = err(run(prog, k, "1")[1], s); ok = e > .03
        print("broken", prog, "relative error %.5f" % e, "caught" if ok else "NOT CAUGHT"); bad += not ok
print("FAIL" if bad else "PASS"); sys.exit(bad != 0)
P

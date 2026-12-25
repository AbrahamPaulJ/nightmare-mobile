#!/bin/bash
# dit/285 (FLUX.3) and 286 (Fibo 2.0) without any model file: one block over 1, 2 and 3 ranges of tokens, fused against the separate ops, and broken
# copies that must be caught. usage: run.sh <the tree 240's small.sh built with KEEP>
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); cd "$1"
trap 'echo "FAIL: line $LINENO, exit $?"' ERR
# 240's CPU stand-in for the plain heads leaves out their output scale (V / 128), which Fibo uses
C=ggml/src/ggml-cpu/binary-ops.cpp
grep -q 'mm_ex_test_scale' $C || sed -i 's|            if (qk) {$|            const float mm_ex_test_scale = plain ? ggml_get_op_params_f32(dst, 6) : 0.0f;\n            if (mm_ex_test_scale != 0.0f) for (int64_t d = 0; d < D; ++d) v[d] *= mm_ex_test_scale;\n            if (qk) {|' $C
[ "$(grep -c 'mm_ex_test_scale' $C)" = 2 ]
cmake --build bc -j "${JOBS:-4}" > build285.txt || { tail -30 build285.txt; exit 1; }
libs=$(find bc -name '*.a' | sort | tr '\n' ' ')
link() { g++ -std=c++17 -O1 -g -w -DGGML_MAX_NAME=160 -I"$1" -Isrc -Isrc/core -Iinclude -Iggml/include -Ithirdparty "$here/t.cpp" -o "$2" -Wl,--start-group $libs -Wl,--end-group -fopenmp -lpthread -ldl; }
broken() {  # name, file, sed: a copy of one header, changed
  mkdir -p "p285/$1/model/diffusion"; sed "$3" "src/model/diffusion/$2" > "p285/$1/model/diffusion/$2"
  ! cmp -s "p285/$1/model/diffusion/$2" "src/model/diffusion/$2"; }
link src t285
broken halves3 flux3.hpp 's/in_dim(), true)/in_dim(), false)/'; link p285/halves3 b_halves3
broken halvesf fibo2.hpp 's/in_dim(), true)/in_dim(), false)/'; link p285/halvesf b_halvesf
broken order flux.hpp 's/b ? b->mod.gate : nullptr/b ? a.mod.gate : nullptr/'; link p285/order b_order
g++ -std=c++17 -O1 -w -Iggml/include -Iggml/src -Iggml/src/ggml-hexagon "$here/solve.cpp" -o solve285 && ./solve285
python3 - <<'P'
import array, os, subprocess, sys
def run(prog, fam, k, on):
    e = {k: v for k, v in os.environ.items() if k not in ("NM_FLUX3_FUSED", "NM_FIBO2_FUSED")}
    if on: e.update(NM_FLUX3_FUSED=on, NM_FIBO2_FUSED=on)
    o = subprocess.run(["./" + prog, fam, str(k), "o285.bin"], env=e, capture_output=True, text=True, check=True).stdout.split("\n")[-2]
    return dict(zip(o.split()[::2], map(int, o.split()[1::2]))), array.array("f", open("o285.bin", "rb").read())
def err(a, s): return (sum((x - y)**2 for x, y in zip(a, s)) / sum(y*y for y in s))**.5
bad = 0
for fam in ("flux3", "fibo"):
    for k in (1, 2, 3):
        so, s = run("t285", fam, k, "0"); fo, f = run("t285", fam, k, "1"); e = err(f, s)
        if run("t285", fam, k, "") != (so, s): print(fam, k, "ranges: unset is not the separate graph"); bad += 1
        m = (1 if fam == "flux3" else 2) * (2 if k == 3 else 1)
        want = dict(ex=4, modulate=m, gated=m, concat=m if k == 3 else 0, repeat=0)
        ok = so["ex"] == 0 and so["modulate"] == 0 and fo == want and e < .01
        print(fam, k, "ranges: separate", so, "fused", fo, "relative error %.5f" % e, "ok" if ok else "WRONG, wanted %s" % want); bad += not ok
for prog, fam in (("b_halves3", "flux3"), ("b_halvesf", "fibo"), ("b_order", "flux3"), ("b_order", "fibo")):
    e = err(run(prog, fam, 2, "1")[1], run("t285", fam, 2, "0")[1]); ok = e > .03
    print("broken", prog, fam, "relative error %.5f" % e, "caught" if ok else "NOT CAUGHT"); bad += not ok
print("FAIL" if bad else "PASS"); sys.exit(bad != 0)
P

#!/bin/bash
# dit/317 without any model file: two Ideogram 4 blocks, fused against the separate ops, with and without a LoRA, every fused op counted, and broken copies
# that must be caught. usage: run.sh <the tree 240's small.sh built with KEEP>
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); cd "$1"
trap 'echo "FAIL: line $LINENO, exit $?"' ERR
python3 "$here/cpu_ref.py"
cmake --build bc -j "${JOBS:-4}" > build317.txt || { tail -30 build317.txt; exit 1; }
libs=$(find bc -name '*.a' | sort | tr '\n' ' ')
link() { g++ -std=c++17 -O1 -g -w -DGGML_MAX_NAME=160 -I"$1" -Isrc -Isrc/core -Iinclude -Iggml/include -Ithirdparty "$here/t.cpp" -o "$2" -Wl,--start-group $libs -Wl,--end-group -fopenmp -lpthread -ldl; }
H=model/diffusion/ideogram4.hpp
broken() { mkdir -p "p317/$1/model/diffusion"; sed "$2" "src/$H" > "p317/$1/$H"; ! cmp -s "p317/$1/$H" "src/$H" || { echo "FAIL: $1 changed nothing"; exit 1; }; link "p317/$1" "b317_$1"; }
link src t317 &
broken rope 's/norm ? 1.f : v_scale, true)/norm ? 1.f : v_scale, false)/' &   # neighbours for the split halves
broken slice 's/heads_of(1, "norm_k"/heads_of(2, "norm_k"/' &                 # k from v's rows
broken scale 's|out, 1.f / v_scale)|out, 1.f)|' &
broken halves 's/ggml_swiglu_split(ctx->ggml_ctx, x1, x3)/ggml_swiglu_split(ctx->ggml_ctx, x3, x1)/' &
broken gate 's/gated_residual(ctx, x, ffn_out, gate_mlp)/gated_residual(ctx, x, ffn_out, gate_msa)/' &
for job in $(jobs -p); do wait "$job"; done
python3 - <<'P'
import array, os, subprocess, sys
def run(prog, lora, on):
    e = {k: v for k, v in os.environ.items() if k != "NM_IDEOGRAM_FUSED"}
    if on: e["NM_IDEOGRAM_FUSED"] = on
    o = subprocess.run(["./" + prog, str(lora), "o317.bin"], env=e, capture_output=True, text=True, check=True).stdout.split("\n")[-2]
    return dict(zip(o.split()[::2], map(int, o.split()[1::2]))), array.array("f", open("o317.bin", "rb").read())
def err(a, s): return (sum((x - y)**2 for x, y in zip(a, s)) / sum(y*y for y in s))**.5
bad = 0; plain = None
for lora in (0, 1):
    so, s = run("t317", lora, "0"); fo, f = run("t317", lora, "1"); e = err(f, s)
    if run("t317", lora, "") != (so, s): print("LoRA", lora, ": unset is not the separate graph"); bad += 1
    # with it: q, k and v each take the qkv LoRA, so 7 uses a block against 5
    ok = so == dict(ex=0, modulate=0, gated=0, glu=0, lora=10 * lora) and fo == dict(ex=6, modulate=4, gated=4, glu=2, lora=14 * lora) and e < .01
    print("LoRA", lora, ": separate", so, "fused", fo, "relative error %.5f" % e, "ok" if ok else "WRONG"); bad += not ok
    if lora:
        e = err(s, plain); ok = e > .03; print("the LoRA changes the output by %.5f" % e, "ok" if ok else "THE TEST IS BLIND TO IT"); bad += not ok
    plain = s
    for name in ("rope", "slice", "scale", "halves", "gate"):
        e = err(run("b317_" + name, lora, "1")[1], s); ok = e > .03
        print("broken", name, "relative error %.5f" % e, "caught" if ok else "NOT CAUGHT"); bad += not ok
print("FAIL" if bad else "PASS"); sys.exit(bad != 0)
P

#!/bin/bash
# dit/348 without any model file: two Krea 2 blocks, q, k and v as joined products against the separate ops, with and without a LoRA and reference tokens, every
# joined op counted, and broken copies that must be caught. usage: run.sh <the tree 240's small.sh built with KEEP>
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); cd "$1"
trap 'echo "FAIL: line $LINENO, exit $?"' ERR
python3 "$here/../317-ideogram-fused/cpu_ref.py"   # the processor's stand-in for heads with a LoRA; changes nothing where 317's test was before
cmake --build bc -j "${JOBS:-4}" > build348.txt || { tail -30 build348.txt; exit 1; }
libs=$(find bc -name '*.a' | sort | tr '\n' ' ')
link() { g++ -std=c++17 -O1 -g -w -DGGML_MAX_NAME=160 -I"$1" -Isrc -Isrc/core -Iinclude -Iggml/include -Ithirdparty "$here/t.cpp" -o "$2" -Wl,--start-group $libs -Wl,--end-group -fopenmp -lpthread -ldl; }
H=model/diffusion/krea2.hpp
broken() { mkdir -p "p348/$1/model/diffusion"; sed "$2" "src/$H" > "p348/$1/$H"; ! cmp -s "p348/$1/$H" "src/$H" || { echo "FAIL: $1 changed nothing"; exit 1; }; link "p348/$1" "b348_$1"; }
pids=(); link src t348 & pids+=($!)
broken rope 's/norm->epsilon() : 0.f, type)/norm->epsilon() : 0.f, type, 1.f, true)/' & pids+=($!)   # the split halves for the neighbours
broken norm 's/product("wk", kv_heads, "qknorm.knorm"/product("wk", kv_heads, "qknorm.qnorm"/' & pids+=($!)
broken value 's/product("wv", kv_heads/product("wk", kv_heads/' & pids+=($!)
broken gate 's/return gated(fused);/return wo->forward(ctx, fused);/' & pids+=($!)
for p in "${pids[@]}"; do wait "$p"; done
python3 - <<'P'
import array, os, subprocess, sys
def run(prog, lora, refs, on):
    e = {k: v for k, v in os.environ.items() if k != "NM_KREA_QKV_FUSED"}
    if on: e["NM_KREA_QKV_FUSED"] = on
    o = subprocess.run(["./" + prog, str(lora), str(refs), "o348.bin"], env=e, capture_output=True, text=True, check=True).stdout.split("\n")[-2]
    return dict(zip(o.split()[::2], map(int, o.split()[1::2]))), array.array("f", open("o348.bin", "rb").read())
def err(a, s): return (sum((x - y)**2 for x, y in zip(a, s)) / sum(y*y for y in s))**.5
bad = 0; plain = {}
for lora in (0, 1):
    for refs in (0, 1):
        so, s = run("t348", lora, refs, "0"); fo, f = run("t348", lora, refs, "1"); e = err(f, s)
        if run("t348", lora, refs, "") != (so, s): print("LoRA", lora, "refs", refs, ": unset is not the separate graph"); bad += 1
        # three products a block leave the plain ones, and with them norm and rope (if the CPU offers it) and the two casts; the gate, wo and down stay
        ok = fo["ex"] - so["ex"] == 6 and fo["normrope"] == 0 and so["mm"] - fo["mm"] == 6 + 12 * lora and so["cpy"] - fo["cpy"] == 4 and so["lora"] == fo["lora"] == 10 * lora and 0 < e < .01
        print("LoRA", lora, "refs", refs, ": separate", so, "joined", fo, "relative error %.5f" % e, "ok" if ok else "WRONG"); bad += not ok
        if lora:
            e = err(s, plain[refs]); ok = e > .03; print("the LoRA changes the output by %.5f" % e, "ok" if ok else "THE TEST IS BLIND TO IT"); bad += not ok
        plain[refs] = s
        for name in ("rope", "norm", "value", "gate"):
            e = err(run("b348_" + name, lora, refs, "1")[1], s); ok = e > .03
            print("broken", name, "relative error %.5f" % e, "caught" if ok else "NOT CAUGHT"); bad += not ok
print("FAIL" if bad else "PASS"); sys.exit(bad != 0)
P

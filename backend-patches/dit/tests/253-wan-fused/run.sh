#!/bin/bash
# dit/253 and dit/254 without any model file: small.cpp's Wan block, fused against separate, whole and in chunks of tokens, and Anima's cross-attention. usage: run.sh <sd.cpp tree with the series applied>
# Must hold: 7 fused ops (21 in chunks) with NM_WAN_FUSED=1, none with 0 and none when it is not set, the separate path's numbers to 0.2 %;
# 3 for Anima with NM_ANIMA_CROSS_FUSED=1, none when it is not set; and a copy that norms Wan's k with q's weights is caught.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); src=$(cd "$1" && pwd); w=${KEEP:-$(mktemp -d)}; mkdir -p "$w"
trap 'echo "FAIL: line $LINENO, exit $?"' ERR; [ -n "${KEEP:-}" ] || trap 'rm -rf "$w"' EXIT
[ -d "$w/t" ] || { cp -r "$src" "$w/t.new"; (cd "$w/t.new" && python3 "$here/cpu_ref.py"); mv "$w/t.new" "$w/t"; }; cd "$w/t"
cmake -B bc -G Ninja -DCMAKE_BUILD_TYPE=Release -DSD_WEBP=OFF -DSD_WEBM=OFF -DSD_BUILD_EXAMPLES=OFF > cmake.txt; cmake --build bc -j "${JOBS:-6}" > build.txt || { tail -30 build.txt; exit 1; }
libs=$(find bc -name '*.a' | sort | tr '\n' ' ')
link() { g++ -std=c++17 -O1 -w -DGGML_MAX_NAME=160 -I"$1" -Isrc -Isrc/core -Iinclude -Iggml/include -Ithirdparty "$here/small.cpp" -o "$2" -Wl,--start-group $libs -Wl,--end-group -fopenmp -lpthread -ldl; }
link src good
mkdir -p bad/model/diffusion; sed 's/project(ctx, "k", "norm_k"/project(ctx, "k", "norm_q"/' src/model/diffusion/wan.hpp > bad/model/diffusion/wan.hpp
! cmp -s bad/model/diffusion/wan.hpp src/model/diffusion/wan.hpp; link bad wrong
export NM_WAN_GELU_EXACT=1  # the CPU's own GELU
one() { local o=$1; shift; env "$@" | tail -1 > "$o.txt"; }
one sep NM_WAN_FUSED=0 ./good sep.bin; one fus NM_WAN_FUSED=1 ./good fus.bin; one off -u NM_WAN_FUSED ./good off.bin
one chu NM_WAN_FUSED=1 NM_WAN_TOKEN_CHUNK=40 ./good chu.bin; one bad NM_WAN_FUSED=1 ./wrong bad.bin
one ase -u NM_ANIMA_CROSS_FUSED ./good ase.bin anima; one afu NM_ANIMA_CROSS_FUSED=1 ./good afu.bin anima
python3 - <<'P'
import sys, array
r = lambda n: array.array("f", open(n + ".bin", "rb").read()); s = r("sep")
e = {n: (sum((x - y)**2 for x, y in zip(r(n), t)) / sum(y*y for y in t))**.5 for n, t in (("fus", s), ("off", s), ("chu", s), ("bad", s), ("afu", r("ase")))}
n = {k: int(open(k + ".txt").read().split()[1]) for k in ("sep", "fus", "off", "chu", "ase", "afu")}
print("fused ops", n, "relative error", {k: round(v, 6) for k, v in e.items()})
ok = n == {"sep": 0, "fus": 7, "off": 0, "chu": 21, "ase": 0, "afu": 3} and 0 < e["afu"] < .002 and e["fus"] < .002 and e["chu"] < .002 and e["off"] == 0 and e["bad"] > .01
print("PASS" if ok else "FAIL"); sys.exit(not ok)
P

#!/bin/bash
# dit/240 without any model file: small.cpp's attention, fused against separate. usage: small.sh <sd.cpp tree with the series applied>
# Must hold: three fused ops, NO concat (the app keeps CONCAT off the NPU below v79), the separate path's numbers to 1 %, and a
# copy that joins with concat, as 240 first did, is caught: same numbers, concats in its graph.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); src=$(cd "$1" && pwd); w=${KEEP:-$(mktemp -d)}; mkdir -p "$w"
trap 'echo "FAIL: line $LINENO, exit $?"' ERR; [ -n "${KEEP:-}" ] || trap 'rm -rf "$w"' EXIT
[ -d "$w/t" ] || { cp -r "$src" "$w/t.new"; (cd "$w/t.new" && python3 "$here/cpu_ref.py"); mv "$w/t.new" "$w/t"; }; cd "$w/t"  # KEEP=<folder> keeps the build
cmake -B bc -G Ninja -DCMAKE_BUILD_TYPE=Release -DSD_WEBP=OFF -DSD_WEBM=OFF -DSD_BUILD_EXAMPLES=OFF > cmake.txt; cmake --build bc -j "${JOBS:-6}" > build.txt || { tail -30 build.txt; exit 1; }
libs=$(find bc -name '*.a' | sort | tr '\n' ' ')
link() { g++ -std=c++17 -O1 -g -w -DGGML_MAX_NAME=160 -I"$1" -Isrc -Isrc/core -Iinclude -Iggml/include -Ithirdparty "$here/small.cpp" -o "$2" -Wl,--start-group $libs -Wl,--end-group -fopenmp -lpthread -ldl; }
link src good
mkdir -p old/model/diffusion; sed 's/ggml_tensor\* rows = x;/ggml_tensor* rows = nullptr;/' src/model/diffusion/qwen_image_2_1.hpp > old/model/diffusion/qwen_image_2_1.hpp
! cmp -s old/model/diffusion/qwen_image_2_1.hpp src/model/diffusion/qwen_image_2_1.hpp; link old joined
a=$(NM_QWEN21_FUSED=0 ./good sep.bin | tail -1); b=$(./good fus.bin | tail -1); c=$(./joined joi.bin | tail -1)
echo "separate: $a"; echo "fused:    $b"; echo "joined:   $c"
python3 - "$a" "$b" "$c" <<'P'
import sys, array
r = lambda n: array.array("f", open(n, "rb").read())
s = r("sep.bin"); e = lambda n: (sum((x - y)**2 for x, y in zip(r(n), s)) / sum(y*y for y in s))**.5
n = [list(map(int, t.split()[1::2])) for t in sys.argv[1:]]
print("relative error: fused %.5f, joined %.5f" % (e("fus.bin"), e("joi.bin")))
ok = n[0][2] == 0 and n[1] == [0, 4, 3] and n[2][0] == 3 and n[2][2] == 3 and e("fus.bin") < .01 and e("joi.bin") < .01
print("PASS" if ok else "FAIL"); sys.exit(not ok)
P

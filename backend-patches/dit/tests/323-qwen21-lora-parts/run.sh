#!/bin/bash
# dit/323: usage run.sh <sd.cpp tree with the series applied> [<the same tree without 323>]. KEEP=<folder> keeps the build.
# Must hold: a LoRA of either kind gives the numbers it gives on the model of its own kind, by the fused ops, by separate ones and merged into
# the weights (each way against the same way without 323: on q8 and q4 the ways themselves differ by 1 to 2 %); two LoRAs at once, one of each kind; no CONCAT on the fused way (the app keeps it off the NPU below v79); without a LoRA not one bit moves against the tree without 323.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); src=$(cd "$1" && pwd); before=${2:+$(cd "$2" && pwd)}; w=${KEEP:-$(mktemp -d)}; mkdir -p "$w"
trap 'echo "FAIL: line $LINENO, exit $?"' ERR; [ -n "${KEEP:-}" ] || trap 'rm -rf "$w"' EXIT
ref=$here/../240-qwen21-fused/cpu_ref.py
[ -d "$w/t" ] || { cp -r "$src" "$w/t.new"; (cd "$w/t.new" && python3 "$ref"); mv "$w/t.new" "$w/t"; }; cd "$w/t"
[ -e offers ] || { python3 "$here/cpu_offer.py"; touch offers; }  # a build of dit/240's test may be there already
[ -n "${NOBUILD:-}" ] || { cmake -B bc -G Ninja -DCMAKE_BUILD_TYPE=Release -DSD_WEBP=OFF -DSD_WEBM=OFF -DSD_BUILD_EXAMPLES=OFF > cmake.txt; cmake --build bc -j "${JOBS:-6}" > build.txt || { tail -30 build.txt; exit 1; }; }
libs=$(find "$w/t/bc" -name '*.a' | sort | tr '\n' ' ')
link() { (cd "$1"; g++ -std=c++17 -O1 -w -DGGML_MAX_NAME=160 -Isrc -Isrc/core -Iinclude -I"$w/t/ggml/include" -Ithirdparty "$here/t.cpp" -o "$w/$2" -Wl,--start-group $libs -Wl,--end-group -fopenmp -lpthread -ldl); }
link "$src" new & a=$!; if [ -n "$before" ]; then link "$before" old & b=$!; wait $b; fi; wait $a
exec python3 "$here/cases.py" "$w" ${before:+old}

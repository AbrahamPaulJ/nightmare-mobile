#!/bin/bash
# dit/349 without any model file. usage: run.sh <sd.cpp tree with the series applied> [latent steps, 40 a second of sound]
# Must hold: 127 activations as one step each with NM_AUDIO_FUSED=1, none when unset; one activation alone to 0.2 % of the separate ops, the whole network to 2 %; the same bytes with 1, 3 and 4 threads;
# broken copies (a mirrored filter, one sample off, no beta) are caught. Then the time, by kind of op and as a whole.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); cd "$1"; N=${2:-123}; trap 'echo "FAIL: line $LINENO, exit $?"' ERR
cmake -B b349 -G Ninja -DCMAKE_BUILD_TYPE=Release -DSD_WEBP=OFF -DSD_WEBM=OFF -DSD_BUILD_EXAMPLES=OFF -DGGML_OPENMP=OFF > cmake349.txt; cmake --build b349 -j "$(nproc)" > build349.txt || { tail -30 build349.txt; exit 1; }
libs=$(find b349 -name '*.a' | sort | tr '\n' ' ')
link() { g++ -std=c++17 -O3 -w -DGGML_MAX_NAME=160 -I"$1" -Isrc -Isrc/core -Iinclude -Iggml/include -Iggml/src -Ithirdparty "$here/t.cpp" -o "$2" -Wl,--start-group $libs -Wl,--end-group -lpthread -ldl; }
H=model/vae/nm_audio_snake.hpp
broken() { mkdir -p "p349/$1/model/vae"; sed "$2" src/$H > p349/$1/$H; cp src/model/vae/*.hpp p349/$1/model/vae/; sed "$2" src/$H > p349/$1/$H; ! cmp -s p349/$1/$H src/$H || { echo "FAIL: $1 changed nothing"; exit 1; }; link p349/$1 b_$1; }
link src t349 & p=$!; broken mirrored 's/up\[2 \* (5 - j) + 1\]/up[2 * j + 1]/'; broken shifted 's/px.data() + 1, T, odd_up/px.data() + 2, T, odd_up/'; broken halved 's/2.f \* up/up/'; broken nobeta 's/p \* p \* inv_b/p * p/'; wait $p
run() { env "${@:2}" > "$1.txt" || { echo "$1 ended badly, again with an address check"; g++ -std=c++17 -O1 -g -fsanitize=address -w -DGGML_MAX_NAME=160 -Isrc -Isrc/core -Iinclude -Iggml/include -Iggml/src -Ithirdparty "$here/t.cpp" -o asan -Wl,--start-group $libs -Wl,--end-group -lpthread -ldl; if [ "$1" = sep ]; then ./asan 12 4 x.bin; else NM_AUDIO_FUSED=1 ./asan 12 4 x.bin; fi 2>&1 | head -40; exit 1; }; }
run sep -u NM_AUDIO_FUSED ./t349 12 4 sep.bin; run fus NM_AUDIO_FUSED=1 ./t349 12 4 fus.bin; run one1 -u NM_AUDIO_FUSED ./t349 0 4 one1.bin; run one2 NM_AUDIO_FUSED=1 ./t349 0 4 one2.bin; for k in 1 3; do run f$k NM_AUDIO_FUSED=1 ./t349 12 $k f$k.bin; cmp fus.bin f$k.bin; done
for b in mirrored shifted halved nobeta; do run $b NM_AUDIO_FUSED=1 ./b_$b 0 4 $b.bin; done
cat sep.txt fus.txt
python3 - <<'P'
import array, sys
r = lambda n: array.array("f", open(n + ".bin", "rb").read())
def err(a, b): x, y = r(a), r(b); return (sum((p - q)**2 for p, q in zip(x, y)) / sum(q*q for q in y))**.5 if len(x) == len(y) else 9
e = {n: err(n, "one1") for n in ("one2", "mirrored", "shifted", "halved", "nobeta")}; e["network"] = err("fus", "sep"); top = max(map(abs, r("sep")))
c = {n: int(open(n + ".txt").read().split("custom ")[1].split()[0]) for n in ("sep", "fus", "one1", "one2")}
print("steps of one piece", c, "relative error", {k: round(v, 6) for k, v in e.items()}, "loudest", round(top, 4))
ok = c == {"sep": 0, "fus": 127, "one1": 0, "one2": 1} and e["one2"] < .002 and e["network"] < .02 and top < .99 and all(e[b] > .03 for b in ("mirrored", "shifted", "halved", "nobeta"))
print("PASS" if ok else "FAIL"); sys.exit(not ok)
P
[ "$N" = 0 ] && exit 0
echo "=== $(uname -m), $N latent steps, one of two channels, separate"; NM_AUDIO_FUSED=0 ./t349 $N 4 a.bin ops; echo "=== fused"; NM_AUDIO_FUSED=1 ./t349 $N 4 b.bin ops

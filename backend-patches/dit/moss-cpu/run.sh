#!/bin/bash
# SD_TREE=<stable-diffusion.cpp with the series> SD_BUILD=<its CPU build: target stable-diffusion, static> bash run.sh
# OLD_TREE=<the same without dit/176>: also proves that the built-in layout (q, k, v apart, no scale) builds the graph it did.
set -euo pipefail
D=$(cd "$(dirname "$0")" && pwd) O=$(mktemp -d); trap 'rm -rf "$O"' EXIT
build() { g++ -std=c++17 -O2 -w -DGGML_MAX_NAME=160 -I"$1/include" -I"$1/src" -I"$1" -I"$1/ggml/include" -I"$1/ggml/src" -I"$1/thirdparty" "$D/mosstest.cpp" \
  -o "$2" -Wl,--start-group $(find "$SD_BUILD" -name '*.a') -Wl,--end-group -lpthread -ldl -lm; }
build "$SD_TREE" "$O/new"
OFF="NM_LORA_FUSED=0 NM_MOSS_FFN_FUSED=0 NM_MOSS_QKV_FUSED=0 NM_MOSS_IMPORT_FUSED=0"
cmp_() { python3 - "$1" "$2" <<'P'
import struct, sys
a, b = (struct.unpack('<%df' % (len(d) // 4), d) for d in (open(f, 'rb').read() for f in sys.argv[1:3]))
assert len(a) == len(b) and len(a) > 0
print('%.1e' % ((sum((x - y) ** 2 for x, y in zip(a, b)) / sum(y * y for y in b)) ** .5))
P
}
fail=0
check() {  # layout type n_lora keys refs "ops the fused graph must hold"
  local C="$1 $2 $3 $4 $5" F T S; shift 5
  F=$("$O/new" $C "$O/f.bin"); T=$(NM_MOSS_IMPORT_FUSED=0 "$O/new" $C "$O/t.bin"); S=$(env $OFF "$O/new" $C "$O/s.bin")
  local E1 E2 ok=ok w; E1=$(cmp_ "$O/f.bin" "$O/s.bin"); E2=$(cmp_ "$O/t.bin" "$O/s.bin")
  python3 -c "import sys; sys.exit(not float('$E1') < 1e-5)" || ok=WRONG
  for w in $1; do [[ " $F " == *" $w "* ]] || ok="WRONG, no $w"; done
  [ "${F##*|}" = "${S##*|}" ] || ok="WRONG, LoRA tensors applied differ"
  [ "$ok" = ok ] || fail=1
  echo "$C: rms from the separate ops $E1 fused, $E2 switch off: $ok"
  echo "     fused:${F}"; echo "     off:  ${T}"
}
X=MUL_MAT_EX
for t in q4_0 fp8; do s=$([ $t = fp8 ] && echo s || true)
  for n in 0 1 2; do for l in split qkv; do check $l $t $n parts 0 "$X:1$s+$n=1 $X:2$s+$n=1 $X:3$s+$n=2"; done; done
done
check qkv q8_0   2 parts 0 "$X:1+2=1 $X:2+2=1 $X:3+2=2"
check qkv q4_0   3 parts 0 "$X:1+3=1 $X:2+3=1 $X:3+3=2"
check qkv fp8    3 parts 0 "$X:1s+3=1 RMS_NORM=4"     # no source left for the heads' scale: plain rows with their LoRAs
check qkv fp8    2 whole 0 "$X:1s+2=1 $X:2s+2=1 $X:3s+2=2"  # a LoRA trained on proj.qkv
check qkv fp8    4 parts 0 "RMS_NORM=4"               # more than the op holds: as before
check qkv fp8    2 q8    0 "RMS_NORM=4"               # dit/174's Q8_0 factors: as before
check qkv fp8    1 lokr  0 "RMS_NORM=4"               # a LoKr: as before
check qkv fp8row 2 parts 0 "RMS_NORM=4"               # a scale a channel: as before
check qkv q4_0   2 parts 1 "$X:0+2=10 $X:1+2=2"          # an edit's references: both passes' q, k, v as plain rows
# dit/280, a kept reference: q, k and v apart (the built-in files) read it in the fused ops, one more LoRA on the read's q alone; the rest separate
for n in 0 1 2; do check split q4_0 $n parts 2 "GATED_RESIDUAL=2 $X:3+$n=2 $X:3+$((n+1))=2 $X:2+$n=1 $X:2+$((n+1))=1 $X:1+$n=1"; done
check qkv q4_0   1 parts 2 "GATED_RESIDUAL=2 $X:3+1=2 $X:2+1=1 $X:1+1=1"
check qkv fp8    1 parts 2 "GATED_RESIDUAL=2 $X:3s+1=2 $X:2s+1=1 $X:1s+1=1"
check split q4_0 3 parts 2 "GATED_RESIDUAL=2 $X:3+3=2 $X:2+3=1 $X:1+3=1"                  # no room for the read's LoRA beside three
# where the backend has no MUL_MAT_EX (v73) and for q, k, v apart without a scale: node for node the graph without the patch's paths
same() {  # both run to their end first: a crash is no graph
  env $1 DUMP=1 "$2" $4 "$O/a.bin" > "$O/a.txt" && env $1 DUMP=1 $3 $4 "$O/b.bin" > "$O/b.txt" || { echo "CRASHED, $5: $4"; fail=1; return 0; }
  if cmp -s "$O/a.txt" "$O/b.txt" && cmp -s "$O/a.bin" "$O/b.bin"; then echo "same graph, $5: $4"; else echo "ANOTHER GRAPH, $5: $4"; fail=1; fi; }
for n in 0 1 2 3; do
  for r in 0 1; do same A=1 "$O/new" "env NM_MOSS_IMPORT_FUSED=0 $O/new" "split q4_0 $n parts $r" "switch on and off"; done
  for t in q4_0 fp8; do same NO_EX=1 "$O/new" "env NM_MOSS_IMPORT_FUSED=0 $O/new" "qkv $t $n parts 0" "no MUL_MAT_EX, switch on and off"; done
done
if [ -n "${OLD_TREE:-}" ]; then
  # the library is today's, so the runner's classes must be too (dit/333 gave them fields): of the old tree only the models' headers
  cp -r "$OLD_TREE" "$O/oldtree"; rm -rf "$O/oldtree/src/core"; cp -r "$SD_TREE/src/core" "$O/oldtree/src/core"
  ! cmp -s "$O/oldtree/src/model/diffusion/moss_image.hpp" "$SD_TREE/src/model/diffusion/moss_image.hpp" || { echo "the old tree has today's MOSS"; exit 1; }
  build "$O/oldtree" "$O/old"
  for n in 0 1 2 3; do for t in q4_0 q8_0; do for r in 0 1; do same A=1 "$O/new" "$O/old" "split $t $n parts $r" "with and without dit/176"; done; done
    for t in q4_0 fp8; do same NM_MOSS_IMPORT_FUSED=0 "$O/new" "$O/old" "qkv $t $n parts 0" "switch off against without dit/176"; same NO_EX=1 "$O/new" "$O/old" "qkv $t $n parts 0" "no MUL_MAT_EX, with and without dit/176"; done; done
fi
# the controls: each has to be seen
"$O/new" qkv fp8 2 parts 0 "$O/s.bin" > /dev/null
for b in scale part slice; do BAD=$b "$O/new" qkv fp8 2 parts 0 "$O/f.bin" > /dev/null; e=$(cmp_ "$O/f.bin" "$O/s.bin")
  if python3 -c "import sys; sys.exit(not float('$e') > 1e-2)"; then echo "control $b: rms $e, caught"; else echo "control $b: rms $e, NOT CAUGHT"; fail=1; fi; done
(same A=1 "$O/new" "env NM_MOSS_IMPORT_FUSED=0 $O/new" "qkv fp8 2 parts 0" "a control, these differ" > "$O/c.txt")  # its "fail" is not ours
if grep -q ANOTHER "$O/c.txt"; then echo "control graph: caught"; else echo "control graph: NOT CAUGHT"; fail=1; fi
[ $fail = 0 ] && echo "moss-cpu: all ok" || { echo "moss-cpu: FAILED"; exit 1; }

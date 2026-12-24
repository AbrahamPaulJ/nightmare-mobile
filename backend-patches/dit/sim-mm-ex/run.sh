#!/bin/bash
# HEXAGON_SDK=<sdk root> GGML_TREE=<ggml with the series and 120-133> bash run.sh     one simulator process a case
set -euo pipefail
export T=$(ls -d "$HEXAGON_SDK"/tools/HEXAGON_Tools/*/Tools/bin | sort -V | tail -1)
export H=$GGML_TREE/src/ggml-hexagon/htp D=$(cd "$(dirname "$0")" && pwd) O=$(mktemp -d)
N=$(grep -c 'if (CASE == ' "$D/simtest.c") F=$(grep -c 'if (CASE == ' "$D/simfa.c") Q=$(grep -c 'if (CASE == ' "$D/simq.c")
sed '/^static void fa_phase_softmax_and_build_d/,$d' "$H/flash-attn-ops.c" > "$O/fa-softmax.c"
build() {  # source arch case [control]
  local SRC=$1; shift
  local Q=$HEXAGON_SDK/rtos/qurt/compute$1/include X=$O/$SRC-$1-$2${3:-}
  # -disable-handle-qfp: the pass for spilled qfloat values breaks hvx_vec_exp2_f16 from v79 on in ordinary builds; the engine's link does not run it
  "$T/hexagon-clang" -m$1 -mhvx -mhvx-length=128B -mhmx -O2 -mllvm -disable-handle-qfp -DNDEBUG -DCASE=$2 ${3:+-DCONTROL} -w -I"$HEXAGON_SDK/incs" -I"$HEXAGON_SDK/incs/stddef" \
    -I"$H" -I"$H/.." -I"$H/../.." -I"$GGML_TREE/include" -I"$Q/qurt" -I"$Q/posix" -I"$Q" -I"$O" "$D/$SRC.c" -o "$X" -lhexagon > "$X.log" 2>&1
}
one() {  # source arch case [control]
  local SRC=$1 X=$O/$1-$2-$3${4:-} OK=1; build "$@" || OK=0; shift
  [ $OK = 0 ] || (cd "$O" && timeout 600 "$T/hexagon-sim" -m${RUNON:-$1} --quiet "$X" >> "$X.log" 2>&1) || true
  local L; L=$(grep -E "simtest (q4_0|f16|mxfp4|fp8|softmax|quantizer)|case too|solve FAILED|FARF|^kept|^dma:|^FARF|xception|CRASH|error:" "$X.log" | tail -5 | paste -sd' ' || true)
  echo "$SRC $1 case $2 ${3:-}: ${L:-no result: $(tail -2 "$X.log" | tr '\n' ' ')}"
}
# dit/276: the v73 build on the v73 simulator against the reference, and on the v75 simulator bit for bit against the v75 build: the same code.
# (On the v73 simulator most fp16 and LoRA cases differ from v75 in the last bits; the two "separate" sums say whether the plain ops do too.)
# <same73> <case> [control]: the control flips one bit of the v73 build's result
same73() {
  local A B C b c p q; A=$(one simtest v73 "$@"); C=$(RUNON=v75 one simtest v73 "$@"); B=$(one simtest v75 "$1")
  a=$(grep -o ' bits=[0-9a-f]*' <<< "$A" | paste -sd, || true); b=$(grep -o ' bits=[0-9a-f]*' <<< "$B" | paste -sd, || true); c=$(grep -o ' bits=[0-9a-f]*' <<< "$C" | paste -sd, || true)
  p=$(grep -o 'separate=[0-9a-f]*' <<< "$A" | paste -sd, || true); q=$(grep -o 'separate=[0-9a-f]*' <<< "$B" | paste -sd, || true)
  local T="v73 chip$a, plain ${p#*=}; v75 chip$b, plain ${q#*=}; $(grep -o 'rel-err [0-9.]*' <<< "$A" | paste -sd, || true) and $(grep -o 'rel-err [0-9.]*' <<< "$B" | paste -sd, || true)"
  if [ -n "$b" ] && [ "$c" = "$b" ] && [[ "$A" == *" ok" && "$B" == *" ok" && "$C" == *" ok" ]]; then echo "same73 v73 case $1 ${2:-}: one code; $T ok"
  elif [ -n "$b" ] && [ -n "$c" ] && [ "$c" != "$b" ] && [ -n "${2:-}" ]; then echo "same73 v73 case $1 $2: $c and $b differ WRONG"
  else echo "same73 v73 case $1 ${2:-}: NOT THE SAME [$A] [$C] [$B]"; fi
}
line() { if [ "$1" = same73 ]; then shift; same73 "$@"; else one "$@"; fi; }
export -f one build same73 line
# fp8 weights have an HMX kernel from v79 up
# dit/176: v81 (8 Elite Gen 5) has its own INT8 HMX branches: V, plain, SITU and q/k of a scaled fp8 MOSS-Image file. No LoRA and no
# fp16 case there: SDK 6.6's v81 simulator gives 0 for any fp16 HMX product, one tile of 1.0 x 0.5 included (v79's is right).
V81="43 53 61 64 66 68 71"  # (dit/252: 66, 68, 71)
F8=$(grep -c "CASE == .*F8_E4M3" "$D/simtest.c")
X=$((2 * N - F8 + N - F8 + 3 * F + 2 * Q + $(wc -w <<< "$V81")))
{ for c in $(seq 1 "$N"); do echo "simtest v79 $c"; grep -q "CASE == $c).*F8_E4M3" "$D/simtest.c" || echo "simtest v75 $c"; done; for c in $(seq 1 "$F"); do echo "simfa v79 $c"; echo "simfa v75 $c"; echo "simfa v73 $c"; done  # dit/185: below v79 too
  for c in $(seq 1 "$Q"); do echo "simq v79 $c"; echo "simq v75 $c"; done
  for c in $(seq 1 "$N"); do grep -q "CASE == $c).*F8_E4M3" "$D/simtest.c" || echo "same73 $c"; done; echo "same73 33 control"
  for c in $V81; do echo "simtest v81 $c"; done; echo "simtest v81 61 control"
  echo "simtest v79 2 control"; echo "simtest v79 6 control"; echo "simtest v79 33 control"; echo "simtest v79 35 control"; echo "simtest v79 39 control"; echo "simtest v79 41 control"; echo "simtest v79 44 control"; echo "simtest v79 47 control"; echo "simtest v79 53 control"; echo "simtest v79 56 control"; echo "simtest v79 61 control"; echo "simtest v79 66 control"; echo "simtest v79 69 control"; echo "simtest v79 73 control"; echo "simtest v79 77 control"; echo "simfa v79 1 control"; echo "simfa v75 1 control"; echo "simfa v79 5 control"; echo "simq v79 1 control"; } > "$O/list"
[ "$(grep -vc control "$O/list")" = $X ] && [ "$(grep -c control "$O/list")" = 21 ] || { echo "the list is not $X cases and 21 controls"; exit 1; }
# PART=<i>/<n>: every n-th line of the list from the i-th (CI runs the parts side by side); the whole list is counted first
PART=${PART:-1/1}; I=${PART%/*} M=${PART#*/}
awk -v i="$I" -v m="$M" "NR % m == i % m" "$O/list" > "$O/part"; X=$(grep -vc control "$O/part" || true) K=$(grep -c control "$O/part" || true)
xargs -a "$O/part" -P "$(nproc)" -L 1 bash -c 'line "$@"' _ | tee "$O/all.txt"
# a worker thread has a 16 KB stack and the simulator one large one, so no test above sees an overflow: the frames are read instead
[ "$I" = 1 ] || B="stack: 1 frames, read in part 1: none"
[ "$I" != 1 ] || B=$(for f in simtest-v79-37 simtest-v79-1 simtest-v79-70 simtest-v73-37 simtest-v73-1 simtest-v73-70 simfa-v79-1 simfa-v75-1; do IFS=- read -r s a c <<< "$f"; [ -f "$O/$f" ] || build "$s" "$a" "$c"; "$T/hexagon-llvm-objdump" -d --mcpu=hexagon$a --mattr=+hvx$a,+hvx-length128b "$O/$f"; done | python3 -c '
import re, sys
f = ""; n = 0; bad = {}
for l in sys.stdin:
    m = re.match(r"[0-9a-f]+ <(.*)>:$", l)
    if m: f = m[1]
    m = re.search(r"allocframe\(.*?#(0x[0-9a-f]+)\)", l)
    if m:
        n += 1
        if int(m[1], 16) > 12288 and f not in ("main", "run", "plain_int8"): bad[f] = int(m[1], 16)
print("stack: %d frames read, over 12 KB: %s" % (n, bad or "none"))'); echo "$B"
P=$(grep -v control "$O/all.txt" | grep -c ' ok$' || true); C=$(grep control "$O/all.txt" | grep -c ' WRONG$' || true)
echo "simulator, part $PART: $P of $X cases ok, $C of $K controls caught"
[ "$P" = $X ] && [ "$C" = $K ] && [[ "$B" =~ ^stack:\ [1-9][0-9]*\ frames.*none$ ]]

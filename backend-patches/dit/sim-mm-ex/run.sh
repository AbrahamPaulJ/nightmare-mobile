#!/bin/bash
# HEXAGON_SDK=<sdk root> GGML_TREE=<ggml with the series and 120-133> bash run.sh     one simulator process a case
set -euo pipefail
export T=$(ls -d "$HEXAGON_SDK"/tools/HEXAGON_Tools/*/Tools/bin | sort -V | tail -1)
export H=$GGML_TREE/src/ggml-hexagon/htp D=$(cd "$(dirname "$0")" && pwd) O=$(mktemp -d)
N=$(grep -c 'if (CASE == ' "$D/simtest.c") F=$(grep -c 'if (CASE == ' "$D/simfa.c") Q=$(grep -c 'if (CASE == ' "$D/simq.c")
sed '/^static void fa_phase_softmax_and_build_d/,$d' "$H/flash-attn-ops.c" > "$O/fa-softmax.c"
one() {  # source arch case [control]
  local SRC=$1; shift
  local Q=$HEXAGON_SDK/rtos/qurt/compute$1/include X=$O/$SRC-$1-$2${3:-}
  "$T/hexagon-clang" -m$1 -mhvx -mhvx-length=128B -mhmx -O2 -DNDEBUG -DCASE=$2 ${3:+-DCONTROL} -w -I"$HEXAGON_SDK/incs" -I"$HEXAGON_SDK/incs/stddef" \
    -I"$H" -I"$H/.." -I"$H/../.." -I"$GGML_TREE/include" -I"$Q/qurt" -I"$Q/posix" -I"$Q" -I"$O" "$D/$SRC.c" -o "$X" -lhexagon > "$X.log" 2>&1 &&
  (cd "$O" && timeout 600 "$T/hexagon-sim" -m$1 --quiet "$X" >> "$X.log" 2>&1) || true
  local L; L=$(grep -E "simtest (q4_0|f16|mxfp4|fp8|softmax|quantizer)|case too|solve FAILED|FARF|xception|CRASH|error:" "$X.log" | head -3 || true)
  echo "$SRC $1 case $2 ${3:-}: ${L:-no result: $(tail -2 "$X.log" | tr '\n' ' ')}"
}
export -f one
# fp8 weights have an HMX kernel from v79 up
X=$((2 * N - $(grep -c "CASE == .*F8_E4M3" "$D/simtest.c") + F + 2 * Q))
{ for c in $(seq 1 "$N"); do echo "simtest v79 $c"; grep -q "CASE == $c).*F8_E4M3" "$D/simtest.c" || echo "simtest v75 $c"; done; for c in $(seq 1 "$F"); do echo "simfa v79 $c"; done
  for c in $(seq 1 "$Q"); do echo "simq v79 $c"; echo "simq v75 $c"; done
  echo "simtest v79 2 control"; echo "simtest v79 6 control"; echo "simtest v79 33 control"; echo "simtest v79 35 control"; echo "simfa v79 1 control"; echo "simq v79 1 control"; } | xargs -P "$(nproc)" -L 1 bash -c 'one "$@"' _ | tee "$O/all.txt"
P=$(grep -v control "$O/all.txt" | grep -c ' ok$' || true); C=$(grep control "$O/all.txt" | grep -c ' WRONG$' || true)
echo "simulator: $P of $X cases ok, $C of 6 controls caught"
[ "$P" = $X ] && [ "$C" = 6 ]

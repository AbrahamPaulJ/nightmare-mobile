#!/bin/bash
# HEXAGON_SDK=<sdk root> GGML_TREE=<ggml with the series and 120-122> bash run.sh     one simulator process a case
set -euo pipefail
export T=$(ls -d "$HEXAGON_SDK"/tools/HEXAGON_Tools/*/Tools/bin | sort -V | tail -1)
export H=$GGML_TREE/src/ggml-hexagon/htp D=$(cd "$(dirname "$0")" && pwd) O=$(mktemp -d)
N=$(grep -c 'if (CASE == ' "$D/simtest.c")
one() {  # arch case [control]
  local Q=$HEXAGON_SDK/rtos/qurt/compute$1/include X=$O/$1-$2${3:-}
  "$T/hexagon-clang" -m$1 -mhvx -mhvx-length=128B -mhmx -O2 -DNDEBUG -DCASE=$2 ${3:+-DCONTROL} -w -I"$HEXAGON_SDK/incs" -I"$HEXAGON_SDK/incs/stddef" \
    -I"$H" -I"$H/.." -I"$H/../.." -I"$GGML_TREE/include" -I"$Q/qurt" -I"$Q/posix" -I"$Q" "$D/simtest.c" -o "$X" -lhexagon > "$X.log" 2>&1 &&
  (cd "$O" && timeout 600 "$T/hexagon-sim" -m$1 --quiet "$X" >> "$X.log" 2>&1) || true
  local L; L=$(grep -E "simtest (q4_0|f16)|case too|solve FAILED|FARF|xception|CRASH|error:" "$X.log" | head -3 || true)
  echo "$1 case $2 ${3:-}: ${L:-no result: $(tail -2 "$X.log" | tr '\n' ' ')}"
}
export -f one
{ for c in $(seq 1 "$N"); do echo "v79 $c"; echo "v75 $c"; done; echo "v79 2 control"; echo "v79 6 control"; } | xargs -P "$(nproc)" -L 1 bash -c 'one "$@"' _ | tee "$O/all.txt"
P=$(grep -v control "$O/all.txt" | grep -c ' ok$' || true); C=$(grep control "$O/all.txt" | grep -c ' WRONG$' || true)
echo "simulator: $P of $((2 * N)) cases ok, $C of 2 controls caught"
[ "$P" = $((2 * N)) ] && [ "$C" = 2 ]

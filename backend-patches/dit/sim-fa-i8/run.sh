#!/bin/bash
# HEXAGON_SDK=<sdk root> GGML_TREE=<ggml with the series and 175, 178> bash run.sh     one simulator process a case
set -euo pipefail
export T=$(ls -d "$HEXAGON_SDK"/tools/HEXAGON_Tools/*/Tools/bin | sort -V | tail -1)
export H=$GGML_TREE/src/ggml-hexagon/htp D=$(cd "$(dirname "$0")" && pwd) O=$(mktemp -d)
one() {  # source arch case [control]
  local SRC=$1; shift
  local Q=$HEXAGON_SDK/rtos/qurt/compute$1/include X=$O/$SRC-$1-$2${3:-}
  "$T/hexagon-clang" -m$1 -mhvx -mhvx-length=128B -mhmx -O2 -DNDEBUG -DCASE=$2 ${3:+-DCONTROL} -w -I"$HEXAGON_SDK/incs" -I"$HEXAGON_SDK/incs/stddef" \
    -I"$H" -I"$H/.." -I"$H/../.." -I"$GGML_TREE/include" -I"$Q/qurt" -I"$Q/posix" -I"$Q" "$D/$SRC.c" -o "$X" -lhexagon > "$X.log" 2>&1 &&
  (cd "$O" && timeout 1500 "$T/hexagon-sim" -m$1 --quiet "$X" >> "$X.log" 2>&1) || true
  local L; L=$(grep -E "simtest|FARF|xception|CRASH|error|undefined" "$X.log" | head -6 | paste -sd' ' || true)
  echo "$SRC $1 case $2 ${3:-}: ${L:-no result: $(tail -3 "$X.log" | tr '\n' ' ')}"
}
export -f one
{ for s in simtest convtest; do for c in 1 2 3 4 5; do echo "$s v73 $c"; echo "$s v79 $c"; done; echo "$s v73 1 control"; echo "$s v73 2 control"; done; for c in 6 7 8 9 10 11 12 13 14 15 16 17; do echo "convtest v73 $c"; echo "convtest v79 $c"; done; echo "convtest v73 8 control"; echo "convtest v73 12 control"; echo "convtest v73 14 control"; echo "convtest v73 16 control"; for c in 1 2 3 4 5; do echo "gntest v73 $c"; echo "gntest v79 $c"; done; echo "gntest v73 1 control"; echo "gntest v73 4 control"; echo "gntest v79 5 control"; for c in 6 7 8 9; do echo "simtest v73 $c"; echo "simtest v79 $c"; done; echo "simtest v73 6 control"; echo "simtest v73 8 control"; for c in 1 2 3 4 5 6 7 8; do echo "wttest v73 $c"; echo "wttest v79 $c"; done; echo "wttest v73 1 control"; echo "wttest v79 2 control"; } > "$O/list"
[ "$(grep -vc control "$O/list")" = 78 ] && [ "$(grep -c control "$O/list")" = 15 ] || { echo "the list is not 78 cases and 15 controls"; exit 1; }
# PART=<i>/<n>: every n-th line of the list from the i-th (CI runs the parts side by side); the whole list is counted first
PART=${PART:-1/1}; I=${PART%/*} M=${PART#*/}
awk -v i="$I" -v m="$M" "NR % m == i % m" "$O/list" > "$O/part"; X=$(grep -vc control "$O/part" || true) K=$(grep -c control "$O/part" || true)
xargs -a "$O/part" -P "$(nproc)" -L 1 bash -c 'one "$@"' _ | tee "$O/all.txt"
P=$(grep -v control "$O/all.txt" | grep -c ' ok$' || true); C=$(grep control "$O/all.txt" | grep -c ' WRONG$' || true)
echo "simulator, part $PART: $P of $X cases ok, $C of $K controls caught"
[ "$P" = $X ] && [ "$C" = $K ]

#!/bin/bash
# HEXAGON_SDK=<sdk root> GGML_TREE=<ggml with the series> ARCHS="73 79" bash run.sh
set -euo pipefail
export T=$(ls -d "$HEXAGON_SDK"/tools/HEXAGON_Tools/*/Tools/bin | sort -V | tail -1)
export H=$GGML_TREE/src/ggml-hexagon/htp D=$(cd "$(dirname "$0")" && pwd) O=$(mktemp -d)
python3 "$D/mk.py" "$D/../sim-mm-ex/simtest.c" "$H/dma-queue.c" "$D/cases.c" "$O/wide.c"
one() {
  local Q=$HEXAGON_SDK/rtos/qurt/computev$1/include X=$O/w-$1-$2
  "$T/hexagon-clang" -mv$1 -mhvx -mhvx-length=128B -mhmx -O2 -mllvm -disable-handle-qfp -DNDEBUG -DCASE=$2 -w -I"$HEXAGON_SDK/incs" -I"$HEXAGON_SDK/incs/stddef" \
    -I"$H" -I"$H/.." -I"$H/../.." -I"$GGML_TREE/include" -I"$Q/qurt" -I"$Q/posix" -I"$Q" -I"$O" "$O/wide.c" -o "$X" -lhexagon > "$X.log" 2>&1 || { echo "v$1 case $2 BUILD"; grep error "$X.log" | head -5; return 0; }
  for t in "" --timing; do
    timeout 900 "$T/hexagon-sim" -mv$1 --quiet $t "$X" > "$X$t.txt" 2>&1 || true
    grep -aE '^(wide|room)|solve FAILED|FARF|xception|CRASH|rror' "$X$t.txt" | tail -8 | sed "s/^/${t:-plain   } /" || { echo "v$1 case $2 $t: no result"; tail -3 "$X$t.txt"; }
  done
}
export -f one
for a in ${ARCHS:-73 79}; do for c in 1 2 3 4 5 6 7; do echo "$a $c"; done; done | xargs -P "$(nproc)" -L 1 bash -c 'one "$@"' _ | tee "$O/all.txt"

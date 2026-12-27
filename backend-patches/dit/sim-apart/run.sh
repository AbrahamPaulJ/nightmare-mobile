#!/bin/bash
# HEXAGON_SDK=<sdk root> OLD_TREE=<ggml with the series, without 291> GGML_TREE=<the same with 291> bash run.sh <arch>     both must give the same bits
set -euo pipefail
T=$(ls -d "$HEXAGON_SDK"/tools/HEXAGON_Tools/*/Tools/bin | sort -V | tail -1) D=$(cd "$(dirname "$0")" && pwd) O=$(mktemp -d) A=$1 Q=$HEXAGON_SDK/rtos/qurt/compute$1/include
one() {  # name tree source flags...
  local X=$O/$1 H=$2/src/ggml-hexagon/htp G=$2 S=$3; shift 3
  "$T/hexagon-clang" -m$A -mhvx -mhvx-length=128B -mhmx -O2 -mllvm -disable-handle-qfp -DNDEBUG -w "$@" -I"$HEXAGON_SDK/incs" -I"$HEXAGON_SDK/incs/stddef" -I"$H" -I"$H/.." -I"$H/../.." \
    -I"$G/include" -I"$Q/qurt" -I"$Q/posix" -I"$Q" "$S" -o "$X" -lhexagon || return 1
  (cd "$O" && timeout 1500 "$T/hexagon-sim" -m$A --quiet "$X" 2>&1 | grep -E "hash|aparttest|FARF|xception|CRASH" > "$X.txt") || true
}
BAD=0 N=0
for p in 1 2 3 conv-1 conv-2 conv-3 conv-7 fa-1 fa-6 fa-8; do
  case $p in conv-*) S=$D/../sim-fa-i8/convtest.c F=-DCASE=${p#*-};; fa-*) S=$D/../sim-fa-i8/simtest.c F=-DCASE=${p#*-};; *) S=$D/aparttest.c F=-DPART=$p;; esac
  [[ " ${PARTS:-$p} " == *" $p "* ]] || continue
  one old-$p "$OLD_TREE" "$S" $F; one new-$p "$GGML_TREE" "$S" $F
  n=$(grep -c hash "$O/new-$p.txt" || true); N=$((N + n))
  if [ "$n" -gt 0 ] && cmp -s "$O/old-$p.txt" "$O/new-$p.txt" && ! grep -qE "WRONG|FARF|xception|CRASH" "$O/new-$p.txt" && { [[ $p == *-* ]] || grep -q ": end" "$O/new-$p.txt"; }; then echo "$A $p: $n outputs, the same bits"
  else BAD=1; echo "$A $p: DIFFERENT"; diff "$O/old-$p.txt" "$O/new-$p.txt" | head -20 || true; tail -3 "$O/new-$p.txt"; fi
done
[ $BAD = 0 ] && echo "aparttest $A: PASS, $N outputs" || { echo "aparttest $A: FAIL"; exit 1; }

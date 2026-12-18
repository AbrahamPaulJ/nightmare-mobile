#!/bin/bash
# HEXAGON_SDK=<sdk root> GGML_TREE=<ggml with the series and 120> bash run.sh
set -euo pipefail
T=$(ls -d "$HEXAGON_SDK"/tools/HEXAGON_Tools/*/Tools/bin | sort -V | tail -1)
H=$GGML_TREE/src/ggml-hexagon/htp; D=$(cd "$(dirname "$0")" && pwd)
run_one() {
  local A=$1 NAME=$2; shift 2
  local Q=$HEXAGON_SDK/rtos/qurt/compute$A/include
  "$T/hexagon-clang" -m$A -mhvx -mhvx-length=128B -mhmx -O2 -DNDEBUG "$@" -I"$HEXAGON_SDK/incs" -I"$HEXAGON_SDK/incs/stddef" \
    -I"$H" -I"$H/.." -I"$H/../.." -I"$GGML_TREE/include" -I"$Q/qurt" -I"$Q/posix" -I"$Q" "$D/simtest.c" -o "/tmp/$NAME-$A" -lhexagon
  "$T/hexagon-sim" -m$A "/tmp/$NAME-$A" > "/tmp/$NAME-$A.log" 2>&1 || true
  echo "== $NAME $A"; grep -E "simtest|FARF|solve|xception|CRASH|rror" "/tmp/$NAME-$A.log" | head -20 || tail -5 "/tmp/$NAME-$A.log"
}
run_one v79 ex & run_one v75 ex & run_one v79 control -DCONTROL & wait
grep -q "simtest: PASS" /tmp/ex-v79.log && grep -q "simtest: PASS" /tmp/ex-v75.log
if grep -q "simtest: PASS" /tmp/control-v79.log; then echo "the control passed: the check is blind"; exit 1; fi
echo "simulator: both archs pass, the control fails as it should"

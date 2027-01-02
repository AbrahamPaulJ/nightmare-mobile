#!/bin/bash
# HEXAGON_SDK=<sdk root> GGML_TREE=<ggml with the series> bash run.sh <test> <arch>     guardtest: dit/222, gelutest: dit/223
set -euo pipefail
T=$(ls -d "$HEXAGON_SDK"/tools/HEXAGON_Tools/*/Tools/bin | sort -V | tail -1)
H=$GGML_TREE/src/ggml-hexagon/htp D=$(cd "$(dirname "$0")" && pwd) O=$(mktemp -d) Q=$HEXAGON_SDK/rtos/qurt/compute$2/include F=
if grep -q HTP_OPFLAGS_ACT_GUARD "$H/htp-ops.h"; then F="-DHAS_GUARD"; fi
if grep -q HTP_OPFLAGS_MM_CHECK "$H/htp-ops.h"; then F="$F -DHAS_MMC"; fi
if grep -q HTP_OP_CONV_2D_DW "$H/htp-ops.h"; then F="$F -DHAS_DW"; fi
if grep -q HTP_OP_UNARY_GELU_TANH "$H/htp-ops.h"; then F="$F -DHAS_GELU"; fi
"$T/hexagon-clang" -m$2 -mhvx -mhvx-length=128B -mhmx -O2 -DNDEBUG $F -w -I"$HEXAGON_SDK/incs" -I"$HEXAGON_SDK/incs/stddef" -I"$H" -I"$H/.." -I"$H/../.." \
  -I"$GGML_TREE/include" -I"$Q/qurt" -I"$Q/posix" -I"$Q" "$D/$1.c" -o "$O/t" -lhexagon
cd "$O" && timeout 900 "$T/hexagon-sim" -m$2 --quiet "$O/t" | grep -E "$1|FARF|xception|CRASH"

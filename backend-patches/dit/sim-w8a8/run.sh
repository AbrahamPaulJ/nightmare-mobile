#!/bin/bash
# dit/115 on the Hexagon simulator (no phone): the INT8 chain of matmul-w8a8.c on one chunk, single-threaded, against
# a double-precision reference, and the tile-layout fixes against upstream llama.cpp's tiles byte for byte.
#
#   HEXAGON_SDK=<.../6.6.0.0>  GGML_TREE=<ggml with the dit series' *.ggml.patch and 115 applied>  bash run.sh [flags]
#
# flags go to the compiler: -DFULL adds K 2560-4096 and odd column-tile cases (minutes each), -DGAUSS uses roughly
# Gaussian weights (uniform full-scale blocks are FWHT's worst case), -DAB runs FWHT off/on on the same data,
# -DNOFIX skips the layout fix (the control: every case must then fail). ARCHS="v73 v79" by default.
# hexagon-sim needs libncurses.so.5 (a symlink to .so.6 in LD_LIBRARY_PATH works). HMX is enabled by SSR bit 26.
# Measured 2026-12-14, v79: Q4_0 / Q8_0 / F8 rel-err 0.012-0.017; -DNOFIX 1.0-1.45.
set -e
T=$HEXAGON_SDK/tools/HEXAGON_Tools/19.0.07/Tools/bin
H=$GGML_TREE/src/ggml-hexagon/htp
D=$(cd "$(dirname "$0")" && pwd)
for A in ${ARCHS:-v73 v79}; do
  Q=$HEXAGON_SDK/rtos/qurt/compute$A/include
  $T/hexagon-clang -m$A -mhvx -mhvx-length=128B -O2 "$D/fixtest.c" -o /tmp/w8a8-fix-$A -lhexagon
  $T/hexagon-sim -m$A /tmp/w8a8-fix-$A | grep fixtest
  $T/hexagon-clang -m$A -mhvx -mhvx-length=128B -mhmx -O2 "$@" -I$HEXAGON_SDK/incs -I$HEXAGON_SDK/incs/stddef \
    -I$H -I$H/.. -I$H/../.. -I$GGML_TREE/include -I$Q/qurt -I$Q/posix -I$Q "$D/chaintest.c" -o /tmp/w8a8-chain-$A -lhexagon
  $T/hexagon-sim -m$A /tmp/w8a8-chain-$A | grep -E "rel-err|chaintest|CRASH|exception"
done

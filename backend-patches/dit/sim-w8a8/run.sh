#!/bin/bash
# dit/115 on the Hexagon simulator (no phone): the INT8 chain of matmul-w8a8.c on one chunk, single-threaded, against
# a double-precision reference, and the tile-layout fixes against upstream llama.cpp's tiles byte for byte.
#
#   HEXAGON_SDK=<.../6.6.0.0>  GGML_TREE=<ggml with the dit series' *.ggml.patch and 115 applied>  bash run.sh [flags]
#
# flags go to the compiler: -DFULL adds K 2560-4096 and odd column-tile cases (minutes each), -DGAUSS uses roughly
# Gaussian weights (uniform full-scale blocks are FWHT's worst case), -DAB runs FWHT off/on on the same data,
# -DNOFIX skips the layout fix (the control: every case must then fail). ARCHS="v73 v79" by default.
# -DCYC prints the packets of each step a value (no memory stalls, one thread). -DONLY_Q8_4096 / -DONLY_REST run single big cases; -DNOMAP keeps the simulator's own VTCM mapping and -DVSHIFT=<bytes>
# moves the layout. hexagon-sim needs libncurses.so.5 (a symlink to .so.6 in LD_LIBRARY_PATH works); HMX is enabled
# by SSR bit 26 (chaintest.c sets it).
# ⚠ The simulator maps VTCM in 1 MB pages and faults an HMX range that crosses one ("Coprocessor VMEM address error",
# badva at the range start). On the phone VTCM is a single page (main.c asks for one), so this is the test bench, not
# the kernel: pick a VSHIFT that keeps the case's ranges inside a page, or a case under 1 MB with VSHIFT=0.
# Measured 2026-12-14 (v73 and v79): Q4_0 / Q8_0 / F8 rel-err 0.012-0.018 (K 256-4096, odd and even column tiles,
# bias, FWHT on and off); -DNOFIX 1.0-1.45. Uniform full-scale weights are FWHT's worst case (0.05 with it, 0.015
# without); with -DGAUSS FWHT is the better one (Q8_0 0.0117 against 0.0147).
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
  $T/hexagon-sim -m$A ${SIMFLAGS:-} /tmp/w8a8-chain-$A | grep -E "rel-err|chaintest|CRASH|exception"
done

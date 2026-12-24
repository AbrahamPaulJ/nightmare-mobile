#!/bin/bash
# sim.sh sweep|rows <arch...>: with the compiler options the skels are built with (htp/cmake-toolchain.cmake), before and after dit/273
set -uo pipefail
W=$1; shift; D=$(cd "$(dirname "$0")" && pwd); O=$(mktemp -d); G=/tmp/up/ggml; bad=0
B=$(ls -d "$HEXAGON_SDK"/tools/HEXAGON_Tools/*/Tools/bin | sort -V | tail -1); "$B/hexagon-clang" --version | head -1
for a in "$@"; do for w in old new; do
  H=$G/src/ggml-hexagon/htp-$w; Q=$HEXAGON_SDK/rtos/qurt/compute$a/include; X=$O/$W-$a-$w; mkdir -p $O/$w
  sed '/^static void fa_phase_softmax_and_build_d/,$d' $H/flash-attn-ops.c > $O/$w/fa-softmax.c
  "$B/hexagon-clang" -mcpu=$a -m$a -mhvx=$a -mhvx-length=128B -mhmx -O2 -fvectorize -flto -DNDEBUG -w -DWHICH="\"$w\"" -I$O/$w -I$H -I$H/.. -I$G/src -I$G/include \
    -I"$HEXAGON_SDK/incs" -I"$HEXAGON_SDK/incs/stddef" -I$Q/qurt -I$Q/posix -I$Q $D/$W.c -o $X -lhexagon > $X.log 2>&1 || { echo "OUT $a $w does not build"; grep error: $X.log | head -5; bad=1; continue; }
  if [ $W = sweep ]; then (cd $O; timeout 600 "$B/hexagon-sim" -m$a --quiet $X) > $X.out 2>&1; grep '^OUT' $X.out | cut -c5- || { tail -5 $X.out; bad=1; }
  else for f in /tmp/rows/*.bin; do ( R=$(mktemp -d); cp $f $R/rows.bin; cd $R; timeout 2400 "$B/hexagon-sim" -m$a --quiet $X > out 2>&1; grep '^OUT' out | sed "s/^OUT/$(basename $f)/" || tail -5 out ) & done; wait; fi
done; done; exit $bad

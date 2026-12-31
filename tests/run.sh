#!/bin/bash
# run.sh ARCH AUDIOCPP: our Hexagon kernels on hexagon-sim, each beside a run that is wrong on purpose and must be caught.
# Needs HEXAGON_SDK. OLD_SSM: ssm-silu-ops.c before patch 009, vtcmtest's control. Exit 1 unless every line is as wanted.
A=$1; G=$(cd "$2" && pwd)/external/ggml; H=$G/src/ggml-hexagon/htp; P=$(cd "$(dirname "$0")" && pwd); S=$HEXAGON_SDK
T=$(dirname "$(find "$S/tools" -name hexagon-clang | head -1)"); Q=$S/rtos/qurt/compute$A/include; W=$(mktemp -d); OUT=$W/out; mkdir $OUT
[ -x "$T/hexagon-sim" ] && [ -d "$Q" ] && [ -s "$OLD_SSM" ] || { echo "no simulator, no headers for $A or no OLD_SSM"; exit 1; }
one() {  # NAME SOURCE WANT DEFINES...
  local n=$1 src=$2 want=$3 b=$W/$1; shift 3; mkdir -p $b.d
  "$T/hexagon-clang" -m$A -mhvx -mhvx-length=128B -mhmx -O2 -DNDEBUG=1 -DFP32_QUANTIZE_GROUP_SIZE=128 "$@" -include $P/fakes.h -I$S/incs -I$S/incs/stddef -I$H -I$H/.. -I$H/../.. \
    -I$G/include -I$Q/qurt -I$Q/posix -I$Q $P/$src -o $b -lhexagon > $b.log 2>&1 || { echo "BAD $A $n: does not compile: $(grep -m2 -E 'error|undefined' $b.log)" > $OUT/$n; return; }
  ( cd $b.d; timeout 600 "$T/hexagon-sim" -m$A $b > $b.log 2>&1 < /dev/null )
  local l; l=$(grep -E '^(simtest|vtcmtest)' $b.log | head -1)
  case "$l" in *"$want") echo "OK  $A $n: $l";; *) echo "BAD $A $n: wanted '$want': ${l:-$(tail -n 2 $b.log | tr '\n' ' ')}";; esac > $OUT/$n; }
L=0; go() { one "$@" & L=$((L+1)); [ $((L % $(nproc))) = 0 ] && wait; }
go sine simtest.c " ok" -DCASE=99
for c in 0 1 2 3 4 5 6; do go conv$c simtest.c " ok" -DCASE=$c; done
go conv0-wrong-alpha simtest.c " ok" -DCASE=0 -DWRONG=1; go conv0-wrong-taps simtest.c " ok" -DCASE=0 -DWRONG=2
for x in 0 1; do go ssm-wrong$x ssmtest.c " ok" -DWRONG=$x; go shape-wrong$x shapetest.c " ok" -DWRONG=$x; done
go matmul-after-009 vtcmtest.c "-> SAME" "-DSSMFILE=\"$H/ssm-silu-ops.c\""; go matmul-before-009 vtcmtest.c "-> STALE" "-DSSMFILE=\"$OLD_SSM\""
wait; cat $OUT/*; n=$(cat $OUT/* | grep -c '^OK '); [ $n = 16 ] && { echo "$A: all 16 as wanted"; exit 0; }; echo "$A: only $n of 16 as wanted"; exit 1

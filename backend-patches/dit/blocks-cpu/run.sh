#!/bin/bash
# SD_TREE=<stable-diffusion.cpp with the series> SD_BUILD=<its CPU build: target stable-diffusion, static> bash run.sh
# Each case: the fused graph's picture against the separate ops', the fused ops it must hold, and every LoRA tensor used in both.
set -euo pipefail
D=$(cd "$(dirname "$0")" && pwd) O=$(mktemp -d); trap 'rm -rf "$O"' EXIT
g++ -std=c++17 -O2 -w -DGGML_MAX_NAME=160 -I"$SD_TREE/include" -I"$SD_TREE/src" -I"$SD_TREE" -I"$SD_TREE/ggml/include" -I"$SD_TREE/ggml/src" -I"$SD_TREE/thirdparty" "$D/blocktest.cpp" \
  -o "$O/t" -Wl,--start-group $(find "$SD_BUILD" -name '*.a') -Wl,--end-group -lpthread -ldl -lm
export NM_ZIMAGE_NORMED_RESIDUAL=1  # dit/335 is off unless asked for
OFF="NM_LORA_FUSED=0 NM_FLUX_FUSED=0 NM_ZIMAGE_FUSED=0 NM_ZIMAGE_NORMED_RESIDUAL=0 NM_ANIMA_QKV_FUSED=0 NM_ANIMA_FFN_FUSED=0 NM_KREA_FFN_FUSED=0"
rms() { python3 - "$1" "$2" <<'P'
import struct, sys
a, b = (struct.unpack('<%df' % (len(d) // 4), d) for d in (open(f, 'rb').read() for f in sys.argv[1:3]))
assert len(a) == len(b) and len(a) > 0
print('%.1e' % ((sum((x - y) ** 2 for x, y in zip(a, b)) / sum(y * y for y in b)) ** .5))
P
}
fail=0; X=MUL_MAT_EX
check() {  # family type n_lora keys "ops the fused graph must hold" [limit]
  local C="$1 $2 $3 $4" ok=ok w F S E; rm -f "$O"/*.bin
  if ! F=$("$O/t" $C "$O/f.bin" 2> "$O/err") || ! S=$(env $OFF "$O/t" $C "$O/s.bin" 2> "$O/err"); then echo "$C: CRASHED: $(grep -m1 -i "assert\|abort\|error" "$O/err")"; fail=1; return 0; fi
  E=$(rms "$O/f.bin" "$O/s.bin")
  python3 -c "import sys; sys.exit(not float('$E') < ${6:-1e-5})" || ok=WRONG
  for w in $5; do [[ " $F" == *" $w"* ]] || ok="$ok, no $w"; done
  [[ "$S" != *$X* ]] || ok="$ok, the separate graph is not separate"
  [ "${F##*|}" = "${S##*|}" ] || ok="$ok, LoRA tensors applied differ"; w=${F##* }; [ "${w%/*}" = "${w#*/}" ] || ok="$ok, a LoRA tensor unused"
  [ "$ok" = ok ] || fail=1
  echo "$C: rms $E: $ok"; echo "     fused: $F"; [ "$ok" = ok ] || echo "     apart: $S"
}
if [ -n "${LIST:-}" ]; then for f in ${LIST}; do for t in q4_0 fp8; do for n in 0 1 2; do check $f $t $n all "" || true; done; done; done; exit; fi
for t in q4_0 q8_0 fp8; do s=$([ $t = fp8 ] && echo s || true)
  for f in flux1s yak; do
    check $f $t 0 all "$X:2$s+0=1 $X:7$s+0=2 $X:6$s+0=1"
    for n in 1 2; do check $f $t $n all "$X:2$s+$n=1 $X:7$s+$n=2 $X:0$s+$n=2 SWIGLU=1"; done
  done
  check fluxd $t 0 all "$X:2$s+0=2 $X:7$s+0=4 $X:6$s+0=2"
  for n in 1 2; do check fluxd $t $n all "$X:2$s+$n=2 $X:7$s+$n=4 SWIGLU=2"; done
  check fluxd $t 1 attn "$X:2$s+1=2 $X:7$s+1=4 $X:6$s+0=2"   # a LoRA on the attention alone leaves the feed-forward fused
  check fluxd $t 1 ffn  "$X:2$s+0=2 $X:7$s+0=4 SWIGLU=2"     # and the other way round
  check zimage $t 0 all "$X:2$s+0=1 $X:7$s+0=2 $X:6$s+0=1"
  for n in 1 2; do check zimage $t $n all "$X:2$s+$n=1 $X:7$s+$n=2 SWIGLU=1"; done
  check zimage $t 1 attn "$X:7$s+1=2 $X:6$s+0=1"
  for n in 0 1; do check zimagem $t $n all "GATED_RESIDUAL=2 RMS_NORM=2"; done   # dit/335: of the four norms on whole rows only the two before the modulation are left
done
for t in q4_0 q8_0; do for n in 0 1 2; do check anima $t $n all "$X:2+$n=1 $X:3+$n=2 $X:5+$n=1"; done; check krea $t 0 all "$X:6+0=1"; check krea $t 1 attn "$X:6+0=1"; for n in 1 2; do check krea $t $n all "$X:0+$n=8 SWIGLU=1"; done; done
for n in 0 1; do check anima fp8 $n all "RMS_NORM=4 GELU=1"; done; check krea fp8 0 all "SWIGLU=1"   # Anima and Krea take no scaled fp8 into the ops with an activation
for f in flux1s fluxd zimage anima; do check $f q4_0 3 all "$X:2+3"; check $f q4_0 4 all ""; check $f fp8 3 all ""; done   # three fit, but not beside a scale; four never do
for f in flux1s fluxd zimage anima krea; do for n in 0 1; do check $f fp8row $n all ""; done; done   # a scale a channel
# the controls: each has to be seen
ctl() { local b=$1; shift; local C="$*" e; "$O/t" $C "$O/s.bin" > /dev/null; BAD=$b "$O/t" $C "$O/f.bin" > /dev/null; e=$(rms "$O/f.bin" "$O/s.bin")
  if python3 -c "import sys; sys.exit(not float('$e') > ${lim:-1e-2})"; then echo "control $b, $C: rms $e, caught"; else echo "control $b, $C: rms $e, NOT CAUGHT"; fail=1; fi; }
ctl gate flux1s q4_0 0 all; ctl gate fluxd fp8 0 all; ctl gate zimage q4_0 0 all; ctl gate krea q4_0 0 all; ctl slice flux1s q4_0 1 all; ctl slice zimage q4_0 0 all; ctl scale fluxd fp8 1 all; ctl part flux1s q4_0 1 all; ctl part anima q4_0 1 all
lim=3e-5 ctl vscale zimage q4_0 0 all   # the norm after the attention takes out all but the rounding: still three times over what a case may differ
[ $fail = 0 ] && echo "blocks-cpu: all ok" || { echo "blocks-cpu: FAILED"; exit 1; }

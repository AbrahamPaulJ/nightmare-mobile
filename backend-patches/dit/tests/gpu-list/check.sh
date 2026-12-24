#!/usr/bin/env bash
# check.sh <series> <series-gpu>: every patch of the NPU engine is in the GPU engine's list, there under a -gpu / -host / -host-gpu name, or
# in omitted.txt with a reason. The GPU engine also runs every NPU model once one model is set to the GPU, so a forgotten patch reaches them.
# (H3 Image would not start there and Klein 9B with a LoRA stopped the NPU below v75: 100, 107 and 108 had been left out.)
H=$(cd "$(dirname "$0")" && pwd); l() { grep -v '^#' "$1" | tr -s ' \r' '\n' | sed 's#.*/##' | grep .; }
bad=0; G=$(l "$2")
for p in $(l "$1"); do n=${p%.patch}; k=; case $n in *.ggml) k=.ggml;; *.sdcpp) k=.sdcpp;; esac; n=${n%$k}
  grep -qxE "$n(-gpu|-host|-host-gpu)?$k\.patch" <<< "$G" && continue
  grep -qE "^${n} " "$H/omitted.txt" && continue
  echo "not in the GPU list and no reason given: $p"; bad=1; done
[ $bad = 0 ] && echo "GPU list: every NPU patch is there or has its reason"; exit $bad

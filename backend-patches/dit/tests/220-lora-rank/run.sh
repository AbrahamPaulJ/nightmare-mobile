#!/bin/bash
# run.sh <stable-diffusion.cpp tree> <ggml libraries>: the rank every kind of LoRA divides its alpha by. The expressions are lora.hpp's own lines.
set -e
H=$(cd "$(dirname "$0")" && pwd); B=$(mktemp -d); tr -d '\r' < "$1/src/model/adapter/lora.hpp" > $B/l.hpp
sed -n '/^static inline int64_t nm_lora_rank/,/^}/p' $B/l.hpp > $B/fn.inc
pick() { sed -nE "s@$1@\\1@p" $B/l.hpp; }
put() {  # <macro name> <expressions, one a line> <how many there must be>
  [ "$(grep -c . <<< "$2")" = "$3" ] || { echo "$1: not $3 lines in lora.hpp"; exit 3; }
  echo "#define $1 { $(paste -sd, <<< "$2") }" >> $B/rank.inc; }
put LORA "$(pick '^ +int64_t rank = (.*lora_(up|down).*);$')" 2
put FUSED "$(pick '^ +scale_value = scalar_value\(lora_tensors\[pre \+ "\.alpha"\]\) / (.*);$')" 1
put LOHA "$(pick '^ +int64_t rank = ([^;]*hada_1_down[^;]*);.*$')" 1
put LOKR1 "$(pick '^ +rank = (.*lokr_w1_[ab].*);$')" 2
put LOKR2 "$(pick '^ +rank = (.*lokr_w2_[ab].*);$')" 2
put LOKR_START "$(sed -nE 's@^ +int(64_t)? rank = ([0-9]);.*$@\2@p' $B/l.hpp)" 2
put LOKR_WHOLE "$(pick '^ +if \(rank == ([0-9])\) \{$')" 2
cp "$H/t.cpp" $B; ${CXX:-g++} -std=c++17 -O1 -w -I$B -I"$1/ggml/include" $B/t.cpp $2 ${CFLAGS_EXTRA:-} -o $B/t
if [ -z "$SYNTAX_ONLY" ]; then $B/t; fi

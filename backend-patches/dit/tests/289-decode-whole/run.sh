#!/usr/bin/env bash
# run.sh <engine tree without dit/289> <with it>: without NM_VAE_DECODE_WHOLE every case is the same byte for byte; with it the decode takes the
# largest step that fits, goes one down when it is refused, and the encode, the previews and other families stay as they were.
# OBJ=<dir>: the two trees as tests/233-encode-failed built them (<dir>/<tree's name>); built here when missing.
H=$(cd "$(dirname "$0")" && pwd); W=$(mktemp -d); BAD=0
make_it() {  # tree out
  local t=$1 O=${OBJ:-$W/obj}/$(basename "$1"); mkdir -p "$O"
  if [ ! -f "$O/ok" ]; then
    cmake -S $t -B $O -DCMAKE_BUILD_TYPE=Debug -DCMAKE_CXX_FLAGS_DEBUG=-O0 -DCMAKE_C_FLAGS_DEBUG=-O1 -DSD_BUILD_EXAMPLES=OFF -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DBUILD_SHARED_LIBS=OFF > $W/c.log 2>&1 &&
      cmake --build $O -j ${JOBS:-$(nproc)} --target stable-diffusion > $W/b.log 2>&1 || { tail -5 $W/c.log $W/b.log; exit 3; }
    touch $O/ok
  fi
  g++ -w -std=c++17 -O1 -DGGML_MAX_NAME=160 -I$t -I$t/src -I$t/include -I$t/ggml/include -I$t/ggml/src -I$t/thirdparty "$H/t.cpp" -Wl,--allow-multiple-definition \
    -Wl,--start-group $(find $O -name '*.a') -Wl,--end-group -lpthread -ldl -o "$2" 2> $W/t.log || { grep -m8 "error\|undefined" $W/t.log; exit 3; }
}
make_it "$1" $W/old; make_it "$2" $W/new
want() {  # case, the tiles computed, whether the bytes are today's
  local o n s=no; o=$(NM_VAE_DECODE_WHOLE=${KEEP:-2000} $W/old $1 | head -1); n=$(NM_VAE_DECODE_WHOLE=${KEEP:-2000} $W/new $1); [ "$o" = "$(head -1 <<< "$n")" ] && s=yes
  [ "$o" = "$($W/new $1)" ] || { echo "$1: without the switch not as before: $o | $($W/new $1)"; BAD=1; }
  if [[ "$(head -1 <<< "$n")" == "$1: $2 "* ]] && [ $s = $3 ]; then echo "ok $n"; else echo "WRONG, expected $2 (as today: $3), today $o, now $n"; BAD=1; fi
}
want plain "1x[64x64]" no
want room "1x[64x64]" no
want less "2x[64x40]" no
want tight "9x[32x32]" no
want none "25x[16x16]" yes
want unknown "25x[16x16]" yes
want refused "1x[64x64] 2x[64x40]" no
want refused2 "1x[64x64] 1x[64x40] 9x[32x32]" no
want refused3 "1x[64x64] 1x[64x40] 1x[32x32] 25x[16x16]" no
want wide "2x[53x60]" no
want tall "1x[60x84]" no
want small "1x[24x20]" no
want one "1x[16x16]" yes
want moss "1x[40x52]" no
want untiled "1x[64x64]" yes
# With 1500 MB kept (the app keeps 2000, the cases above): two large tiles from 3160 MB free, 512 px tiles from 2164, below that (an 8 GB phone with an edit in memory) today's tiles.
KEEP=1500 want app2 "2x[64x40]" no
KEEP=1500 want app512 "9x[32x32]" no
KEEP=1500 want app512least "9x[32x32]" no
KEEP=1500 want app8gb "25x[16x16]" yes
for c in other encode preview; do  # untouched, whatever they do today
  o=$(NM_VAE_DECODE_WHOLE=2000 $W/old $c); n=$(NM_VAE_DECODE_WHOLE=2000 $W/new $c); if [ -n "$o" ] && [ "$o" = "$n" ]; then echo "ok, untouched: $n"; else echo "WRONG $c: $o | $n"; BAD=1; fi; done
[ "$(NM_VAE_DECODE_WHOLE=2000 $W/new plain | head -1 | cut -d' ' -f3)" = "$(NM_VAE_DECODE_WHOLE=2000 $W/new untiled | head -1 | cut -d' ' -f3)" ] || { echo "whole is not the untiled decode"; BAD=1; }
NM_VAE_DECODE_WHOLE=2000 timeout 60 $W/new never | grep -q nothing || { echo "a decode that always fails must end as a failure"; BAD=1; }
rm -rf "${W:?}"; exit $BAD

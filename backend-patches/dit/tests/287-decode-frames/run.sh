#!/usr/bin/env bash
# run.sh <engine tree without dit/287> <with it>: the same clip byte for byte, the same words of the decode checks as with NM_DECODE_FRAMES=0
# (the first tree may lack 217 and 250, which changed those words), and the large clip without its 1.2 GB of floats.
# OBJ=<dir>: the two trees as tests/233-encode-failed built them for this machine (<dir>/<tree's name>); built here when missing.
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
for c in plain blend deep tiles8 short trim whole large static flat spoiled fails; do
  E=; [ $c = spoiled ] && E=NM_DECODE_RETRY=2
  env $E $W/old $c > $W/a; a=$?; env $E $W/new $c > $W/b; b=$?; env $E NM_DECODE_FRAMES=0 $W/new $c > $W/o; o=$?
  if [ $a$b$o = 000 ] && [ -s $W/a ] && cmp -s <(sed 's/ peak .*//;q' $W/a) <(sed 's/ peak .*//;q' $W/b) && cmp -s <(sed 's/ peak .*//' $W/o) <(sed 's/ peak .*//' $W/b); then r=same; else r="DIFFERENT ($a $b $o)"; BAD=1; fi
  echo "$c: $r | $(head -1 $W/a) | $(head -1 $W/b | grep -o 'peak.*') with it"; [ "$r" = same ] && sed 1d $W/b || cat $W/a $W/o $W/b
  if [ $c = large ]; then p=$(( $(head -1 $W/a | grep -o '[0-9]*$') - $(head -1 $W/b | grep -o '[0-9]*$') )); echo "large: $p MB less at the peak"; [ $p -ge 1000 ] || { echo "too little"; BAD=1; }; fi
done
grep -q FLAT <($W/new flat) && grep -q 'both passes agree' <($W/new static) && grep -q 'second pass kept' <(NM_DECODE_RETRY=2 $W/new spoiled) || { echo "a check did not speak"; BAD=1; }
rm -rf "${W:?}"; exit $BAD

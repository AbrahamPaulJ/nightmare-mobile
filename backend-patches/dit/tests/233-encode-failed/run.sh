#!/usr/bin/env bash
# run.sh <engine tree>: exit 0 when a failed text encode ends the render and not the process, 1 when not, 3 when the test cannot be built.
# Builds the engine for this machine once for each tree (OBJ=<dir> keeps them): later patches change classes that the test shares with it.
t=$(cd "$1" && pwd); H=$(cd "$(dirname "$0")" && pwd); O=${OBJ:-$(mktemp -d)}/$(basename $t); W=$(mktemp -d); J=${JOBS:-$(nproc)}; mkdir -p $O
if [ ! -f $O/ok ]; then
  cmake -S $t -B $O -DCMAKE_BUILD_TYPE=Debug -DCMAKE_CXX_FLAGS_DEBUG=-O0 -DCMAKE_C_FLAGS_DEBUG=-O1 -DSD_BUILD_EXAMPLES=OFF -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DBUILD_SHARED_LIBS=OFF > $W/c.log 2>&1 || { tail -5 $W/c.log; exit 3; }
  cmake --build $O -j $J --target stable-diffusion > $W/b.log 2>&1 || { grep -m5 "error" $W/b.log || tail -5 $W/b.log; exit 3; }
  touch $O/ok
fi
D="-w -std=c++17 -O0 -DGGML_MAX_NAME=160 -I$t -I$t/src -I$t/include -I$t/ggml/include -I$t/ggml/src -I$t/thirdparty"
L=$(find $O -name '*.a'); BAD=0
for k in image video; do
  g++ $D $([ $k = video ] && echo -DTEST_VIDEO) "$H/t.cpp" -Wl,--allow-multiple-definition -Wl,--start-group $L -Wl,--end-group -lpthread -ldl -o $W/$k 2> $W/$k.log || { grep -m5 "error\|undefined" $W/$k.log; exit 3; }
  for c in anima llm t5 empty; do echo "-- $k, $c"; ( cd $W && ulimit -c 0; ./$k $c 2> err; r=$?; grep -m1 GGML_ASSERT err; exit $r ) || BAD=1; done
done
exit $BAD

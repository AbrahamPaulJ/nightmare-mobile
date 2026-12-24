#!/bin/bash
# run.sh <ggml without dit/231> <ggml with it>: both built on this ARM machine, the same convolutions, the same bytes.
# A third build with one lane wrong on purpose must differ, else the fast copy never ran.
set -e
H=$(cd "$(dirname "$0")" && pwd); B=/tmp/conv231; mkdir -p $B; rm -rf $B/bad.src; cp -r "$2" $B/bad.src
sed -i 's/vst1_lane_f16(d + 8, c, 2)/vst1_lane_f16(d + 8, c, 1)/' $B/bad.src/src/ggml-cpu/ops.cpp; cmp -s "$2/src/ggml-cpu/ops.cpp" $B/bad.src/src/ggml-cpu/ops.cpp && { echo "the fault went nowhere"; exit 3; }
one() {
  mkdir -p $B/$1.top; printf 'cmake_minimum_required(VERSION 3.14)\nproject(h C CXX)\nadd_subdirectory(%s ggml)\n' "$2" > $B/$1.top/CMakeLists.txt  # not a top project: ggml.pc.in is not in this tree
  cmake -S $B/$1.top -B $B/$1 -DCMAKE_C_FLAGS=-DGGML_MAX_NAME=160 -DCMAKE_CXX_FLAGS=-DGGML_MAX_NAME=160 -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF -DGGML_BUILD_TESTS=OFF -DGGML_BUILD_EXAMPLES=OFF -DGGML_OPENMP=OFF -DGGML_NATIVE=OFF -DGGML_CPU_ARM_ARCH=armv8.2-a+fp16+dotprod > /dev/null
  cmake --build $B/$1 -j "$(nproc)" --target ggml ggml-cpu ggml-base | tail -1
  L="$(find $B/$1 -name libggml.a) $(find $B/$1 -name libggml-cpu.a) $(find $B/$1 -name libggml-base.a)"
  g++ -std=c++17 -O1 -w -DGGML_MAX_NAME=160 -march=armv8.2-a+fp16+dotprod -I"$2/include" "$H/t.cpp" $L -lpthread -ldl -o $B/$1/t; $B/$1/t $B/$1.bin; }
one old "$1"; one new "$2"; one bad $B/bad.src; sha256sum $B/*.bin
cmp $B/old.bin $B/new.bin && echo "the same bytes with and without 231"
if cmp -s $B/new.bin $B/bad.bin; then echo "::error::a wrong lane is not seen: the fast copy did not run"; exit 1; fi; echo "a wrong lane is seen"

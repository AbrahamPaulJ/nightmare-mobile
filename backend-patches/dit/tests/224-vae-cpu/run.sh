#!/bin/bash
# run.sh <sd.cpp tree without the patch> <with it> <latent side ...>: the same picture both ways: the difference, the time and the memory. Needs numpy.
set -e
H=$(cd "$(dirname "$0")" && pwd); B=${B:-/tmp/vae224}; mkdir -p $B
A=(); if [ "$(uname -m)" = aarch64 ]; then A=(-DGGML_NATIVE=OFF -DGGML_CPU_ARM_ARCH=armv8.2-a+fp16+dotprod); fi
one() {  # one <name> <tree>: its own ggml, so a ggml patch can be the difference too
  mkdir -p $B/$1.top; printf 'cmake_minimum_required(VERSION 3.14)\nproject(h C CXX)\nadd_subdirectory(%s ggml)\n' "$2/ggml" > $B/$1.top/CMakeLists.txt
  cmake -S $B/$1.top -B $B/$1.g -DCMAKE_C_FLAGS=-DGGML_MAX_NAME=160 -DCMAKE_CXX_FLAGS=-DGGML_MAX_NAME=160 -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF \
    -DGGML_BUILD_TESTS=OFF -DGGML_BUILD_EXAMPLES=OFF -DGGML_OPENMP=OFF -DGGML_LLAMAFILE=OFF "${A[@]}" > /dev/null
  cmake --build $B/$1.g -j "$(nproc)" --target ggml ggml-cpu ggml-base | tail -1
  L="$(find $B/$1.g -name libggml.a) $(find $B/$1.g -name libggml-cpu.a) $(find $B/$1.g -name libggml-base.a) -lpthread -ldl"
  g++ -std=c++17 -O1 -w -DGGML_MAX_NAME=160 -I$2 -I$2/src -I$2/include -I$2/ggml/include -I$2/ggml/src -I$2/thirdparty "$H/t.cpp" \
    $2/src/core/ggml_extend.cpp $2/src/core/ggml_extend_backend.cpp $2/src/core/ggml_graph_cut.cpp $2/src/core/util.cpp $L -no-pie -Wl,--unresolved-symbols=ignore-all -o $B/$1; }
one old "$1"; one new "$2"
T=${THREADS:-$(nproc)}
for s in "${@:3}"; do
  echo "without:"; $B/old $B/old.bin $s $T; echo "with:"; $B/new $B/new.bin $s $T
  python3 -c "
import numpy as np
a,b=(np.fromfile(f'$B/{n}.bin',np.float32) for n in ('old','new'))
r=np.sqrt(((a-b)**2).mean()/(a**2).mean()); print(f'relative difference {r:.1e}, picture rms {a.std():.2f}'); assert a.std()>0 and np.isfinite(a).all() and r<3e-3"
done

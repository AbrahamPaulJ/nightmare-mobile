#!/bin/bash
# run.sh <sd.cpp tree without the patch> <with it> <latent side ...>: the same picture both ways: the difference, the time and the memory. ARM only, needs numpy.
set -e
H=$(cd "$(dirname "$0")" && pwd); B=${B:-/tmp/vae224}; mkdir -p $B
one() {  # one <name> <tree> <ARM arch>: its own ggml, so a ggml patch can be the difference too
  mkdir -p $B/$1.top; printf 'cmake_minimum_required(VERSION 3.14)\nproject(h C CXX)\nadd_subdirectory(%s ggml)\n' "$2/ggml" > $B/$1.top/CMakeLists.txt
  cmake -S $B/$1.top -B $B/$1.g -DCMAKE_C_FLAGS=-DGGML_MAX_NAME=160 -DCMAKE_CXX_FLAGS=-DGGML_MAX_NAME=160 -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF \
    -DGGML_BUILD_TESTS=OFF -DGGML_BUILD_EXAMPLES=OFF -DGGML_OPENMP=OFF -DGGML_LLAMAFILE=OFF -DGGML_NATIVE=OFF -DGGML_CPU_ARM_ARCH=$3 > /dev/null
  cmake --build $B/$1.g -j "$(nproc)" --target ggml ggml-cpu ggml-base | tail -1
  L="$(find $B/$1.g -name libggml.a) $(find $B/$1.g -name libggml-cpu.a) $(find $B/$1.g -name libggml-base.a) -lpthread -ldl"
  g++ -std=c++17 -O1 -w -DGGML_MAX_NAME=160 -I$2 -I$2/src -I$2/include -I$2/ggml/include -I$2/ggml/src -I$2/thirdparty "$H/t.cpp" \
    $2/src/core/ggml_extend.cpp $2/src/core/ggml_extend_backend.cpp $2/src/core/ggml_graph_cut.cpp $2/src/core/util.cpp $L -no-pie -Wl,--unresolved-symbols=ignore-all -o $B/$1; }
F=armv8.2-a+fp16+dotprod
one old "$1" $F; one new "$2" $F
# The reference: the tree without the patch, on a build that adds up in f32. With fp16 (every phone here) both ways round their sums, in another order.
one ref "$1" armv8.2-a+dotprod
T=${THREADS:-$(nproc)}
for s in "${@:3}"; do
  for n in old new ref; do if [ $n = ref ] && [ $s -gt 64 ]; then continue; fi; rm -f $B/$n.bin; echo "$n:"; $B/$n $B/$n.bin $s $T; done
  python3 -c "
import numpy as np, os
r=lambda n: np.fromfile(f'$B/{n}.bin',np.float32)
e=lambda a,b: float(np.sqrt(((a-b)**2).mean()/(b**2).mean()))
a,b=r('old'),r('new'); assert np.isfinite(b).all() and b.std()>0
print(f'with against without: {e(b,a):.1e}'); assert e(b,a)<2e-2
if $s<=64:
    f=r('ref'); print(f'error against f32 sums: without {e(a,f):.1e}, with {e(b,f):.1e}'); assert e(b,f)<=1.1*e(a,f)"
done

#!/bin/bash
# run.sh <sd.cpp tree without the patch> <with it> <case ...>: the same values both ways: the difference, the time and the memory. ARM only, needs numpy.
# A case: <what>:<latent side>:<latent frames>, as t.cpp has it. One frame: the patch's own path. More: it must keep off every frame after the first,
# whose padding is the frame before; a copy that forgets that is built too and must be seen. WEIGHTS=<file> for "real".
set -e
H=$(cd "$(dirname "$0")" && pwd); B=$(mktemp -d)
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
cp -r "$2" $B/bad.src; sed -i 's/cache_x == nullptr && x->ne\[2\] == 1 &&/x->ne[2] == 1 \&\&/' $B/bad.src/src/model/vae/wan_vae.hpp
if cmp -s "$2/src/model/vae/wan_vae.hpp" $B/bad.src/src/model/vae/wan_vae.hpp; then echo "the fault went nowhere"; exit 3; fi
one bad $B/bad.src $F
T=${THREADS:-$(nproc)}
for c in "${@:3}"; do
  IFS=: read -r what side frames <<< "$c"; N="old new"
  if [ $side -le 64 ]; then N="$N ref"; fi
  if [ $frames -gt 1 ]; then N="$N bad"; fi
  O=$(mktemp -d); for n in $N; do echo "$n:"; $B/$n $O/$n.bin $what $side $frames $T $WEIGHTS; done
  python3 "$H/compare.py" $O $what $N
done

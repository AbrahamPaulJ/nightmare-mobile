#!/bin/bash
# run.sh <ggml tree> [cl headers]: dit/325. The attention kernel of an Adreno 660 is built before the first GPU memory is taken: it must have its
# options then. The tree must pass; the same tree with 325 taken out must fail, or the test is blind.
set -uo pipefail
H=$(cd "$(dirname "$0")" && pwd); G=$1; W=$(mktemp -d); CL=${2:-}; P=$H/../../325-opencl-options-early.ggml.patch
[ -n "$CL" ] || { CL=$W/cl; git clone -q --depth 1 --branch v2024.10.24 https://github.com/KhronosGroup/OpenCL-Headers.git "$CL" || exit 3; }
mkdir "$W/t" "$W/gen"; cp -r "$G/include" "$G/src" "$W/t/"; patch -s -R -p1 -d "$W/t" < "$P" || { echo "325 is not in this tree"; exit 3; }
printf '#define GGML_VERSION "t"\n#define GGML_COMMIT "t"\n' > "$W/gen/ggml-version.h"  # cmake writes this one
go() {  # <tree> <name>
  local s=$1/src I="-I$1/include -I$1/src -I$1/src/ggml-opencl -I$CL -I$W/gen"; local f="-O0 -w -DGGML_MAX_NAME=160"
  gcc -c $f $I "$s/ggml.c" -o "$W/$2-1.o" && gcc -c $f $I "$s/ggml-alloc.c" -o "$W/$2-2.o" && gcc -c $f $I "$s/ggml-quants.c" -o "$W/$2-3.o" || return 3
  g++ -std=c++17 $f $I -DGGML_OPENCL_SOA_Q -DGGML_OPENCL_USE_ADRENO_KERNELS -DCL_TARGET_OPENCL_VERSION=300 -DGGML_OPENCL_TARGET_VERSION=300 "$H/t.cpp" "$s/ggml.cpp" "$s/ggml-backend.cpp" "$s/ggml-threading.cpp" \
    "$s/ggml-opencl/ggml-opencl.cpp" "$s/ggml-opencl/cl-program-cache.cpp" "$W/$2-1.o" "$W/$2-2.o" "$W/$2-3.o" -no-pie -Wl,--unresolved-symbols=ignore-all -lpthread -ldl -lm -o "$W/$2" || return 3
  (cd "$s/ggml-opencl/kernels" && "$W/$2" 2> "$W/$2.err"); local r=$?; [ $r -le 1 ] || tail -5 "$W/$2.err"; return $r; }
echo "with 325:"; go "$G" with.x; a=$?; echo "without it, the control:"; go "$W/t" without.x; b=$?; rm -rf "$W"
[ $a = 0 ] && [ $b = 1 ] && { echo "325: right with it, wrong without it"; exit 0; }; echo "325: exit $a with it, $b without it"; exit 1

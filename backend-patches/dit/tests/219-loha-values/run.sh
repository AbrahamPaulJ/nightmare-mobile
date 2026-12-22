#!/bin/bash
# run.sh <patched stable-diffusion.cpp tree>: builds it for the host once, then the test on its lora.hpp, and on three copies broken on purpose, which must fail.
set -e
H=$(cd "$(dirname "$0")" && pwd); S=$1; B=/tmp/loha; mkdir -p $B
cmake -S "$S" -B $B/b -DCMAKE_BUILD_TYPE=Release -DSD_BUILD_EXAMPLES=OFF -DBUILD_SHARED_LIBS=OFF -DGGML_OPENMP=OFF > $B/cmake.txt || { tail -20 $B/cmake.txt; exit 3; }
cmake --build $B/b -j "$(nproc)" > $B/build.txt 2>&1 || { grep -m5 -A5 "error" $B/build.txt; exit 3; }
try() {  # try <name> [sed expression]
  mkdir -p $B/$1/model/adapter; tr -d '\r' < "$S/src/model/adapter/lora.hpp" > $B/$1/model/adapter/lora.hpp
  if [ -n "$2" ]; then sed -i -E "$2" $B/$1/model/adapter/lora.hpp; cmp -s <(tr -d '\r' < "$S/src/model/adapter/lora.hpp") $B/$1/model/adapter/lora.hpp && { echo "$1 changed nothing"; exit 3; }; fi
  LIBS=$(find $B/b -name '*.a')
  g++ -std=c++17 -O1 -w -DGGML_MAX_NAME=160 -I$B/$1 -I"$S/src" -I"$S" -I"$S/include" -I"$S/ggml/include" -I"$S/ggml/src" -I"$S/thirdparty" "$H/t.cpp" -Wl,--start-group $LIBS -Wl,--end-group -lpthread -ldl -o $B/$1/t || exit 3
  $B/$1/t; }
echo "=== as it is"; try real
bad=0
for m in "no_scale|s@^( +curr_updown +=) ggml_ext_scale\(ctx, curr_updown, scale_value, true\);@\1 curr_updown;@" \
         "one_factor|s@ggml_mul_inplace\(ctx, updown_1, updown_2\)@updown_1@" \
         "not_added|s@weight = ggml_add\(ctx, weight, diff\);@@"; do
  echo "=== broken: ${m%%|*}"; if try "${m%%|*}" "${m#*|}"; then echo "::error::the test does not see ${m%%|*}"; bad=1; fi
done
exit $bad

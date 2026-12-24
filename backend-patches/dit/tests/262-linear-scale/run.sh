#!/bin/bash
# dit/262 without any model file: t.cpp's three linears with the scale in the product against the separate ops, off by default, and a
# broken copy (the bias forgotten) that must be caught. usage: run.sh <the tree 240's small.sh built with KEEP>
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); cd "$1"
trap 'echo "FAIL: line $LINENO, exit $?"' ERR
# the CPU computes the scaled form too: x s w / s is x w, so it may leave s out; and offers the plain form
sed -i 's/ && ggml_get_op_params_f32(dst, 6) == 0.0f);  \/\/ nor the scaled form/);/' ggml/src/ggml-cpu/binary-ops.cpp
sed -i 's/ggml_get_op_params_i32(op, 0) == 0 \&\& (a == GGML_MUL_MAT_EX_SWIGLU/ggml_get_op_params_i32(op, 0) == 0 \&\& (a == GGML_MUL_MAT_EX_NONE || a == GGML_MUL_MAT_EX_SWIGLU/' ggml/src/ggml-cpu/ggml-cpu.cpp
grep -q 'GGML_MUL_MAT_EX_NONE || a ==' ggml/src/ggml-cpu/ggml-cpu.cpp; ! grep -q 'nor the scaled form' ggml/src/ggml-cpu/binary-ops.cpp
cmake --build bc -j "${JOBS:-4}" > build262.txt || { tail -30 build262.txt; exit 1; }
libs=$(find bc -name '*.a' | sort | tr '\n' ' '); h=model/common/ggml_block.hpp
mkdir -p p262/model/common; sed 's/return linear_bias != nullptr ? ggml_add_inplace(ctx->ggml_ctx, out, linear_bias) : out;/return out;/' src/$h > p262/$h
! cmp -s p262/$h src/$h
link() { g++ -std=c++17 -O1 -g -w -DGGML_MAX_NAME=160 -I"$1" -Isrc -Isrc/core -Iinclude -Iggml/include -Ithirdparty "$here/t.cpp" -o "$2" -Wl,--start-group $libs -Wl,--end-group -fopenmp -lpthread -ldl; }
link src t262; link p262 b262
a=$(./t262 a.bin | tail -1); b=$(NM_LINEAR_SCALE_IN_OP=1 ./t262 b.bin | tail -1); c=$(NM_LINEAR_SCALE_IN_OP=1 ./b262 c.bin | tail -1)
[ "$(NM_LINEAR_SCALE_IN_OP=1 ./t262 d.bin no | tail -1)" = "$a" ]  # a linear that was not asked keeps its own scaling
echo "off: $a"; echo "on: $b"; echo "no bias: $c"
[ "$a" = "scale 4 ex 0 mul_mat 3 add 1" ]; [ "$b" = "scale 0 ex 2 mul_mat 1 add 1" ]
python3 - <<'P'
import array, sys
r = lambda n: array.array("f", open(n, "rb").read())
s = r("a.bin"); e = lambda n: (sum((x - y)**2 for x, y in zip(r(n), s)) / sum(y*y for y in s))**.5
print("relative error: in the op %.1e, without the bias %.1e" % (e("b.bin"), e("c.bin")))
ok = e("b.bin") < 1e-5 and e("c.bin") > 1e-3
print("PASS" if ok else "FAIL"); sys.exit(not ok)
P

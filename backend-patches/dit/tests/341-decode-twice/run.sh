#!/bin/bash
# run.sh <stable-diffusion.cpp tree>: dit/341 and 345 (a cancel between the decodes), a picture decoded twice with a third decode as the judge. The engine's own block, with a decoder that is a script;
# then four broken copies, which must fail.
set -e
H=$(cd "$(dirname "$0")" && pwd); B=$(mktemp -d); E=$1/src/pipeline/diffusion_engine.cpp
mkdir -p $B/pipeline
tr -d '\r' < "$1/src/pipeline/decode_check.hpp" > $B/pipeline/decode_check.hpp
tr -d '\r' < "$E" | awk '/^sd::Tensor<float> StableDiffusionGGML::decode_first_stage/ {f=1} f && /const char\* const twice_env/ {p=1} p; p && /^    }$/ {exit}' > $B/block.inc
grep -q 'vote.judge' $B/block.inc || { echo "the block was not found"; exit 3; }
make() { ${CXX:-g++} -std=c++17 -O2 -I$1 "$H/t.cpp" -o $1/t || exit 3; }
make $B; $B/t
broken() {  # name, file, sed: the copy must differ and the test must fail
  rm -rf $B/x; mkdir -p $B/x/pipeline; cp $B/block.inc $B/x/; cp $B/pipeline/decode_check.hpp $B/x/pipeline/
  sed -i "$3" $B/x/$2; cmp -s $B/x/$2 $B/$2 && { echo "broken copy '$1': nothing changed"; exit 3; }
  make $B/x; if $B/x/t > $B/x/out 2>&1; then echo "FAIL: the broken copy '$1' passed"; exit 1; fi; echo "broken copy '$1' is caught"
}
broken "the second decode is always taken" pipeline/decode_check.hpp 's/if (same(a, c, i)) {/if (false) {/; s/} else if (same(b, c, i)) {/} else if (true) {/'
broken "only the first plane is compared" pipeline/decode_check.hpp 's/for (int64_t p = 0; p < P; ++p) {/for (int64_t p = 0; p < 1; ++p) {/'
broken "nobody asks whether the picture is still wanted" block.inc 's/pretty_progress(0, 0, 0.f);//'
broken "on when it was not asked for" block.inc 's/atoi(twice_env) : 0/atoi(twice_env) : 2/'

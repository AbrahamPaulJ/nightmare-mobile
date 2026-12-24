#!/bin/bash
# dit/260 without any model file: the runner's steps with the kept prefix against whole steps (t.cpp), then four broken copies that
# must fail. usage: run.sh <the tree 240's small.sh built with KEEP: the CPU there computes the fused ops>
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); cd "$1"
trap 'echo "FAIL: line $LINENO, exit $?"' ERR
libs=$(find bc -name '*.a' | sort | tr '\n' ' '); h=model/diffusion/qwen_image_2_1.hpp
link() { g++ -std=c++17 -O1 -g -w -DGGML_MAX_NAME=160 -I"$1" -Isrc -Isrc/core -Iinclude -Iggml/include -Ithirdparty "$here/t.cpp" -o "$2" -Wl,--start-group $libs -Wl,--end-group -fopenmp -lpthread -ldl; }
broken() {  # <name> <sed>: a copy with one line wrong
  mkdir -p "p260$1/model/diffusion"; sed "$2" src/$h > "p260$1/$h"
  if cmp -s "p260$1/$h" src/$h; then echo "FAIL: the control $1 changed nothing"; exit 1; fi
  link "p260$1" "p260_$1"; }
link src p260_good & a=$!
broken time 's/zero.data()\[0\] = 0.f;/zero.data()[0] = 900.f;/' & b=$!
broken refs 's/^\( *\)tensor(ref);/\1(void)ref;/' & c=$!
broken rope 's/pe_data.data() + layout.prefix_length \* 2 \* config.head_dim/pe_data.data()/' & d=$!
wait $a; wait $b; wait $c; wait $d
broken cuts '/mark_graph_cut(taken/d'
echo "=== as it is"; ./p260_good
for n in time refs rope cuts; do
  w='all blocks kept'; [ $n != cuts ] || w='the prefix pass can run block by block'
  echo "=== control: $n"; if ./p260_$n > c.txt 2>&1; then cat c.txt; echo "FAIL: the control passed, the test is blind"; exit 1; fi
  grep -q "^FAIL: $w" c.txt || { cat c.txt; echo "FAIL: the control failed elsewhere"; exit 1; }; grep '^FAIL' c.txt | head -1
done
echo PASS

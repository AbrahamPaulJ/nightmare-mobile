#!/bin/bash
# run.sh <engine tree> <ggml libraries...>: 0 = right, 1 = wrong, 3 = could not be built
H=$(cd "$(dirname "$0")" && pwd); t=$1; shift; O=$(mktemp -d)
g++ -std=c++17 -O1 -w -fpermissive -DGGML_MAX_NAME=160 -I$t -I$t/src -I$t/include -I$t/ggml/include -I$t/ggml/src -I$t/thirdparty "$H/t.cpp" \
  $t/src/core/ggml_graph_cut.cpp $t/src/core/util.cpp "$@" -no-pie -Wl,--unresolved-symbols=ignore-all -o $O/t || exit 3
$O/t

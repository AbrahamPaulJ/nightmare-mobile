#!/usr/bin/env bash
# run.sh <engine tree> <ggml's libraries, link flags>: exit 0 when a noted shape is honoured, 1 when not, 3 when the test cannot be built
t=$(cd "$1" && pwd); shift; H=$(cd "$(dirname "$0")" && pwd); W=$(mktemp -d)
g++ -std=c++17 -O1 -w -DGGML_MAX_NAME=160 -I$t -I$t/src -I$t/include -I$t/ggml/include -I$t/ggml/src -I$t/thirdparty "$H/t.cpp" $t/src/model_io/gguf_io.cpp \
  $t/src/core/util.cpp "$@" -no-pie -Wl,--unresolved-symbols=ignore-all -o $W/t || exit 3
cd $W && ./t t.gguf

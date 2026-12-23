#!/usr/bin/env bash
# run.sh <engine tree>: exit 0 when the tree's own model loader knows H3 Image and H3 video, 1 when not, 3 when it cannot be built.
t=$1; H=$(cd "$(dirname "$0")" && pwd); O=$(mktemp -d); mkdir $O/inc
printf '#define GGML_VERSION "t"\n#define GGML_COMMIT "t"\n' > $O/inc/ggml-version.h
I="-w -O0 -DGGML_MAX_NAME=160 -I$O/inc -I$t -I$t/src -I$t/include -I$t/ggml/include -I$t/ggml/src -I$t/thirdparty"
for f in ggml.c ggml-quants.c ggml-alloc.c; do gcc $I -D_GNU_SOURCE -c $t/ggml/src/$f -o $O/$f.o || exit 3; done
for f in $t/ggml/src/gguf.cpp $t/ggml/src/ggml-backend.cpp $t/ggml/src/ggml-threading.cpp $t/src/model_loader.cpp $t/src/model_loader_files.cpp $t/src/core/util.cpp \
  $t/src/name_conversion.cpp $t/src/model_io/*.cpp "$H/t.cpp"; do g++ -std=c++17 $I -c "$f" -o $O/$(basename $f).o || exit 3; done
g++ $O/*.o -no-pie -Wl,--unresolved-symbols=ignore-all -lpthread -o $O/t 2>/dev/null || exit 3
$O/t $O

#!/bin/bash
# bash run.sh <ggml with the series, 331 in it>: without the switch every choice is the one before 331, with it the DiTs' products choose as meant
set -euo pipefail
G=$1 D=$(cd "$(dirname "$0")" && pwd) O=$(mktemp -d)
mkdir "$O/old"; cp -r "$G/src" "$G/include" "$O/old/"
(cd "$O/old" && git init -q . && git apply -R --include='src/ggml-hexagon/htp/matmul-ops.h' "$D/../../331-hexagon-int8-chunks-by-cost.ggml.patch")
! grep -q htp_mm_w8a8_choice "$O/old/src/ggml-hexagon/htp/matmul-ops.h"
build() { gcc -w -O1 -D__fp16=short -I "$1/src/ggml-hexagon/htp" -I "$1/src/ggml-hexagon" -I "$1/include" "$D/$2.c" -o "$O/$3"; }
build "$O/old" same a; build "$G" same b; build "$G" choice c
"$O/a" > "$O/a.txt"; "$O/b" > "$O/b.txt"; [ "$(wc -l < "$O/a.txt")" -gt 100000 ]
cmp "$O/a.txt" "$O/b.txt"; echo "without the switch: $(wc -l < "$O/b.txt") choices, all as before"
"$O/c"

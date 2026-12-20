#!/bin/bash
# bash tests/run.sh <notation.h before the patch> <yue2.cpp/src with it>
set -euo pipefail
D=$(cd "$(dirname "$0")" && pwd) O=$(mktemp -d); mkdir "$O/old"; cp "$1" "$O/old/notation.h"
g++ -std=c++17 -O1 -w -I"$O/old" "$D/notation-repair.cpp" -o "$O/a"
g++ -std=c++17 -O1 -w -fsanitize=address,undefined -fno-sanitize-recover=all -I"$2" "$D/notation-repair.cpp" -o "$O/b"
"$O/a" clean > "$O/a.txt"; "$O/b" clean > "$O/b.txt" 2> "$O/b.err"
echo "clean songs: $(grep -cE '^[0-9]+ 1 ' "$O/a.txt") with a score, $(grep -cE '^[0-9]+ 0 ' "$O/a.txt") without, before the patch"
cmp "$O/a.txt" "$O/b.txt" && echo "the same scores after it"
"$O/b" slips 2> "$O/s.err" || { tail -5 "$O/s.err"; exit 1; }
grep -m3 Repaired "$O/s.err"
# the control: without the patch the first slip must fail
"$O/a" slips > "$O/c.txt" 2>/dev/null && { echo "the control passed: the test is blind"; exit 1; } || grep -m2 'non-consecutive' "$O/c.txt"

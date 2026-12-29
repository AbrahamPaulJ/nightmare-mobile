#!/bin/bash
# bash run.sh <conv2d-w8a8.c>: the edge it sends to the old formula is read from the source itself. About 5 s on 4 cores.
set -euo pipefail
D=$(cd "$(dirname "$0")" && pwd) O=$(mktemp -d); trap 'rm -rf "$O"' EXIT
N=$(sed -n 's/^#define CV_I8_NEAR \([0-9]*u\)$/\1/p' "$1"); [ -n "$N" ] || { echo "no CV_I8_NEAR in $1"; exit 1; }
gcc -O2 -fopenmp -DCV_I8_NEAR=$N "$D/t.c" -o "$O/t" -lm; gcc -O2 -fopenmp -DCONTROL "$D/t.c" -o "$O/c" -lm
"$O/t"; if "$O/c"; then echo "the control was not caught"; exit 1; fi
echo "ok: every pair, and the control is caught"

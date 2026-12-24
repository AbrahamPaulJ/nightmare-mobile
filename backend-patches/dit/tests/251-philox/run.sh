#!/bin/bash
# run.sh <sd.cpp tree without 251> <tree with it>: the same bytes for 8 seeds and 5 calls each, and at least 3 times as fast.
set -e
H=$(cd "$(dirname "$0")" && pwd); B=$(mktemp -d)
for t in old new; do R=$1; [ $t = new ] && R=$2; ${CXX:-g++} -std=c++17 -O3 -Wall -I"$R/src" "$H/t.cpp" -o $B/$t; $B/$t $B/$t.bin > $B/$t.ns; done
echo "ns a number: $(cat $B/old.ns) without 251, $(cat $B/new.ns) with it; $(stat -c %s $B/new.bin) bytes compared"
cmp $B/old.bin $B/new.bin || { echo "another noise: every seed would draw another picture"; exit 1; }
[ $(cat $B/old.ns) -ge $(( 3 * $(cat $B/new.ns) )) ] || { echo "not faster"; exit 1; }

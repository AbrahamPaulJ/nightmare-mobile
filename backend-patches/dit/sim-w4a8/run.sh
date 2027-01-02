#!/bin/bash
# HEXAGON_SDK=<sdk root> bash run.sh <v73|v75|v79|v81> [limits]: the phone probe's kernel must be right, its broken copies wrong
set -uo pipefail
T=$(ls -d "$HEXAGON_SDK"/tools/HEXAGON_Tools/*/Tools/bin | sort -V | tail -1) D=$(cd "$(dirname "$0")" && pwd) O=$(mktemp -d) A=$1; cd "$O"
sed -n '/^+++ b.*w4a8-probe.h/,$p' "$D/../spike-w4a8.ggml.patch" | sed 1,2d | cut -c2- > w4a8-probe.h
go() { "$T/hexagon-clang" -m$A -mhvx -mhvx-length=128B -mhmx -O2 -w -I. "${@:3}" "$D/$2" -o $1 -lhexagon && timeout 420 "$T/hexagon-sim" -m$A --quiet $1 2>&1 | grep -E '^one|^limit|calib|CALIB|^layout|xception|CRASH|fast memory' | head -40; }
go good one.c | tee good.txt; cp w4a8-probe.h w; sed -i 's/<< (f ? 4 : 0)/<< (f ? 3 : 0)/' w4a8-probe.h; go low one.c | tail -1 | tee low.txt; cp w w4a8-probe.h; sed -i 's/Q6_Vub_vlsr_VubR(x, 4)/Q6_Vub_vlsr_VubR(x, 3)/' w4a8-probe.h; go wide one.c | tail -1 | tee wide.txt
[ "${2:-}" = limits ] && go probe probe.c
grep -q 'one: PASS' good.txt && grep -q 'one: FAIL' low.txt && grep -q 'one: FAIL' wide.txt && echo "$A: the kernel is right, both broken copies are caught" || { echo "$A: NOT PROVEN"; exit 1; }

#!/bin/bash
# HEXAGON_SDK=<sdk root> bash run.sh <v73|v75|v79|v81>
set -uo pipefail
T=$(ls -d "$HEXAGON_SDK"/tools/HEXAGON_Tools/*/Tools/bin | sort -V | tail -1) D=$(cd "$(dirname "$0")" && pwd) O=$(mktemp -d) A=$1; cd "$O"
n=0; while IFS= read -r f; do n=$((n+1)); echo "void f(int a,int b,int c,int d){__asm__ volatile(\"$f\"::\"r\"(a),\"r\"(b),\"r\"(c),\"r\"(d));}" > f.c; "$T/hexagon-clang" -m$A -mhmx -mhvx -c f.c -o f.o 2>/dev/null && echo "$A knows:  $f" || echo "$A does not know:  $f"; done <<'F'
{activation.ub=mxmem(%0,%1):deep:cm; weight.n=mxmem(%2,%3):2x}
{activation.ub=mxmem(%0,%1):deep:cm; weight.n=mxmem(%2,%3):2x:deep}
{activation.ub=mxmem(%0,%1):deep:cm; weight.n=mxmem(%2,%3):deep}
{activation.ub=mxmem(%0,%1):deep:cm; weight.n=mxmem(%2,%3)}
cvt.ub=acc(%0):sc0
cvt.ub=acc(%0):sc1
cvt.uh=acc(%0):2x1
F
"$T/hexagon-clang" -m$A -mhvx -mhvx-length=128B -mhmx -O2 -w "$D/probe.c" -o probe -lhexagon || exit 1
timeout 420 "$T/hexagon-sim" -m$A --quiet probe 2>&1 | grep -vE '^$|^Done|T[0-9]: Insns|Total: Insns' | head -60
"$T/hexagon-clang" -m$A -mhvx -mhvx-length=128B -mhmx -O2 -w -DSPEED "$D/probe.c" -o speed -lhexagon; echo "--- with timing"; timeout 420 "$T/hexagon-sim" -m$A --timing --quiet speed 2>&1 | grep -E 'cycles|xception|CRASH|end' | head

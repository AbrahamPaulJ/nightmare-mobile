#!/bin/bash
# HEXAGON_SDK=<sdk root> HX=<HexAnima with backend-patches/hexanima applied> [ARCH=v69] [PART=1/4] bash run.sh [CASE...]
# One simulator process a case, side by side. Every case must be ok and every control (a parameter of patch 006 off or wrong) WRONG.
set -euo pipefail
export D=$(cd "$(dirname "$0")" && pwd) O=$(mktemp -d) ARCH=${ARCH:-v69} HX
export T=$(ls -d "$HEXAGON_SDK"/tools/HEXAGON_Tools/*/Tools/bin | sort -V | tail -1)
CASES=${*:-norm norm3 self cross ffn block i2v i2vnorm self5b cross5b ffn5b i2v!split i2vnorm!split norm!rms norm3!rms self!heads self!mask cross!heads ffn!bias block!mask}
[ "$(tr ' ' '\n' <<< "$CASES" | sort -u | wc -l)" = "$(wc -w <<< "$CASES")" ] || { echo "a case is listed twice"; exit 1; }
PART=${PART:-1/1}; CASES=$(tr ' ' '\n' <<< "$CASES" | awk -v i="${PART%/*}" -v m="${PART#*/}" 'NR % m == i % m')   # CI runs the parts side by side
M=$HX/flux3/hexagon/mega
# As the skel is built (build_in_image.sh): everything at v69, on v73+ only the HMX drain at v73.
for f in blk.c gemm2.c kern.c hmx8.S hmxacc.S hmxv73.c "$D/sim_main.c"; do
  case $f in /*) ;; *) f=$M/$f;; esac
  a=v69; [ "$ARCH" = v69 ] || case $f in */hmxacc.S|*/hmxv73.c) a=v73;; esac
  "$T/hexagon-clang" -G0 -m$a -mhvx -mhvx-length=128B -mhmx -O2 -w -DSIM_NOFD -DWANSIM_MB=192 -I"$D/stub" -I"$M" -c "$f" -o "$O/$(basename "$f").o"
done
"$T/hexagon-clang" -G0 -m$ARCH -mhvx -mhvx-length=128B -mhmx "$O"/*.o -o "$O/wansim" -lhexagon
one() {
  local W=$O/$1; mkdir -p "$W"; local t=$SECONDS
  python3 "$D/mkcase.py" make "$1" "$W" "$HX"
  (cd "$W" && timeout 420 "$T/hexagon-sim" -m$ARCH --quiet "$O/wansim" > sim.log 2>&1 || echo "simulator exit $?" >> sim.log) || true
  local r=0; python3 "$D/mkcase.py" check "$1" "$W" > "$W/res" || r=$?
  echo "$(cat "$W/res") ($((SECONDS - t)) s)"; [ $r != 2 ] || tail -24 "$W/sim.log" | cut -c1-200
  rm -f "$W"/*.bin
}
export -f one
printf '%s\n' $CASES | xargs -P "$(nproc)" -I{} bash -c 'one "$1"' _ {} | tee "$O/all.txt"
X=$(printf '%s\n' $CASES | grep -vc '!' || true) K=$(printf '%s\n' $CASES | grep -c '!' || true)
P=$(grep -v '!' "$O/all.txt" | grep -c ' ok (' || true) C=$(grep '!' "$O/all.txt" | grep -c ' WRONG (' || true)
echo "wan-sim $ARCH part $PART: $P of $X cases ok, $C of $K controls caught"
[ "$P" = "$X" ] && [ "$C" = "$K" ]

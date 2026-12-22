#!/bin/bash
# Builds HexAnima's v69 route from source INSIDE ghcr.io/snapdragon-toolchain/arm64-android:<tag> (Hexagon SDK + NDK).
# Mounts: /hx = the HexAnima checkout (pinned commit, our backend-patches/hexanima applied), /work = nightmare-mobile,
# /out = where the files land. Called by .github/workflows/hexanima-v69.yml; docs/HEXANIMA-V69.md §3 is the design.
#
# Output layout (the release asset's layout, read by app/.../HexAnima.kt):
#   bin/lib{animad,megarun,animaconv,mossrun,lorafold,mossconv}.so   arm64 PIE executables (HexAnima's names), run through
#   /system/bin/linker64 because Android forbids exec() from app data (animad: ANIMAD_LINKER, backend-patches/hexanima/002)
#   dsp/anima/libmega_skel.so      Anima kernels, v69          dsp/anima73/libmega_skel.so  same, v73+ HMX drain (S25 tests)
#   dsp/moss/libmega_skel.so       MOSS kernels, v69           dsp/moss73/libmega_skel.so   same, v73+ drain (if the tree has it)
set -euo pipefail
S=$(ls -d /opt/hexagon/[0-9]* | sort -V | tail -1)
T=$(ls -d "$S"/tools/HEXAGON_Tools/*/Tools | sort -V | tail -1)
NDKR=$(ls -d /opt/android-ndk-r* | sort -V | tail -1)
A=$NDKR/toolchains/llvm/prebuilt/linux-x86_64/bin
QHL=/work/engines/hexanima/qhl_stub
NM="$NDKR/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-nm"   # reads Hexagon ELF symbol tables too
OUT=/out; TMP=/tmp/hxb
mkdir -p "$OUT/bin" "$TMP"
echo "SDK $S"; echo "Hexagon tools $T"; echo "NDK $NDKR"
"$T/bin/hexagon-clang" --version | head -1
"$A/clang" --version | head -1

# One skel: $1 = tree (hexagon/mega or moss/hexagon/mega), $2 = output dir, $3 = v69 | hyb73.
# hyb73 = HexAnima's build_hyb.sh: everything at -mv69 (the v79 compiler changes the qfloat code and breaks softmax),
# only the HMX drain (hmxacc.S, hmxv73.c) at -mv73.
skel() {
  local D=/hx/$1 O=$OUT/$2 MODE=$3 B=$TMP/$2
  rm -rf "$B"; mkdir -p "$B" "$O"
  "$S/ipc/fastrpc/qaic/bin/qaic" -mdll -I"$S/incs/stddef" -I"$S/incs" -I"$S/ipc/fastrpc/incs" "$D/mega.idl" -o "$B"
  local INC="-I$S/incs -I$S/incs/stddef -I$S/ipc/fastrpc/incs -I$S/rtos/qurt/computev69/include/qurt -I$S/rtos/qurt/computev69/include/posix -I$B -I$QHL -I$S/libs/qhl_hvx/inc/internal -I$S/utils/examples"
  local f a srcs="mega_imp.c gemm.c stream.c copybw.c powermax.c kern.c ktest.c pool.c gemm2.c gtest.c blk.c hmx8.S hmxacc.S"
  [ -f "$D/hmxv73.c" ] && srcs="$srcs hmxv73.c"
  for f in $srcs "$B/mega_skel.c" "$QHL/qhblas_stub.c"; do
    case $f in /*) ;; *) f=$D/$f;; esac
    a=69; if [ "$MODE" = hyb73 ]; then case $(basename "$f") in hmxacc.S|hmxv73.c) a=73;; esac; fi
    "$T/bin/hexagon-clang" -G0 -mv$a -mhvx -mhvx-length=128B -mhmx -O2 -fPIC -DUSE_OS_QURT -D_HAS_EXCEPTIONS=0 -w $INC \
      -c "$f" -o "$B/$(basename "$f").o"
  done
  "$T/bin/hexagon-clang" -G0 -mv69 -shared -fPIC -Wl,-Bsymbolic -Wl,--build-id=none -nodefaultlibs -o "$O/libmega_skel.so" "$B"/*.o \
    -Wl,--start-group "$T/target/hexagon/lib/v69/G0/pic/libgcc.a" -Wl,--end-group
  ls -la "$O/libmega_skel.so"
  # Reproducibility probe: which inputs of the skel move between runs (the executables do not).
  sha256sum "$B/mega_skel.c" "$B/mega.h" "$B"/*.o | sed "s|$B/||" | cut -c1-16,65- | tr '\n' ' '; echo
  "$NM" "$O/libmega_skel.so" | grep -E ' (hmx_bias_setup|hmx_store|hmx_store_cvt)$' | tr '\n' ' ' || true; echo
  echo "undefined in $2: $("$NM" -u "$O/libmega_skel.so" | tr -s ' ' | tr '\n' ' ')"
}
skel hexagon/mega dsp/anima v69
skel hexagon/mega dsp/anima73 hyb73
skel moss/hexagon/mega dsp/moss v69
# The MOSS tree has a v73 drain only once backend-patches/hexanima carries it (docs/HEXANIMA-V69.md §8 Q10).
if grep -q "__HEXAGON_ARCH__ >= 73\|__HEXAGON_ARCH__ < 73" /hx/moss/hexagon/mega/hmxacc.S; then skel moss/hexagon/mega dsp/moss73 hyb73; fi

# Wan 2.2 (in work, backend-patches/hexanima/006): the flux3 kernels, kept out of the asset (/out/wan-dev is its own artifact).
if grep -q M_KVALID /hx/flux3/hexagon/mega/blk_meta.h; then
  skel flux3/hexagon/mega wan-dev/dsp/wan v69
  skel flux3/hexagon/mega wan-dev/dsp/wan73 hyb73
fi

# ---- arm64 executables ------------------------------------------------------------------------------------------
CXX="$A/aarch64-linux-android31-clang++ -std=c++17 -O3 -march=armv8.2-a+fp16+dotprod -static-libstdc++"
CC="$A/aarch64-linux-android31-clang -O2 -w"
FINC="-I$S/incs -I$S/incs/stddef -I$S/ipc/fastrpc/incs -I$S/ipc/fastrpc/rpcmem/inc"
# The FastRPC host stubs (mega_stub.c, from qaic above): Anima's and MOSS's IDL differ (MOSS adds dump).
$CC $FINC -I"$TMP/dsp/anima" -c "$TMP/dsp/anima/mega_stub.c" -o "$TMP/anima_stub.o"
$CC $FINC -I"$TMP/dsp/moss" -c "$TMP/dsp/moss/mega_stub.c" -o "$TMP/moss_stub.o"
$CXX -w $FINC -I"$TMP/dsp/anima" -I/hx/hexagon/mega -c /hx/hexagon/mega/megarun.cpp -o "$TMP/megarun.o"
$CXX -w $FINC -I"$TMP/dsp/moss" -I/hx/moss/hexagon/mega -c /hx/moss/mossrun/mossrun.cpp -o "$TMP/mossrun.o"

# libcdsprpc.so is a phone library HexAnima links against a copy "pulled from the phone". The SDK's copy lacks
# rpcmem_init (CI run 49067753067), so: a link stub made of exactly the symbols the runners import, resolved at run
# time from /vendor/lib64 as their app does. The stub never ships: only DT_NEEDED libcdsprpc.so is in the executables.
SYS=$TMP/syslib; mkdir -p "$SYS"
"$A/llvm-nm" -u --format=just-symbols "$TMP"/anima_stub.o "$TMP"/moss_stub.o "$TMP"/megarun.o "$TMP"/mossrun.o \
  | grep -E '^(remote_|rpcmem_|fastrpc_|dspqueue_)' | sort -u > "$TMP/rpc_syms.txt"
echo "libcdsprpc.so link stub with $(wc -l < "$TMP/rpc_syms.txt") symbols:"; cat "$TMP/rpc_syms.txt"
sed 's/.*/void &(void) {}/' "$TMP/rpc_syms.txt" > "$TMP/cdsprpc_stub.c"
$CC -shared -fPIC -Wl,-soname,libcdsprpc.so "$TMP/cdsprpc_stub.c" -o "$SYS/libcdsprpc.so"

$CXX "$TMP/megarun.o" "$TMP/anima_stub.o" -L"$SYS" -lcdsprpc -llog -o "$OUT/bin/libmegarun.so"
$CXX "$TMP/mossrun.o" "$TMP/moss_stub.o" -L"$SYS" -lcdsprpc -llog -o "$OUT/bin/libmossrun.so"
$CXX -I/hx/hexagon/mega /hx/phone/animad.cpp -llog -o "$OUT/bin/libanimad.so"
$CXX -pthread /hx/phone/animaconv.cpp -o "$OUT/bin/libanimaconv.so"
$CXX -ffast-math /hx/moss/mossrun/lorafold.cpp -o "$OUT/bin/liblorafold.so"
if [ -f /work/engines/hexanima/mossconv.cpp ]; then $CXX -pthread /work/engines/hexanima/mossconv.cpp -o "$OUT/bin/libmossconv.so"; fi

# Stripped: the symbols are not needed on the phone, and a stripped file is the same bytes from run to run.
# The skels stay as HexAnima builds them (the DSP loader resolves their symbols).
for f in "$OUT"/bin/*; do "$A/llvm-strip" --strip-all "$f"; done

echo "---- what each executable needs (must be only libcdsprpc, liblog, libc, libm, libdl)"
for f in "$OUT"/bin/*; do echo "$(basename "$f"): $("$A/llvm-readelf" -d "$f" | grep NEEDED | sed 's/.*\[\(.*\)\]/\1/' | tr '\n' ' ')"; done
bad=$(for f in "$OUT"/bin/*; do "$A/llvm-readelf" -d "$f" | grep NEEDED | grep -vE '\[(libcdsprpc|liblog|libc|libm|libdl)\.so\]' || true; done)
if [ -n "$bad" ]; then echo "unexpected NEEDED: $bad"; exit 1; fi
cd "$OUT" && find . -type f | sort | xargs sha256sum

# Wan (in work): the runner, linked like mossrun, and its converter; beside the wan-dev skels, not in the asset.
if [ -d "$OUT/wan-dev" ] && [ -f /work/engines/hexanima/wanrun.cpp ]; then
  WB=$TMP/wan-dev/dsp/wan
  $CC $FINC -I"$WB" -c "$WB/mega_stub.c" -o "$TMP/wan_stub.o"
  $CXX -w $FINC -I"$WB" -I/hx/flux3/hexagon/mega -I/hx/flux3/runner -c /work/engines/hexanima/wanrun.cpp -o "$TMP/wanrun.o"
  mkdir -p "$TMP/wansys"
  "$A/llvm-nm" -u --format=just-symbols "$TMP/wan_stub.o" "$TMP/wanrun.o" | grep -E '^(remote_|rpcmem_|fastrpc_|dspqueue_)' | sort -u | sed 's/.*/void &(void) {}/' > "$TMP/wan_rpc.c"
  $CC -shared -fPIC -Wl,-soname,libcdsprpc.so "$TMP/wan_rpc.c" -o "$TMP/wansys/libcdsprpc.so"
  $CXX "$TMP/wanrun.o" "$TMP/wan_stub.o" -L"$TMP/wansys" -lcdsprpc -llog -o "$OUT/wan-dev/wanrun"
  $CXX /work/engines/hexanima/wanconv.cpp -o "$OUT/wan-dev/wanconv"
  ls -la "$OUT/wan-dev"
fi

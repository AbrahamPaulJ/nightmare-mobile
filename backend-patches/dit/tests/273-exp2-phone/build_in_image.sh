#!/bin/bash
# in ghcr.io/snapdragon-toolchain/arm64-android:v0.7. /src = ggml, before/ and after/ dit/273; /t = this folder; /out
set -euo pipefail
S=$(ls -d /opt/hexagon/[0-9]* | sort -V | tail -1); T=$(ls -d "$S"/tools/HEXAGON_Tools/*/Tools | sort -V | tail -1); A=$(ls -d /opt/android-ndk-r* | sort -V | tail -1)/toolchains/llvm/prebuilt/linux-x86_64/bin
mkdir -p /tmp/i; "$S/ipc/fastrpc/qaic/bin/qaic" -mdll -I"$S/incs/stddef" -I"$S/incs" -I"$S/ipc/fastrpc/incs" /t/exp2t.idl -o /tmp/i
for a in v79 v75; do
  F="-mcpu=hexagon$a -m$a -mhvx=$a -mhvx-length=128B -mhmx -G0 -O2 -fvectorize -fpic -DNDEBUG -w -I$S/incs -I$S/incs/stddef -I$S/ipc/fastrpc/incs -I$S/rtos/qurt/compute$a/include/qurt -I$S/rtos/qurt/compute$a/include/posix -I/tmp/i"
  F=${F/-mcpu=hexagon$a/-mcpu=$a}; B=/tmp/$a; mkdir -p $B
  for w in before after; do H=/src/$w/src/ggml-hexagon/htp; "$T/bin/hexagon-clang" $F -DSWEEP=sweep_$w -I$H -I$H/.. -I$H/../.. -I/src/$w/include -c /t/kernel.c -o $B/$w.o; done
  "$T/bin/hexagon-clang" $F -c /t/imp.c -o $B/imp.o; "$T/bin/hexagon-clang" $F -c /tmp/i/exp2t_skel.c -o $B/skel.o
  "$T/bin/hexagon-clang" -G0 -m$a -shared -fpic -Wl,-Bsymbolic -nodefaultlibs -o /out/libexp2t-$a.so $B/*.o -Wl,--start-group "$T/target/hexagon/lib/$a/G0/pic/libgcc.a" -Wl,--end-group
  echo "undefined in $a: $("$A/llvm-nm" -u /out/libexp2t-$a.so | tr -s ' \n' ' ')"
done
"$A/aarch64-linux-android30-clang" -O2 -w -I"$S/incs" -I"$S/incs/stddef" -I"$S/ipc/fastrpc/incs" -I/tmp/i /t/host.c /tmp/i/exp2t_stub.c -L"$S/ipc/fastrpc/remote/ship/android_aarch64" -lcdsprpc -llog -lm -o /out/exp2run
ls -l /out
export HEXAGON_SDK_ROOT=$S HEXAGON_TOOLS_ROOT=${T%/Tools}
which cmake ninja || { apt-get update -qq; apt-get install -qq -y cmake ninja-build; }
for w in before after; do
  cmake -S /src/$w/src/ggml-hexagon/htp -B /tmp/k-$w -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_TOOLCHAIN_FILE=/src/$w/src/ggml-hexagon/htp/cmake-toolchain.cmake -DHEXAGON_SDK_ROOT=$S \
    -DHEXAGON_TOOLS_ROOT=$HEXAGON_TOOLS_ROOT -DHEXAGON_HTP_DEBUG=OFF -DDSP_VERSION=v79 -DPREBUILT_LIB_DIR=toolv19_v79 > /tmp/k-$w.log 2>&1 || { tail -30 /tmp/k-$w.log; exit 1; }
  cmake --build /tmp/k-$w -j "$(nproc)" > /tmp/k-$w.log 2>&1 || { tail -30 /tmp/k-$w.log; exit 1; }
  mkdir -p /out/skel-$w; cp "$(find /tmp/k-$w -name libggml-htp-v79.so | head -1)" /out/skel-$w/
done

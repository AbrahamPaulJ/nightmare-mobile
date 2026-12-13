#!/bin/bash
# Builds HexAnima's QNN decoder runners for arm64 inside ghcr.io/snapdragon-toolchain/arm64-android:<tag> (NDK only needed).
#   vaetile  moss/mossrun/vaetile.cpp  tiled decode of any size with ONE fixed-size context (vae_512x512.bin)
#   vaerun   chainrun/vaerun.cpp       one single-input single-output context (a full-frame vae_<W>x<H>.bin)
# Mounts: /hx = the HexAnima checkout (pinned commit), /qnn = a QAIRT SDK root holding include/QNN, /out = output.
# Called by .github/workflows/hexanima-vae.yml. Output names follow build_in_image.sh: bin/lib<name>.so, an arm64 PIE
# executable run through /system/bin/linker64 (Android forbids exec() from app data).
# The QNN libraries are NOT linked: both runners dlopen() the paths given on their command line (BACKEND.so SYSTEM.so),
# so the only DT_NEEDED entries are system libraries.
set -euo pipefail
NDKR=$(ls -d /opt/android-ndk-r* | sort -V | tail -1)
A=$NDKR/toolchains/llvm/prebuilt/linux-x86_64/bin
OUT=/out
mkdir -p "$OUT/bin"
echo "NDK $NDKR"; "$A/clang" --version | head -1
test -f /qnn/include/QNN/QnnInterface.h || { echo "no QNN headers under /qnn/include/QNN"; exit 1; }
CXX="$A/aarch64-linux-android29-clang++ -std=c++17 -O2 -w -I/qnn/include/QNN -static-libstdc++"
$CXX /hx/moss/mossrun/vaetile.cpp -o "$OUT/bin/libvaetile.so" -ldl -llog
$CXX /hx/chainrun/vaerun.cpp -o "$OUT/bin/libvaerun.so" -ldl -llog
for f in "$OUT"/bin/*; do "$A/llvm-strip" --strip-all "$f"; done

echo "---- what each executable needs (must be only system libraries)"
for f in "$OUT"/bin/*; do
  echo "$(basename "$f"): $("$A/llvm-readelf" -d "$f" | grep NEEDED | sed 's/.*\[\(.*\)\]/\1/' | tr '\n' ' ')"
  "$A/llvm-readelf" -h "$f" | grep -E "Type|Machine"
done
bad=$(for f in "$OUT"/bin/*; do "$A/llvm-readelf" -d "$f" | grep NEEDED | grep -vE '\[(liblog|libc|libm|libdl)\.so\]' || true; done)
if [ -n "$bad" ]; then echo "unexpected NEEDED: $bad"; exit 1; fi
echo "---- QNN symbols they dlsym (the libraries are found by path at run time)"
for f in "$OUT"/bin/*; do grep -a -o -E "Qnn(System)?Interface_getProviders" "$f" | sort -u | sed "s|^|$(basename "$f"): |"; done
cd "$OUT" && find . -type f | sort | xargs sha256sum

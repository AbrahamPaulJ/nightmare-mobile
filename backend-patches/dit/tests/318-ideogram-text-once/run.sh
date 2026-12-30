#!/bin/bash
# dit/318: the text kept over the steps of a run is the right one. usage: run.sh <engine tree with it> <folder for the files, flux2-vae.safetensors in it> <four|foursix> <ship|merged|words|lora>
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd); S=$1; W=$2; m=$3; part=$4; M=$S/src/model/diffusion/ideogram4.hpp; R=$S/src/core/ggml_runner.cpp; bad=0
mkdir -p "$W"; python3 "$here/../316-ideogram-46/make.py" "$W" && python3 "$here/files.py" "$W" || exit 1
# the tiny model's width, as tests/316-ideogram-46/run.sh writes it
sed -i -E 's/(int64_t emb_dim += )4608/\1512/; s/(int64_t num_heads += )18/\12/; s/(int64_t intermediate_size += )12288/\11024/; s/(int64_t llm_features_dim += )53248/\1832/' "$M"
[ "$(grep -cE 'emb_dim += 512;|num_heads += 2;|intermediate_size += 1024;|llm_features_dim += 832;' "$M")" = 4 ] || exit 1
cmake -S "$S" -B "$S/b" -DCMAKE_BUILD_TYPE=Release -DSD_WEBP=OFF -DSD_WEBM=OFF -DSD_BUILD_SERVER=OFF > "$W/318.cmake" 2>&1 || { tail -30 "$W/318.cmake"; exit 1; }
build() {  # build <name>
  cmake --build "$S/b" -j "$(nproc)" --target stable-diffusion > "$W/318-$1.build" 2>&1 || { grep -m9 error "$W/318-$1.build"; return 1; }
  g++ -std=c++17 -O1 -I"$S/include" "$here/story.cpp" -o "$W/story-$1" -Wl,--start-group $(find "$S/b" -name '*.a') -Wl,--end-group -fopenmp -lpthread -ldl || return 1; echo "built $1, $SECONDS s"; }
tell() {  # tell <name> <NM_IDEOGRAM_TEXT_CACHE>: the story
  NM_IDEOGRAM_TEXT_CACHE=$2 "$W/story-$1" "$W/$m.safetensors" "$W/llm.safetensors" "$W/flux2-vae.safetensors" "$W/textlora.safetensors" "$W/a.ppm" "$W/b.ppm" $([ $m = foursix ] && echo 1 || echo 0) \
    > "$W/$1-$2.txt" 2> "$W/$1-$2.log" || { echo "FAIL $1 ended badly"; tail -5 "$W/$1-$2.log"; return 1; }; echo "told $1 $2, $SECONDS s"; }
put() { python3 - "$@" <<'P'
import sys
f, a, b, n = sys.argv[1:]; s = open(f).read(); assert s.count(a) == int(n), (s.count(a), a); open(f, "w").write(s.replace(a, b))
P
}
check() { python3 "$here/check.py" "$1" "$m" "$W/$2.txt" "$W/$3.txt"; }
broken() {  # broken <name> <text> <instead> <the pictures that must come out wrong>
  put "$M" "$2" "$3" 1 && build "$1" && tell "$1" 1 || { bad=1; return; }
  check key real-0 "$1-1" > "$W/$1.check"
  for p in $4; do grep -q "FAIL $p:" "$W/$1.check" && echo "ok   broken copy '$1': $p is caught" || { echo "FAIL broken copy '$1': $p is not caught"; bad=1; }; done; }
echo "== $m, $part"
case $part in
ship)
  build real && tell real 0 && tell real 1 || exit 1
  check own real-0 real-1 || bad=1
  # Cut into pieces, as a phone with little memory runs it: the CPU never does by itself, so it is made to.
  put "$R" '!sd_backend_is_cpu(runtime_backend) &&' '' "$(grep -c '!sd_backend_is_cpu(runtime_backend) &&' "$R")" && put "$R" '(always_segment_ ||' '(true ||' 1 && build pieces && tell pieces 1 || exit 1
  echo "in pieces:"; check own real-0 pieces-1 || bad=1
  [ "$(awk '$1 == "first0" { print $6 }' "$W/pieces-1.txt")" -ge 9 ] && echo "ok   it ran in pieces" || { echo "FAIL it did not run in pieces"; bad=1; } ;;
merged)  # LoRAs written into the weights (no phone does it with these models): the key cannot see that, the runner's clearing must cover it.
  export STORY_MERGED=1; build merged && tell merged 0 && tell merged 1 || exit 1
  check own merged-0 merged-1 || bad=1 ;;
words|lora)  # The runner's own clearing taken out: a kept text now lives as long as the process, and the key alone must tell it from another (LoRAs at run time).
  sed -i -E 's/^( *)cache_\.clear\(\);/\1;/' "$R"; [ "$(grep -c 'cache_\.clear();' "$R")" = 1 ] || { echo "FAIL not the clearing this test knows"; exit 1; }  # the cut cache's stays
  build real && tell real 0 || exit 1  # the switch at 0 keeps nothing, so this is the picture made at every step
  if [ $part = words ]; then
    cp "$W/story-real" "$W/story-keeps"; tell keeps 1 || exit 1; check key real-0 keeps-1 || bad=1
    [ "$(awk '$1 == "again0" { print $3 }' "$W/keeps-1.txt")" = 0 ] && echo "ok   the text outlived its run" || { echo "FAIL the text did not outlive its run: the check would be blind"; bad=1; }
    # Ideogram 4 reads no negative prompt (image.cpp gives its second pass no text), so only 4.6 can get that one wrong
    broken no-words 'a = (a ^ v) * 1099511628211ull;' '(void)v; continue;' "prompt0$([ $m = foursix ] && echo ' negative0')"
  else broken no-lora '++text_adapter_changes;' ';' "lora0 strength0"; fi ;;
*) echo "no such part"; exit 1 ;;
esac
[ $bad = 0 ] && echo "ALL RIGHT" || echo "NOT RIGHT"
exit $bad

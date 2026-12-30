#!/bin/bash
# dit/318: the text kept over the steps of a run is the right one. usage: run.sh <engine tree with it, built by tests/316-ideogram-46/run.sh> <its folder of files>
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd); S=$1; W=$2; M=$S/src/model/diffusion/ideogram4.hpp; R=$S/src/core/ggml_runner.cpp; bad=0
python3 "$here/files.py" "$W" || exit 1
cp "$M" "$W/m.keep"; cp "$R" "$W/r.keep"
build() {  # build <name>
  cmake --build "$S/b" -j "$(nproc)" --target stable-diffusion > "$W/318-$1.build" 2>&1 || { grep -m9 error "$W/318-$1.build"; return 1; }
  g++ -std=c++17 -O1 -I"$S/include" "$here/story.cpp" -o "$W/story-$1" -Wl,--start-group $(find "$S/b" -name '*.a') -Wl,--end-group -fopenmp -lpthread -ldl || return 1; }
tell() {  # tell <name> <NM_IDEOGRAM_TEXT_CACHE>: both models' stories
  for m in four foursix; do
    NM_IDEOGRAM_TEXT_CACHE=$2 "$W/story-$1" "$W/$m.safetensors" "$W/llm.safetensors" "$W/flux2-vae.safetensors" "$W/textlora.safetensors" "$W/a.ppm" "$W/b.ppm" $([ $m = foursix ] && echo 1 || echo 0) \
      > "$W/$1-$2-$m.txt" 2> "$W/$1-$2-$m.log" || { echo "FAIL $1 $m ended badly"; tail -5 "$W/$1-$2-$m.log"; return 1; }; done; }
put() { python3 - "$@" <<'P'
import sys
f, a, b, n = sys.argv[1:]; s = open(f).read(); assert s.count(a) == int(n), (s.count(a), a); open(f, "w").write(s.replace(a, b))
P
}
build real && tell real 0 && tell real 1 || exit 1
for m in four foursix; do echo "== $m, as it ships"; python3 "$here/check.py" own "$W/real-0-$m.txt" "$W/real-1-$m.txt" || bad=1; done
# LoRAs written into the weights (no phone does it with these models): the key cannot see that, the runner's clearing must cover it.
cp "$W/story-real" "$W/story-merged"; export STORY_MERGED=1; tell merged 0 && tell merged 1 || exit 1; unset STORY_MERGED
for m in four foursix; do echo "== $m, LoRAs written into the weights"; python3 "$here/check.py" own "$W/merged-0-$m.txt" "$W/merged-1-$m.txt" || bad=1; done
# The runner's own clearing taken out: a kept text now lives as long as the process, and the key alone must tell it from another (LoRAs at run time).
sed -i -E 's/^( *)cache_\.clear\(\);/\1;/' "$R"; [ "$(grep -c 'cache_\.clear();' "$R")" = 1 ] || { echo "FAIL not the clearing this test knows"; exit 1; }  # the cut cache's stays
build keeps && tell keeps 1 || exit 1
for m in four foursix; do echo "== $m, nothing ever cleared"; python3 "$here/check.py" key "$W/real-0-$m.txt" "$W/keeps-1-$m.txt" || bad=1
  [ "$(awk '$1 == "again0" { print $3 }' "$W/keeps-1-$m.txt")" = 0 ] || { echo "FAIL the text did not outlive its run: the check would be blind"; bad=1; }; done
cp "$M" "$W/m.keeps"
broken() {  # broken <name> <text> <instead> <times> <the pictures that must come out wrong>
  cp "$W/m.keeps" "$M"; put "$M" "$2" "$3" "$4" || { bad=1; return; }; build "$1" || { bad=1; return; }
  if tell "$1" 1 > "$W/$1.out"; then
    for m in four foursix; do python3 "$here/check.py" key "$W/real-0-$m.txt" "$W/$1-1-$m.txt" > "$W/$1-$m.check"
      for p in $5; do grep -q "FAIL $p:" "$W/$1-$m.check" && echo "ok   broken copy '$1', $m: $p is caught" || { echo "FAIL broken copy '$1', $m: $p is not caught"; bad=1; }; done; done
  else cat "$W/$1.out"; bad=1; fi; }
broken no-words 'a = (a ^ v) * 1099511628211ull;' '(void)v; continue;' 1 "prompt0 negative0"
broken no-lora '++text_adapter_changes;' ';' 1 "lora0 strength0"
cp "$W/m.keep" "$M"; cp "$W/r.keep" "$R"
# Cut into pieces, as a phone with little memory runs it: the CPU never does by itself, so it is made to.
put "$R" '!sd_backend_is_cpu(runtime_backend) &&' '' "$(grep -c '!sd_backend_is_cpu(runtime_backend) &&' "$R")" && put "$R" '(always_segment_ ||' '(true ||' 1 && build pieces && tell pieces 1 || exit 1
for m in four foursix; do echo "== $m, in pieces"; python3 "$here/check.py" own "$W/real-0-$m.txt" "$W/pieces-1-$m.txt" || bad=1
  [ "$(awk '$1 == "first0" { print $6 }' "$W/pieces-1-$m.txt")" -ge 9 ] && echo "ok   it ran in pieces" || { echo "FAIL it did not run in pieces"; bad=1; }; done
cp "$W/r.keep" "$R"
[ $bad = 0 ] && echo "ALL RIGHT" || echo "NOT RIGHT"
exit $bad

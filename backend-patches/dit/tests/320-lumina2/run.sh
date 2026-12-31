#!/bin/bash
# dit/320, Lumina-Image 2.0: NetaYume v4 in our engine (on the processor) against diffusers with the same noise, sigmas and text, one part a job.
# usage: run.sh <the engine's tree> <folder> <part>. ref.py's own: draw emu16 emu16old k8 k8dit k8nr k4 k4turn range big onepass, and with 30 steps draw30 emu1630 k830 k430 half30. The engine's: cfg plain otherseed q8 q4. probe: where numbers end. names: LoRA names alone. yardstick: Z-Image Turbo, rounded the same way.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); S=$1; W=$2; part=$3; mkdir -p "$W"
N=https://huggingface.co/duongve/NetaYume-Lumina-Image-2.0/resolve/main
if [ "$part" = names ]; then
  cmake -S "$S" -B "$S/b" -DCMAKE_BUILD_TYPE=Release -DSD_WEBP=OFF -DSD_WEBM=OFF -DSD_BUILD_SERVER=OFF > "$W/cmake.log" 2>&1 || { tail -30 "$W/cmake.log"; exit 1; }
  cmake --build "$S/b" -j "$(nproc)" --target sd-cli > "$W/build.log" 2>&1 || { grep -m9 'error' "$W/build.log"; tail -5 "$W/build.log"; exit 1; }
  g++ -std=c++17 -I "$S/src" -I "$S/include" -I "$S/ggml/include" "$here/names.cpp" -o "$W/names" -Wl,--start-group $(find "$S/b" -name '*.a') -Wl,--end-group -lpthread -ldl -lgomp
  python3 "$here/names.py" "$W/names" "$W"; exit 0; fi
get() { [ -s "$W/$2" ] || curl -sfL --retry 3 -o "$W/$2" "$N/$1"; }
get Unet/v4/NetaYumev4_unet.safetensors dit.safetensors & a=$!; get Text_Encoder/gemma_2_2b_fp16.safetensors gemma.safetensors & b=$!; get Vae/vae.safetensors vae.safetensors & c=$!
wait $a; wait $b; wait $c
python3 - "$W" <<'P'
import json, sys
n = 6; s = [6 * t / (1 + 5 * t) for t in (1 - i / n for i in range(n))] + [0.]; sys_ = 'You are an assistant designed to generate anime images based on textual prompts. <Prompt Start> '
long = ', '.join('a street of small shops at dusk, warm lamps, wet stones, shop sign number %d, a bicycle, flower pots, paper lanterns, 1girl, adult woman, long blue dress, straw hat' % i for i in range(8))
s30 = [6 * t / (1 + 5 * t) for t in (1 - i / 30 for i in range(30))] + [0.]
json.dump({'seed': 320, 'sigmas': [round(x, 6) for x in s], 'sigmas30': [round(x, 6) for x in s30], 'p': sys_ + '1girl, adult woman, short brown hair, green coat, red scarf, long trousers, holding a paper cup, standing in a sunny park, daylight, blue sky, trees, wooden bench, looking at viewer', 'long': sys_ + long,
           'p2': sys_ + '1boy, adult man, glasses, black suit, blue tie, sitting at a desk in an office, laptop, window, morning light, smile',
           'p3': sys_ + '1girl, adult woman, long silver hair, white blouse, dark skirt, reading a book in a library, wooden shelves, lamp, warm light',
           'p4': sys_ + '2girls, adult women, winter coats, knitted hats, walking on a snowy street at night, shop signs, holding hands with gloves',
           'n': 'You are an assistant designed to generate low-quality images based on textual prompts. <Prompt Start> blurry, worst quality, low quality'}, open(sys.argv[1] + '/prompts.json', 'w'))
P
if [ "$part" = yardstick ]; then rm -f "$W"/*.safetensors; python3 "$here/yardstick.py" "$W" text; rm -rf ~/.cache/huggingface/hub/models--Tongyi-MAI--Z-Image-Turbo; python3 "$here/yardstick.py" "$W" draw; exit 0; fi
case "$part" in draw|emu16|emu16old|k8|k8dit|k8nr|k4|k4turn|range|big|draw30|emu1630|k830|k430|half30|onepass|*30p[2-4]|*30p[2-4]s|draw30p1s)
  python3 "$here/ref.py" text "$W" "$part" 2>&1 | grep -v Warning; python3 "$here/ref.py" "$part" "$W" 2>&1 | grep -v Warning; exit 0 ;; esac
[ "$part" != probe ] || patch -p1 -d "$S" < "$here/../../spike-nan-probe.sdcpp.patch"
cmake -S "$S" -B "$S/b" -DCMAKE_BUILD_TYPE=Release -DSD_WEBP=OFF -DSD_WEBM=OFF -DSD_BUILD_SERVER=OFF > "$W/cmake.log" 2>&1 || { tail -30 "$W/cmake.log"; exit 1; }
cmake --build "$S/b" -j "$(nproc)" --target sd-cli > "$W/build.log" 2>&1 || { grep -m9 'error' "$W/build.log"; tail -5 "$W/build.log"; exit 1; }; echo built
j() { python3 -c 'import json,sys; v=json.load(open(sys.argv[1]))[sys.argv[2]]; print(",".join(map(str,v)) if isinstance(v,list) else v)' "$W/prompts.json" "$1"; }
draw() { # draw <name> <seed> <arguments>
  local t=$SECONDS; "$S/b/bin/sd-cli" --diffusion-model "$W/dit.safetensors" --llm "$W/gemma.safetensors" --vae "$W/vae.safetensors" --rng cpu --sampling-method euler -W 512 -H 512 --steps 6 --sigmas "$(j sigmas)" \
    -s "$2" -p "$(j p)" -n "$(j n)" -t "$(nproc)" -v -o "$W/our-$1.png" "${@:3}" > "$W/our-$1.log" 2>&1 || { echo "$1 failed"; tail -25 "$W/our-$1.log"; return 1; }
  local n; n=$(grep -ac "a feed-forward divided by token" "$W/our-$1.log" || true); [ "$n" = 2 ] || { echo "the division by token is on in $n feed-forwards, not in the noise refiner's 2"; return 1; }
  [ -s "$W/our-$1.png" ]; echo "our-$1 $((SECONDS - t)) s"; }
case "$part" in
  cfg) draw cfg 320 --cfg-scale 4; grep -hE 'Version:' "$W/our-cfg.log" | head -1 ;;
  otherseed) draw otherseed 321 --cfg-scale 4 ;;
  q8) draw q8 320 --cfg-scale 4 --type q8_0 ;;
  q4) draw q4 320 --cfg-scale 4 --type q4_0 ;;
  probe) for t in q8_0 q4_0; do echo "== $t: the first tensors that are no numbers any more, and products over 65504"
    SD_NAN_PROBE=1 "$S/b/bin/sd-cli" --diffusion-model "$W/dit.safetensors" --llm "$W/gemma.safetensors" --vae "$W/vae.safetensors" --rng cpu --sampling-method euler -W 256 -H 256 --steps 1 --sigmas 1,0 \
      -s 320 -p "$(j p)" --cfg-scale 1 -t "$(nproc)" -v --type $t -o "$W/probe.png" > "$W/our-probe-$t.log" 2>&1 || tail -5 "$W/our-probe-$t.log"
    grep -a NANPROBE "$W/our-probe-$t.log" | cut -c1-260 | head -40 || echo none; done ;;
  *) echo "no part $part"; exit 2 ;; esac

#!/bin/bash
# dit/320, Lumina-Image 2.0: NetaYume v4 in our engine (on the processor) against diffusers with the same noise, sigmas and text. usage: run.sh <the engine's tree> <folder>
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); S=$1; W=$2; mkdir -p "$W"
N=https://huggingface.co/duongve/NetaYume-Lumina-Image-2.0/resolve/main
get() { [ -s "$W/$2" ] || curl -sfL --retry 3 -o "$W/$2" "$N/$1"; }
get Unet/v4/NetaYumev4_unet.safetensors dit.safetensors & a=$!; get Text_Encoder/gemma_2_2b_fp16.safetensors gemma.safetensors & b=$!; get Vae/vae.safetensors vae.safetensors & c=$!
wait $a; wait $b; wait $c; ls -la "$W"
python3 - "$W" <<'P'
import json, sys
n = 6; s = [6 * t / (1 + 5 * t) for t in (1 - i / n for i in range(n))] + [0.]
json.dump({'seed': 320, 'sigmas': [round(x, 6) for x in s], 'p': 'You are an assistant designed to generate anime images based on textual prompts. <Prompt Start> 1girl, adult woman, green coat, red scarf, long trousers, standing on a bridge in the rain, umbrella, city lights, looking at viewer',
           'n': 'You are an assistant designed to generate low-quality images based on textual prompts. <Prompt Start> blurry, worst quality, low quality'}, open(sys.argv[1] + '/prompts.json', 'w'))
P
cmake -S "$S" -B "$S/b" -DCMAKE_BUILD_TYPE=Release -DSD_WEBP=OFF -DSD_WEBM=OFF -DSD_BUILD_SERVER=OFF > "$W/cmake.log" 2>&1 || { tail -30 "$W/cmake.log"; exit 1; }
cmake --build "$S/b" -j "$(nproc)" --target sd-cli > "$W/build.log" 2>&1 || { grep -m9 'error' "$W/build.log"; tail -5 "$W/build.log"; exit 1; }; echo built
python3 "$here/ref.py" text "$W" 2>&1 | grep -v Warning; python3 "$here/ref.py" draw "$W" 2>&1 | grep -v Warning
j() { python3 -c 'import json,sys; v=json.load(open(sys.argv[1]))[sys.argv[2]]; print(",".join(map(str,v)) if isinstance(v,list) else v)' "$W/prompts.json" "$1"; }
draw() { # draw <name> <seed> <arguments>
  local t=$SECONDS; "$S/b/bin/sd-cli" --diffusion-model "$W/dit.safetensors" --llm "$W/gemma.safetensors" --vae "$W/vae.safetensors" --rng cpu --sampling-method euler -W 512 -H 512 --steps 6 --sigmas "$(j sigmas)" \
    -s "$2" -p "$(j p)" -n "$(j n)" -t "$(nproc)" -v -o "$W/our-$1.png" "${@:3}" > "$W/our-$1.log" 2>&1 || { echo "$1 failed"; tail -25 "$W/our-$1.log"; return 1; }
  [ -s "$W/our-$1.png" ]; echo "$1 $((SECONDS - t)) s"; }
draw cfg 320 --cfg-scale 4; grep -hE 'Version:|num_layers' "$W/our-cfg.log" | head -4
NM_CFG_UNTIL=0.5 draw half 320 --cfg-scale 4
draw plain 320 --cfg-scale 1
draw otherseed 321 --cfg-scale 4
draw q8 320 --cfg-scale 4 --type q8_0
draw q4 320 --cfg-scale 4 --type q4_0
python3 "$here/compare.py" "$W"

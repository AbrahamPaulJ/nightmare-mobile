#!/bin/bash
# dit/316, Ideogram 4.6: our engine against upstream's own (stable-diffusion.cpp #2565) with the same made-up weights, prompt, seed and references.
# usage: run.sh <ours without 316> <ours with it> <upstream at 1f843098> <folder for the files, flux2-vae.safetensors in it>
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); W=$4; mkdir -p "$W"; python3 "$here/make.py" "$W"
i=0
for n in old new up; do
  i=$((i + 1)); S=${!i}
  # The width is written in the source: the same four numbers changed in all three.
  sed -i -E 's/(int64_t emb_dim += )4608/\1512/; s/(int64_t num_heads += )18/\12/; s/(int64_t intermediate_size += )12288/\11024/; s/(int64_t llm_features_dim += )53248/\1832/' "$S/src/model/diffusion/ideogram4.hpp"
  [ "$(grep -cE 'emb_dim += 512;|num_heads += 2;|intermediate_size += 1024;|llm_features_dim += 832;' "$S/src/model/diffusion/ideogram4.hpp")" = 4 ]
  cmake -S "$S" -B "$S/b" -DCMAKE_BUILD_TYPE=Release -DSD_WEBP=OFF -DSD_WEBM=OFF -DSD_BUILD_SERVER=OFF > "$W/$n.cmake" 2>&1 || { tail -30 "$W/$n.cmake"; exit 1; }
  cmake --build "$S/b" -j "$(nproc)" --target sd-cli > "$W/$n.build" 2>&1 || { grep -m9 'error' "$W/$n.build"; tail -5 "$W/$n.build"; exit 1; }
  echo "built $n"
  draw() {  # draw <name> <model> <arguments>
    "$S/b/bin/sd-cli" --diffusion-model "$W/$2.safetensors" --llm "$W/llm.safetensors" --vae "$W/flux2-vae.safetensors" --rng cpu --sampling-method euler -W 256 -H 256 \
      -s 46 -p 'a red ball on a "chequered" floor' -t "$(nproc)" -v -o "$W/$n-$1.png" "${@:3}" > "$W/$n-$1.log" 2>&1 || { echo "$n $1 failed"; tail -25 "$W/$n-$1.log"; return 1; }
    [ -s "$W/$n-$1.png" ]; }
  G=(--sigmas 1.0,0.9376,0.684,0.0 --steps 3)
  if [ $n != old ]; then
    draw text foursix "${G[@]}" --cfg-scale 1
    draw one foursix "${G[@]}" --cfg-scale 1 -r "$W/a.png"
    draw two foursix "${G[@]}" --cfg-scale 1 -r "$W/a.png" -r "$W/b.png"
    draw swapped foursix "${G[@]}" --cfg-scale 1 -r "$W/b.png" -r "$W/a.png"
    draw cfg foursix "${G[@]}" --cfg-scale 4 -n 'rain' -r "$W/a.png"
    draw default foursix --steps 4 --cfg-scale 1
  fi
  draw 4text four "${G[@]}" --cfg-scale 1
  draw 4cfg four "${G[@]}" --cfg-scale 4
done
# dit/317: the whole tiny model with the fused ops the CPU takes (all but the attention's, which tests/317-ideogram-fused computes)
if grep -q NM_IDEOGRAM_FUSED "$2/src/model/diffusion/ideogram4.hpp"; then
  n=fused; S=$2; G=(--sigmas 1.0,0.9376,0.684,0.0 --steps 3); export NM_IDEOGRAM_FUSED=1
  draw text foursix "${G[@]}" --cfg-scale 1
  draw one foursix "${G[@]}" --cfg-scale 1 -r "$W/a.png"
  draw 4text four "${G[@]}" --cfg-scale 1
  unset NM_IDEOGRAM_FUSED
fi
grep -hoiE 'version: .*ideogram.*|Ideogram 4[.6]*' "$W/new-text.log" "$W/new-4text.log" | sort | uniq -c
python3 "$here/compare.py" "$W"

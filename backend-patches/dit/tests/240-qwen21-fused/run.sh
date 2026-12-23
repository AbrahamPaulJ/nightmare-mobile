#!/bin/bash
# dit/240: Qwen Image 2.1's fused blocks against the separate ops, on the CPU (needs about 12 GB of RAM and the three model files).
# usage: run.sh <sd.cpp tree with the series applied> <dit.gguf> <llm.gguf> <vae.safetensors>
# cpu_ref.py makes a TEST build whose CPU backend computes and offers the fused forms (the shipped one never does, so without it
# both pictures come from the separate ops and match for nothing). Must hold: all three forms run, fused >= 40 dB, and a copy
# with the SwiGLU's halves swapped < 20 dB. 2026-12-24: 48.75 and 8.10 dB.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); src=$(cd "$1" && pwd); dit=$2; llm=$3; vae=$4; w=$(mktemp -d)
build() { (cd "$w/$1" && cmake -B bc -G Ninja -DCMAKE_BUILD_TYPE=Release -DSD_BUILD_EXAMPLES=ON >/dev/null && cmake --build bc --target sd-cli >/dev/null); }
cp -r "$src" "$w/good"; (cd "$w/good" && python3 "$here/cpu_ref.py"); cp -r "$w/good" "$w/bad"
sed -i 's/forward_swiglu_rows(ctx, h, 0, out->in_dim(), true)/forward_swiglu_rows(ctx, h, 0, out->in_dim(), false)/' "$w/bad/src/model/diffusion/qwen_image_2_1.hpp"
! cmp -s "$w/good/src/model/diffusion/qwen_image_2_1.hpp" "$w/bad/src/model/diffusion/qwen_image_2_1.hpp"
build good; build bad
one() { NM_QWEN21_FUSED=$2 "$w/$3/bc/bin/sd-cli" --diffusion-model "$dit" --llm "$llm" --vae "$vae" -p "a red fox sitting in snow, photo" -s 7 -W 256 -H 256 \
  --steps 2 --cfg-scale 1 --sampling-method euler --fa --rng cuda -v -o "$w/$1.png" > "$w/$1.txt" 2>&1; }
one separate 0 good; one fused 1 good; one broken 1 bad
for act in 2 6 7; do grep -q "MM_EX_TEST act $act runs" "$w/fused.txt" || { echo "FAIL: form $act never ran"; exit 1; }; done
python3 - "$w" <<'P'
import sys, numpy as np
from PIL import Image
r = lambda n: np.asarray(Image.open(f"{sys.argv[1]}/{n}.png").convert("RGB")).astype(float)
db = lambda n: 10 * np.log10(65025 / max(((r(n) - r("separate")) ** 2).mean(), 1e-9))
f, b = db("fused"), db("broken")
print(f"fused {f:.2f} dB, broken {b:.2f} dB")
sys.exit(0 if f >= 40 and b < 20 else "FAIL")
P

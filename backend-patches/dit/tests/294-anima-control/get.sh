#!/bin/bash
# get.sh: the weights for one run, into $WORK, four files at once. ANIMA and CONTROL are the workflow's addresses.
set -euo pipefail
chmod +x /tmp/up/*   # an artifact forgets it
sudo rm -rf /usr/share/dotnet /usr/local/lib/android /opt/ghc
mkdir -p "$WORK"; cd "$WORK"
g() { curl -sSfL --retry 5 --retry-all-errors -o "$1" "$2"; }
g turbo.safetensors "$ANIMA/diffusion_models/anima-turbo-v1.1.safetensors" & a=$!
g te.safetensors "$ANIMA/text_encoders/qwen_3_06b_base.safetensors" & b=$!
g vae.safetensors "$ANIMA/vae/qwen_image_vae.safetensors" & c=$!
g control.safetensors "$CONTROL" & d=$!
for p in $a $b $c $d; do wait $p; done
echo "29762e7037bd74b70abaa832c79d10159d5e7e0612045961318e304eb50e802d  control.safetensors" | sha256sum -c

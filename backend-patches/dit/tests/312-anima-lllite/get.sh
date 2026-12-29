#!/bin/bash
# get.sh: the weights for one run, into $WORK, from their authors' pages. ANIMA, SCENE and POSE are the workflow's addresses.
set -euo pipefail
chmod +x /tmp/up/* 2>/dev/null || true   # an artifact forgets it
sudo rm -rf /usr/share/dotnet /usr/local/lib/android /opt/ghc
mkdir -p "$WORK"; cd "$WORK"
g() { curl -sSfL --retry 5 --retry-all-errors -o "$1" "$2"; }
P=""
g turbo.safetensors "$ANIMA/diffusion_models/anima-turbo-v1.1.safetensors" & P="$P $!"
g te.safetensors "$ANIMA/text_encoders/qwen_3_06b_base.safetensors" & P="$P $!"
g vae.safetensors "$ANIMA/vae/qwen_image_vae.safetensors" & P="$P $!"
g scene.safetensors "$SCENE" & P="$P $!"
g pose.safetensors "$POSE" & P="$P $!"
for p in $P; do wait "$p"; done
sha256sum -c <<'S'
5242e677d2be34ee70ca7c97c3b14ff5ee49838c03fc1e60ac4852a180db6ef5  scene.safetensors
8e2c90505c4363f74ea2deef427dd3b3f8e91ec41c40ab1955f18040fc15b708  pose.safetensors
S

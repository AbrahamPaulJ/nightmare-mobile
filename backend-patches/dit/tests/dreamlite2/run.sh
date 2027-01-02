#!/bin/bash
# run.sh <original> <weights> <cli> <out> [case ...]: the makers' cases from our engine. A case with +text takes their text in place of ours.
set -uo pipefail
here=$(dirname "$0"); original=$1 w=$2 cli=$3 out=$4; shift 4; mkdir -p "$out"
export SD_QWEN35_TOKENIZER=$w/tokenizer/tokenizer.json NM_DL2_NOISE=/tmp/noise.bin
for run in "$@"; do
  name=${run%%+*}; IFS=$'\t' read -r width height source prompt < <(python -c "
import json, sys
c = {c['name']: c for c in json.load(open('$original/cases.json'))}['$name']; print(c['width'], c['height'], c['source'] or '-', c['prompt'], sep='\t')")
  mkdir -p "$out/$run"; python "$here/compare.py" noise "$original" "$name" $NM_DL2_NOISE
  ref=(); [ "$source" != - ] && ref=(-r "$original/$source.png")
  unset NM_DL2_TEXT; [ "$run" != "$name" ] && { python "$here/compare.py" text "$original" "$name" /tmp/text.bin; export NM_DL2_TEXT=/tmp/text.bin; }
  echo "== $run"
  NM_DL2_DUMP="$out/$run" /usr/bin/time -v "$cli" --diffusion-model "${DIT:-$w/transformer/diffusion_pytorch_model.safetensors}" --llm "${LLM:-$w/text_encoder/model.safetensors}" \
    --tae "$w/vae/diffusion_pytorch_model.safetensors" -W "$width" -H "$height" --steps 4 --cfg-scale 1 -s 42 -t 4 --diffusion-fa -v ${EXTRA:-} "${ref[@]}" \
    -p "$prompt" -o "$out/$run.png" < /dev/null > "$out/$run.txt" 2>&1 || tail -30 "$out/$run.txt"
  grep -aE '^OP|ERROR|sampling completed|decode_first_stage completed|Maximum resident|condition graph|compute buffer' "$out/$run.txt" | cut -c1-190
done
python "$here/compare.py" "$original" "$out"

#!/bin/bash
# dit/241: NM_DIT_SIGMAS against the same levels given by hand, on the CPU at 128x128, 2 steps, byte for byte.
# usage: run.sh <sd-cli built with the series> <dit.gguf> <llm.gguf> <vae.safetensors>
# "env / none differ" is the one that fails when the setting is never read (it did on the first try, 2026-12-24).
cli=$1; dit=$2; llm=$3; vae=$4; w=$(mktemp -d); O=1.0,0.978453,0.95418,0.926626,0.89508,0.845148,0.704534,0.414568
r() { n=$1; e=$2; shift 2; NM_DIT_SIGMAS=$e "$cli" --diffusion-model "$dit" --llm "$llm" --vae "$vae" -p "a red fox" -s 7 -W 128 -H 128 --steps 2 --cfg-scale 1 \
  --sampling-method euler --fa --rng cuda -t 6 --mmap -o "$w/$n.png" --disable-image-metadata "$@" > "$w/$n.txt" 2>&1; }
r env $O & r hand "" --sigmas 1.0,0.89508,0.0 & r none "" & wait
r envsched $O --scheduler simple & r sched "" --scheduler simple & wait
r envshift $O --flow-shift 5 & r shift "" --flow-shift 5 & r bad 1.0,2.0,x & wait
bad=0; for n in env hand none envsched sched envshift shift bad; do [ -s "$w/$n.png" ] || { echo "FAIL $n made no picture"; bad=1; }; done
q() { cmp -s "$w/$1.png" "$w/$2.png" && x=same || x=differ; [ $x = $3 ] && echo "ok   $1 / $2 $x" || { echo "FAIL $1 / $2 $x, want $3"; bad=1; }; }
q env hand same; q env none differ; q envsched sched same; q envshift shift same; q bad none same; exit $bad

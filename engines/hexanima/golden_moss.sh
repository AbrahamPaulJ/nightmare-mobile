#!/bin/bash
# Golden check for mossconv (docs/HEXANIMA-V69.md §6, §9): our C++ converter against HexAnima's own Python MOSS exporters, on the
# SAME inputs, byte for byte. Called by golden.sh as: golden_moss.sh HEXANIMA_CHECKOUT DIR_WITH_HOST_MOSSCONV TMPDIR
#   1. golden_moss_inputs.py writes small synthetic stand-ins for our files (real tensor names, shapes, GGUF types; 2 DiT blocks,
#      4 encoder layers, a 512-token embedding, a tokenizer with escapes and astral characters), ~1.5 GB;
#   2. golden_moss_ref.py runs HexAnima's packers on them (their code, adapted only for file names and the Q4_0 / Q4_1 q4a path,
#      which it also proves lossless against the GGUF's dequantisation);
#   3. mossconv converts the same directory (MOSSCONV_ANY=1 accepts 2 blocks / 4 layers) and every file must be identical.
# Fails on the first difference (the runner shows which file and the first differing byte).
set -euo pipefail
HX=$1; H=$2; G=$3
D="$(cd "$(dirname "$0")" && pwd)"
# numpy 2: export_moss.py's q_norm / np.sqrt(128.0) is a float64 division under NEP 50 (numpy 1 did it in float32, 1 ulp apart
# sometimes); mossconv does what numpy 2 does. gguf pinned: its dequantisers are the reference arithmetic.
python3 -m pip install -q --disable-pip-version-check "numpy>=2" "gguf==0.19.0" safetensors
M="$G/moss_in"; R="$G/moss_py"; C="$G/moss_cpp"
python3 "$D/golden_moss_inputs.py" "$M"
t0=$(date +%s)
python3 "$D/golden_moss_ref.py" "$HX" "$M" "$R" --strength 0.7
t1=$(date +%s)
MOSSCONV_ANY=1 "$H/mossconv" check "$M"
MOSSCONV_ANY=1 "$H/mossconv" convert "$M" "$C" --strength 0.7 | grep -v '^progress' || true
t2=$(date +%s)
echo "golden mossconv: python $((t1 - t0)) s, mossconv $((t2 - t1)) s"
test -f "$C/mossconv.ok" || { echo "::error::mossconv did not finish"; exit 1; }
fail=0
cmpf() {   # $1 = file under both trees
  local a b
  a=$(sha256sum < "$R/$1" | cut -c1-16); b=$(sha256sum < "$C/$1" | cut -c1-16)
  if [ "$a" = "$b" ]; then echo "golden mossconv $1: identical ($(stat -c %s "$C/$1") B, $a)"
  else echo "::error::golden mossconv $1 differs: python $a, mossconv $b"; cmp "$R/$1" "$C/$1" | head -3 || true; fail=1; fi
}
for f in glue.bin embd.q40 tok_vocab.txt tok_merges.txt tok_special.txt te/te00.bin te/te01.bin te/te02.bin te/te03.bin te/te04.bin \
         ref/proj.bin ref/ref0.bin ref/ref1.bin dit/blk00.bin dit/blk01.bin; do cmpf "$f"; done
# the same tokenizer written with raw UTF-8 instead of \u escapes must give the same three files
M2="$G/moss_in2"; mkdir -p "$M2"; for f in "$M"/*; do ln -s "$f" "$M2/"; done; rm "$M2/tokenizer.json"; ln -s "$M/tokenizer_utf8.json" "$M2/tokenizer.json"
MOSSCONV_ANY=1 "$H/mossconv" convert "$M2" "$G/moss_cpp2" --only tok | grep -v '^progress' || true
for f in tok_vocab.txt tok_merges.txt tok_special.txt; do
  if cmp -s "$R/$f" "$G/moss_cpp2/$f"; then echo "golden mossconv $f (raw UTF-8 JSON): identical"; else echo "::error::golden mossconv $f (raw UTF-8 JSON) differs"; fail=1; fi
done
# a check that cannot fail is no check: one flipped byte in the input must change the output
cp "$C/dit/blk00.bin" "$G/blk00.keep"
python3 - "$M/lora_latest.safetensors" <<'EOF'
import sys, json, struct
p = sys.argv[1]; b = bytearray(open(p, "rb").read()); n = struct.unpack("<Q", b[:8])[0]; h = json.loads(b[8:8 + n])
o = 8 + n + h["diffusion_model.layers.0.proj.q.lora_up.weight"]["data_offsets"][0]; b[o + 3] ^= 0x40; open(p, "wb").write(b)
EOF
MOSSCONV_ANY=1 "$H/mossconv" convert "$M" "$C" --strength 0.7 --only dit:0 | grep -v '^progress' || true
if cmp -s "$G/blk00.keep" "$C/dit/blk00.bin"; then echo "::error::golden mossconv: a changed LoRA weight did not change blk00.bin"; fail=1
else echo "golden mossconv control: a changed LoRA weight changes blk00.bin (as it must)"; fi
rm -rf "$M" "$M2" "$R" "$C" "$G/moss_cpp2" "$G/blk00.keep"
exit $fail

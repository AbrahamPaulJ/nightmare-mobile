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
# Another strength for the finished pack (mossconv lora) gives what a fresh conversion at that strength gives, also over a rewrite that was cut off,
# and the way back gives the first pack again. A LoRA file that does not fit leaves the pack alone.
L="$G/moss_10"; X="$M/lora_latest.safetensors"; lora() { MOSSCONV_ANY=1 "$H/mossconv" lora "$C" "$@" | grep -v '^progress' || true; }
say() { if [ "$1" = "$2" ]; then echo "golden mossconv lora: $3"; else echo "::error::golden mossconv lora, $3: '$1' is not '$2'"; fail=1; fi; }
sums() { (cd "$1" && sha256sum dit/blk00.bin dit/blk01.bin); }
was=$(sums "$C"); okwas=$(cat "$C/mossconv.ok")
MOSSCONV_ANY=1 "$H/mossconv" convert "$M" "$L" --strength 1.0 --only dit | grep -v '^progress' || true
[ "$was" != "$(sums "$L")" ] || { echo "::error::the strength changes nothing"; fail=1; }
say "$(lora "$M/vae.safetensors" --strength 1.0 | cut -c1-37)" "error vae.safetensors has no diffusio" "a file that is no speed-up is refused"
say "$(sums "$C") $(ls "$C" | grep -c lora.part)" "$was 0" "and the pack is as it was"
cp "$L/dit/blk00.bin" "$C/dit/blk00.bin"; echo "strength 0.3000" > "$C/lora.part"   # as a rewrite cut off after one block leaves it
say "$(lora "$X" --strength 1.0)" "done" "a second start finishes"
say "$(sums "$C")" "$(sums "$L")" "a pack at 1.0 is the fresh conversion at 1.0"
say "$(grep -E 'strength|shift' "$C/mossconv.ok" | tr '\n' ' ')$(ls "$C" | grep -c lora.part)" "strength 1.0000 lora_shift 8 0" "the strength stands in mossconv.ok and the mark is gone"
say "$(lora "$X" --strength 0.7)$(sums "$C")$(cat "$C/mossconv.ok")" "done$was$okwas" "and back at 0.7 it is the first pack again"
rm -rf "$L"
# What the pack makes of a speed-up as small as the real one, and lorafold of that and a LoRA of the user's.
cp -r "$C" "$G/moss_small"; python3 "$D/golden_moss_lora.py" "$H" "$G/moss_small" || fail=1; rm -rf "$G/moss_small"
# a check that cannot fail is no check: one flipped byte in the input must change the output
cp "$C/dit/blk00.bin" "$G/blk00.keep"; cp -L "$M/lora_latest.safetensors" "$G/lora.keep"
python3 - "$M/lora_latest.safetensors" <<'EOF'
import sys, json, struct
p = sys.argv[1]; b = bytearray(open(p, "rb").read()); n = struct.unpack("<Q", b[:8])[0]; h = json.loads(b[8:8 + n])
o = 8 + n + h["diffusion_model.layers.0.proj.q.lora_up.weight"]["data_offsets"][0]; b[o + 3] ^= 0x40; open(p, "wb").write(b)
EOF
MOSSCONV_ANY=1 "$H/mossconv" convert "$M" "$C" --strength 0.7 --only dit:0 | grep -v '^progress' || true
if cmp -s "$G/blk00.keep" "$C/dit/blk00.bin"; then echo "::error::golden mossconv: a changed LoRA weight did not change blk00.bin"; fail=1
else echo "golden mossconv control: a changed LoRA weight changes blk00.bin (as it must)"; fi
rm -rf "$M2" "$R" "$C" "$G/moss_cpp2" "$G/blk00.keep"
mv -f "$G/lora.keep" "$M/lora_latest.safetensors"   # the changed weight is past fp16: with it both sides divide infinities
# An imported fine-tune: other names, one proj.qkv, no rope.bands, scales. Their exporters read the same values from a split file.
I="$G/moss_imp"; S="$G/moss_split"; ONLY=glue,ref,dit
python3 "$D/golden_moss_import.py" "$M" "$I" "$S"
python3 -W error::RuntimeWarning "$D/golden_moss_ref.py" "$HX" "$S" "$R" --strength 0.7 --skip embd,tok,te
MOSSCONV_ANY=1 "$H/mossconv" check "$I"
for of in "$I" "$S"; do   # the import, and the split file through the path our own model takes
  echo "golden mossconv, $(basename "$of"):"
  MOSSCONV_ANY=1 "$H/mossconv" convert "$of" "$C" --strength 0.7 --only $ONLY | grep -v '^progress' || true
  for f in glue.bin ref/proj.bin ref/ref0.bin ref/ref1.bin dit/blk00.bin dit/blk01.bin; do cmpf "$f"; done
  [ "$of" = "$I" ] || break
  rm -rf "$C"
done
# and the checks can fail: a changed weight and a changed scale show in their block, a scale of unknown form is refused
spoil() { rm -rf "$G/moss_bad"; python3 "$D/golden_moss_import.py" --spoil "$I" "$G/moss_bad" "$1"; }
for c in value:0 scale:1; do
  spoil "${c%:*}"; MOSSCONV_ANY=1 "$H/mossconv" convert "$G/moss_bad" "$C" --strength 0.7 --only "dit:${c#*:}" | grep -v '^progress' || true
  if cmp -s "$R/dit/blk0${c#*:}.bin" "$C/dit/blk0${c#*:}.bin"; then echo "::error::golden mossconv import: a changed ${c%:*} did not show"; fail=1
  else echo "golden mossconv import control: a changed ${c%:*} shows (as it must)"; fi
done
spoil length; out=$(MOSSCONV_ANY=1 "$H/mossconv" check "$G/moss_bad" || true); echo "$out"
case "$out" in "error layers.1.proj.ffn_down.weight_scale has 7 values for 3072 rows") echo "golden mossconv import: an unknown scale is refused";; *) echo "::error::an unknown scale was not refused"; fail=1;; esac
# an fp16-fix build of the same weights must give the same files, and a factor nobody uses is refused
spoil fixed; rm -rf "$C"; out=$(MOSSCONV_ANY=1 "$H/mossconv" check "$G/moss_bad"); echo "$out"
case "$out" in *" fp16_fix=1 "*) ;; *) echo "::error::an fp16-fix build was not recognised"; fail=1;; esac
case "$(MOSSCONV_ANY=1 "$H/mossconv" check "$I")" in *" fp16_fix=0 "*) ;; *) echo "::error::a plain file was taken for an fp16-fix build"; fail=1;; esac
echo "golden mossconv, an fp16-fix build:"
MOSSCONV_ANY=1 "$H/mossconv" convert "$G/moss_bad" "$C" --strength 0.7 --only $ONLY | grep -v '^progress' || true
for f in glue.bin ref/proj.bin ref/ref0.bin ref/ref1.bin dit/blk00.bin dit/blk01.bin; do cmpf "$f"; done
spoil gates; out=$(MOSSCONV_ANY=1 "$H/mossconv" check "$G/moss_bad" || true); echo "$out"
case "$out" in "error shared_block_modulation: the gates are stored at 0.25"*) echo "golden mossconv: an unknown gate size is refused";; *) echo "::error::an unknown gate size was not refused"; fail=1;; esac
rm -rf "$M" "$I" "$S" "$R" "$C" "$G/moss_bad"
exit $fail

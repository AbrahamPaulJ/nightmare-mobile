#!/bin/bash
# Golden checks for the on-phone converters (docs/HEXANIMA-V69.md §6), run by .github/workflows/hexanima-v69.yml on the
# x86 runner with the converters built from the same sources as the phone's.
#   $1 = the patched HexAnima checkout, $2 = the dir with the host-built animaconv (and mossconv when it exists)
# 1. animaconv against HexAnima's own Python (export/export_all.py --q8 + phone/extract_small.py) on a 2-block
#    synthetic Anima checkpoint: their CHANGES.md says "byte for byte"; this proves it for the build we ship.
set -euo pipefail
HX=$1; H=$2; G=$(mktemp -d)
python3 -m pip install -q --disable-pip-version-check numpy safetensors torch --index-url https://download.pytorch.org/whl/cpu \
  --extra-index-url https://pypi.org/simple
python3 "$(dirname "$0")/golden_anima_ckpt.py" "$G/anima2.safetensors"
python3 "$HX/export/export_all.py" --q8 "$G/anima2.safetensors" "$G/py"
python3 "$HX/phone/extract_small.py" "$G/anima2.safetensors" "$G/py/small.bin" > /dev/null
ANIMACONV_ANY=1 "$H/animaconv" check "$G/anima2.safetensors"
ANIMACONV_ANY=1 "$H/animaconv" convert "$G/anima2.safetensors" "$G/cpp" "$G/stub.safetensors"
fail=0
for f in blk00.bin blk01.bin small.bin; do
  a=$(sha256sum < "$G/py/$f" | cut -c1-16); b=$(sha256sum < "$G/cpp/$f" | cut -c1-16)
  if [ "$a" = "$b" ]; then echo "golden animaconv $f: identical ($(stat -c %s "$G/cpp/$f") B, $a)"
  else echo "::error::golden animaconv $f differs: python $a, animaconv $b"; cmp "$G/py/$f" "$G/cpp/$f" | head -3 || true; fail=1; fi
done
# 2. mossconv (ours) against the reference implementation, once it exists.
if [ -x "$H/mossconv" ] && [ -f "$(dirname "$0")/golden_moss.sh" ]; then bash "$(dirname "$0")/golden_moss.sh" "$HX" "$H" "$G"; fi
rm -rf "$G"
exit $fail

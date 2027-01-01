#!/bin/bash
# dit/326 without any model file: Anima's text kept over the steps of a run is the right one. usage: run.sh <folder of tests/253-wan-fused/run.sh: its KEEP, with the built tree t in it>
# Must hold: the bytes of the text made at every step, whole, in pieces, and with dit/254's fused products; made once a prompt and LoRA set, two at most; and each broken copy is caught.
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd); w=$(cd "$1" && pwd); cd "$w/t" || exit 1; o=$w/326; mkdir -p "$o"; bad=0
A=src/model/diffusion/anima.hpp; libs=$(find bc -name '*.a' | sort | tr '\n' ' ')
F="-std=c++17 -O1 -w -fno-access-control -DGGML_MAX_NAME=160"; I="-Isrc -Isrc/core -Iinclude -Iggml/include -Ithirdparty"
copy() { python3 - "$@" <<'P'
import sys, os
name, src, a, b = sys.argv[1:]; s = open(src).read(); assert s.count(a) == 1, (s.count(a), a)
p = f"{name}/{src.replace('src/', '', 1)}"; os.makedirs(os.path.dirname(p), exist_ok=True); open(p, "w").write(s.replace(a, b))
P
}
link() { g++ $F ${2:+-I"$2"} $I "$here/t.cpp" ${3:-} -o "$o/t-$1" -Wl,--start-group $libs -Wl,--end-group -fopenmp -lpthread -ldl; }
# in pieces, as a phone with little memory runs it: the CPU never does by itself, so it is made to
python3 - "$o/pieces.cpp" <<'P' || exit 1
import re, sys
s = open("src/core/ggml_runner.cpp").read(); s, n = re.subn(r"const bool segmented = .*?;", "const bool segmented = plan.valid && plan.has_cuts && plan.segments.size() > 1;", s, flags=re.S); assert n == 1; open(sys.argv[1], "w").write(s)
P
g++ $F $I -c "$o/pieces.cpp" -o "$o/pieces.o" || exit 1
copy "$o/no-words" $A 'mix(context);' '' && copy "$o/no-ids" $A 'mix(t5_ids);' '' && copy "$o/no-weights" $A 'mix(t5_weights);' '' &&
copy "$o/no-lora" $A 'std::to_string(adapter) + "."' 'std::string() + "."' && copy "$o/new-number" $A 'adapter = known.second;' '' &&
copy "$o/no-cuts" $A 'sd::ggml_graph_cut::mark_graph_cut(k, group, "text_k");' '' || exit 1
jobs=(); for b in no-words no-ids no-weights no-lora new-number; do jobs+=("$b $o/$b"); done; jobs+=("good" "whole-pieces - $o/pieces.o" "no-cuts $o/no-cuts $o/pieces.o")
export -f link; export here o libs F I
printf '%s\n' "${jobs[@]}" | xargs -P "${JOBS:-4}" -L1 bash -c 'link "$1" "$([ "${2:--}" = - ] || echo "$2")" "${3:-}" || exit 255' _ || { echo "FAIL a copy did not compile"; exit 1; }
echo "compiled, $SECONDS s"
tell() { NM_ANIMA_TEXT_CACHE=$2 NM_ANIMA_CROSS_FUSED=${4:-0} "$o/t-$1" > "$o/$3.txt" 2> "$o/$3.log" || { echo "FAIL $3 ended badly"; tail -5 "$o/$3.log"; bad=1; }; }
check() { echo "== $4"; python3 "$here/check.py" "$1" "$o/$2.txt" "$o/$3.txt" > "$o/$3.check"; local r=$?; if [ $r = 0 ]; then echo "ok   $(wc -l < "$o/$3.check") checks"; else grep -v '^ok' "$o/$3.check"; bad=1; fi; }
tell good 0 ref; tell good 1 kept; check own ref kept "whole"
tell good 0 ref-fused 1; tell good 1 kept-fused 1; check own ref-fused kept-fused "with dit/254's fused products"
cmp -s <(cut -d' ' -f2 "$o/ref.txt") <(cut -d' ' -f2 "$o/ref-fused.txt") && { echo "FAIL 254's switch changed nothing: the fused run would be blind"; bad=1; }
tell whole-pieces 0 ref-pieces; tell whole-pieces 1 kept-pieces; check own ref-pieces kept-pieces "in pieces"; check same ref ref-pieces "in pieces as whole, nothing kept"
env -u NM_ANIMA_TEXT_CACHE ONLY=plain,late "$o/t-good" > "$o/unset.txt" 2> /dev/null; cmp -s "$o/unset.txt" <(grep -E '^(plain|late)\.' "$o/kept.txt") && echo "ok   on by itself" || { echo "FAIL it is not on by itself"; bad=1; }
env -u NM_ANIMA_TEXT_CACHE ONLY=plain,late DIT_MAX_VRAM=3 "$o/t-good" > "$o/budget.txt" 2> /dev/null; cmp -s "$o/budget.txt" <(grep -E '^(plain|late)\.' "$o/ref.txt") && echo "ok   off under a memory budget" || { echo "FAIL it is on under a memory budget"; bad=1; }
# caught <copy> <its group of calls> <what must be wrong> [-pieces]: that group from the copy, every other line from the good one, so that nothing else can be what is wrong
caught() { ONLY=$2 tell "$1" 1 "$1.part"; n=$(grep -c "^$2\." "$o/kept.txt"); [ "$(grep -c "^$2\." "$o/$1.part.txt")" = "$n" ] || { echo "FAIL '$1' did not draw its $n"; bad=1; return; }
  { grep -v "^$2\." "$o/kept${4:-}.txt"; cat "$o/$1.part.txt"; } > "$o/$1.txt"; python3 "$here/check.py" own "$o/ref${4:-}.txt" "$o/$1.txt" > "$o/$1.check"
  grep -q "^FAIL $3" "$o/$1.check" && echo "ok   broken copy '$1' is caught" || { echo "FAIL broken copy '$1' is not caught"; grep -m3 "^FAIL" "$o/$1.check"; bad=1; }; }
echo "== broken copies"
caught no-words word "word.b2: the picture"; caught no-ids id "id.b2: the picture"; caught no-weights weight "weight.b2: the picture"; caught no-lora strength "strength.b2: the picture"
caught new-number loras "loras.a2: TAKEN"; caught no-cuts plain "the last piece" -pieces
[ $bad = 0 ] && echo "ALL RIGHT, $SECONDS s" || echo "NOT RIGHT"
exit $bad

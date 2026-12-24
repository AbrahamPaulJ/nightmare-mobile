#!/bin/bash
# how.sh: which multiply the v79 compiler made of 0x5082 (E5 as raw qf16 bits): qf16 by qf16 reads it as meant, any hf operand as 36.06.
# In the PUBLISHED library, in one built without and one with dit/273, and in sweep.c, which the simulator gets wrong.
set -uo pipefail
D=$(cd "$(dirname "$0")" && pwd); B=$(ls -d "$HEXAGON_SDK"/tools/HEXAGON_Tools/*/Tools/bin | sort -V | tail -1); mkdir -p /tmp/s; cd /tmp/s
curl -sSfL -o z.zip https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/dit-engine-abi111-audit230-no223/ditlibs-no223.zip && unzip -qo z.zip
for f in $(find . -name 'libggml-htp-v*.so' | sort); do a=$(grep -oE 'v[0-9]+' <<< "$(basename $f)")
  for x in hexagon$a $a; do "$B/hexagon-llvm-objdump" -d --mcpu=$x --mattr=+hvx$a,+hvx-length128b $f > d.txt 2>/dev/null; [ -s d.txt ] && break; done
  echo "== $f $(wc -l < d.txt) lines, 0x5082 in $(grep -ciE '#(0x5082|20610)\b' d.txt) places"
  python3 - <<'P'
import re
L=[l.rstrip() for l in open('d.txt',errors='replace')]; fn=''; n=0
for i,l in enumerate(L):
    m=re.match(r'[0-9a-f]+ <(.+)>:',l)
    if m: fn=m[1]
    if re.search(r'#(0x5082|20610)\b',l,re.I):
        n+=1; print('--',fn,l.split('\t')[-1].strip())
        r=re.search(r'(r\d+) ?= ?#',l); 
        if not r: continue
        # the splat of that register, then what reads the vector
        for j in range(i,min(i+900,len(L))):
            s=re.search(r'(v\d+)\.h ?= ?vsplat\('+r[1]+r'\)',L[j])
            if s:
                k=0
                for q in range(j,min(j+900,len(L))):
                    if re.search(r'\b'+s[1]+r'(\.\w+)?\b',L[q]) and q!=j: print('    ',L[q].split('\t')[-1].strip()); k+=1
                    if k>4: break
                break
P
done

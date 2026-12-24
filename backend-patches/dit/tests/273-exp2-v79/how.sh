#!/bin/bash
# how.sh: the phone module's own loop (kernel.c) on the v79 simulator, built plain / -flto / -fpic, and the machine code of each
set -uo pipefail
D=$(cd "$(dirname "$0")" && pwd); K=$D/../273-exp2-phone/kernel.c; O=$(mktemp -d); G=/tmp/up/ggml; H=$G/src/ggml-hexagon/htp-old; a=v79; Q=$HEXAGON_SDK/rtos/qurt/compute$a/include
B=$(ls -d "$HEXAGON_SDK"/tools/HEXAGON_Tools/*/Tools/bin | sort -V | tail -1); I="-I$H -I$H/.. -I$G/src -I$G/include -I$HEXAGON_SDK/incs -I$HEXAGON_SDK/incs/stddef -I$Q/qurt -I$Q/posix -I$Q"
cat > $O/m.c <<'C'
#include <stdio.h>
#include <stdint.h>
#include <math.h>
#include <hexagon_standalone.h>
#include <hexagon_types.h>
#include <hexagon_protos.h>
void sweep_before(const uint8_t *, uint8_t *, int);
static __fp16 x[4096] __attribute__((aligned(128))), y[4096] __attribute__((aligned(128)));
int main(void) {
    SIM_ACQUIRE_HVX;
    if (BIT) { uint32_t s; __asm__ volatile("%0 = ssr" : "=r"(s)); s |= (1u << 26); __asm__ volatile("ssr = %0; isync" : : "r"(s)); }
    for (int i = 0; i < 4096; i++) x[i] = (__fp16) (-i / 1024.0f);
    sweep_before((uint8_t *) x, (uint8_t *) y, sizeof(x));
    float w = 0; for (int i = 0; i < 4096; i++) { float e = fabsf((float) y[i] / exp2f((float) x[i]) - 1); if (e > w) w = e; }
    volatile int ob = 0x3c00; HVX_Vector q = Q6_Vqf16_vadd_VhfVhf(Q6_Vh_vsplat_R(ob), Q6_V_vzero()); uint16_t u[64] __attribute__((aligned(128))); *(HVX_Vector *) u = q;
    printf("OUT %s ssr26 %d: worst %.5f, 1.0 in qf16 0x%04x\n", HOW, BIT, w, u[0]); return 0;
}
C
F="-mcpu=$a -m$a -mhvx=$a -mhvx-length=128B -mhmx -O2 -fvectorize -DNDEBUG -w $I"
for h in plain:"" fpic:"-fpic -G0" lto:"-flto" ltopic:"-flto -fpic -G0"; do n=${h%%:*}; f=${h#*:}; for bit in 0 1; do
  "$B/hexagon-clang" $F $f -DSWEEP=sweep_before -DBIT=$bit -DHOW="\"$n\"" $K $O/m.c -o $O/$n$bit -lhexagon > $O/log 2>&1 || { echo "OUT $n does not build"; grep error $O/log | head -3; continue; }
  (cd $O; timeout 300 "$B/hexagon-sim" -m$a --quiet $O/$n$bit) 2>&1 | grep OUT; done
  echo "--- $n"; "$B/hexagon-llvm-objdump" -d --mcpu=$a --mattr=+hvx$a,+hvx-length128b $O/${n}0 | awk '/<sweep_before>:/{p=1} p&&/^$/{exit} p' | cut -c1-140 | grep -E 'qf|hf|vsplat|vmem' | head -70
done

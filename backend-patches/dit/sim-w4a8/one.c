// the phone probe's own file (out of spike-w4a8.ggml.patch) on the simulator: both answers against each other and against plain C
#include <stdio.h>
#include <stdlib.h>
#include <hexagon_standalone.h>
#include "w4a8-probe.h"
int main(void) {
    SIM_ACQUIRE_HVX; SIM_SET_HVX_DOUBLE_MODE;
    uint32_t ssr; __asm__ volatile("%0 = ssr" : "=r"(ssr)); ssr |= 1u << 26; __asm__ volatile("ssr = %0; isync" : : "r"(ssr));
    uint32_t vb = __rdcfg(__vtcm_base) << 16; for (uint32_t o = 0; o < 8u << 20; o += 1u << 20) add_translation((void *) (vb + o), (void *) (vb + o), 0);
    int bad = 0; static const int T[3][3] = {{64, 2048, 64}, {128, 2048, 128}, {64, 6144, 64}};
    for (int i = 0; i < 3; i++) { pb_t p; memset(&p, 0, sizeof(p)); p.M = T[i][0]; p.K = T[i][1]; p.N = T[i][2]; size_t z = pb_layout(&p, (uint8_t *) vb); int d, w;
        pb_fill(&p); pb_widen(&p); pb_mul8(&p); pb_mul4(&p); pb_check(&p, 400, &d, &w); bad += d || w;
        printf("one %d x %d x %d, %u KB: %d of %d differ from 8 bit, %d of 400 from plain C; first answers %d %d\n", p.M, p.K, p.N, (unsigned) (z >> 10), d, p.M * p.N, w, pb_val(p.out4, 0, 0), pb_val(p.out4, 1, 40)); fflush(stdout); }
    printf("one: %s\n", bad ? "FAIL" : "PASS"); return 0;
}

// dit/331 with the switch: 256 chooses as the old rule on the DiTs' own shapes, 64 needs fewer passes on the wide products, and nothing overflows the VTCM
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <stdbool.h>
#include "matmul-ops.h"
struct { const char * s; int t; uint32_t k, n, unit, m; } P[] = {
 {"Krea gate+up", HTP_TYPE_MXFP4, 6144, 32768, 64, 4352}, {"Krea q,k,v each", HTP_TYPE_MXFP4, 6144, 6144, 128, 4352}, {"Krea down", HTP_TYPE_MXFP4, 16384, 6144, 32, 4352},
 {"Klein9 gate+up", HTP_TYPE_Q4_0, 4096, 24576, 64, 4608}, {"Klein9 down", HTP_TYPE_Q4_0, 12288, 4096, 32, 4608}, {"Klein9 single out", HTP_TYPE_Q4_0, 16384, 4096, 32, 4608},
 {"Z gate+up", HTP_TYPE_F8_E4M3, 3840, 20480, 64, 4160}, {"Z down", HTP_TYPE_F8_E4M3, 10240, 3840, 32, 4160}, {"Klein4 gate+up", HTP_TYPE_F8_E4M3, 3072, 18432, 64, 4608},
 {"Klein4 out", HTP_TYPE_F8_E4M3, 12288, 3072, 32, 4608}, {"Anima up", HTP_TYPE_Q8_0, 2048, 8192, 32, 4096}, {"Anima down", HTP_TYPE_Q8_0, 8192, 2048, 32, 4096}};
int main(void) {
    const int w[] = {0, 256, 128, 96, 64}; int bad = 0;
    for (int vt = 8; vt >= 4; vt -= 4) for (int i = 0; i < 12; i++) {
        size_t M[5], N[5]; unsigned p[5];
        printf("%d MB %-18s", vt, P[i].s);
        for (int j = 0; j < 5; j++) {
            const struct htp_mm_w8a8_choice by = { w[j], w[j] ? 256u << 10 : 0 }; size_t V = 0; M[j] = N[j] = 0;
            const bool ok = htp_mm_ex_i8_solve_by(P[i].k, 0, P[i].n, P[i].unit, P[i].m, 6, htp_mm_get_weight_aligned_tile_size(P[i].t), (size_t) vt << 20, by, &M[j], &N[j], &V);
            bad += !ok || V > (size_t) vt << 20 || N[j] % P[i].unit || M[j] % 64;
            p[j] = ok ? (unsigned) ((P[i].m + M[j] - 1) / M[j]) : 0;
            printf(" | %4zu x %4zu %2u", M[j], N[j], p[j]);
        }
        puts("");
        bad += M[1] != M[0] || N[1] != N[0] || p[4] > p[0];
        if (P[i].k < 8192) bad += !(p[4] < p[0]);
    }
    printf("choices: %s\n", bad ? "WRONG" : "ok");
    return bad != 0;
}

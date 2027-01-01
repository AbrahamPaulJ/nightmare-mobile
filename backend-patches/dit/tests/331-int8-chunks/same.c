// dit/331: every choice of rows and columns without the switch, one line a shape; run.sh compares it with the header before 331
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <stdbool.h>
#include "matmul-ops.h"
int main(int c, char ** v) {
    const int dump = c > 1;
    uint32_t ks[] = {64, 320, 1024, 1536, 2048, 2560, 3072, 3840, 4096, 5120, 6144, 8192, 9216, 10240, 12288, 16384, 24576}, ns[] = {32, 64, 96, 256, 320, 1024, 1536, 2048, 3072, 3840, 4096, 6144, 8192, 12288, 16384}, ms[] = {33, 64, 65, 512, 1024, 1601, 4096, 4352, 4608, 8704};
    int types[] = {HTP_TYPE_Q4_0, HTP_TYPE_Q8_0, HTP_TYPE_F8_E4M3, HTP_TYPE_MXFP4}; uint32_t units[] = {32, 64, 96, 128}, ranks[] = {0, 32, 128}; size_t vt[] = {2u << 20, 4u << 20, 8u << 20};
    for (int a = 0; a < 17; a++) for (int b = 0; b < 15; b++) for (int d = 0; d < 10; d++) for (int t = 0; t < 4; t++) for (int e = 0; e < 3; e++) {
        uint32_t k = ks[a], n = ns[b], m = ms[d], ats = htp_mm_get_weight_aligned_tile_size(types[t]), mc = 0, nc = 0; bool p = 0; size_t tot = 0;
        bool ok = htp_mm_w8a8_solve(k, m, n, ats, 6, vt[e], &mc, &nc, &p, &tot);
        printf("p %u %u %u %d %zu: %d %u %u %d %zu\n", k, n, m, types[t], vt[e], ok, mc, nc, p, tot);
        for (int u = 0; u < 4; u++) for (int r = 0; r < 3; r++) { if (n % units[u]) continue; size_t M = 0, N = 0, V = 0; ok = htp_mm_ex_i8_solve(k, ranks[r], n, units[u], m, 6, ats, vt[e], &M, &N, &V); printf("x %u %u %u %d %zu u%u r%u: %d %zu %zu %zu\n", k, n, m, types[t], vt[e], units[u], ranks[r], ok, M, N, V); }
    }
    return 0;
}

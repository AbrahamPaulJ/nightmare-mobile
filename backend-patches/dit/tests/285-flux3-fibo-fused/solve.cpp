// dit/285 and 286: the INT8 unit takes every large product of the two shipped files (their real widths, 1024x1024 and an edit's tokens), in 8 MB and in
// half of it. A shape it refused would quietly run in 16 bit. usage: solve
#include <initializer_list>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#define __fp16 uint16_t  // its size alone is used
#include "htp/matmul-ops.h"
int main() {
    struct { const char* name; uint32_t k, n, unit; } ex[] = {{"FLUX.3 q k v", 3072, 3072, 128}, {"FLUX.3 mlp_in", 3072, 18432, 64}, {"Fibo q k v", 3584, 3584, 128}, {"Fibo w13", 3584, 19456, 64}};
    struct { const char* name; uint32_t k, n; } mm[] = {{"FLUX.3 attn_out", 3072, 3072}, {"FLUX.3 mlp_out", 9216, 3072}, {"Fibo to_out", 3584, 3584}, {"Fibo w2", 9728, 3584}, {"Fibo to_kv", 7680, 7168}};
    const uint32_t ats = htp_mm_get_weight_aligned_tile_size(HTP_TYPE_Q4_0);
    int bad = 0;
    for (size_t vtcm : {size_t(8) << 20, size_t(4) << 20}) for (uint32_t threads : {4u, 6u, 8u}) for (uint32_t m : {40u, 4160u, 4608u, 8704u}) {
        for (auto& e : ex) {
            size_t mc = 0, nc = 0, total = 0;
            const bool ok = htp_mm_ex_i8_solve(e.k, 0, e.n, e.unit, m, threads, ats, vtcm, &mc, &nc, &total) && total <= vtcm;
            if (!ok || (vtcm >> 20 == 8 && threads == 6 && m == 4160)) printf("%-16s m %u vtcm %zu threads %u: %s mc %zu nc %zu\n", e.name, m, vtcm >> 20, threads, ok ? "ok" : "REFUSED", mc, nc);
            bad += !ok;
        }
        for (auto& e : mm) {
            uint32_t mc = 0, nc = 0; bool pipe = false; size_t total = 0;
            const bool ok = htp_mm_w8a8_solve(e.k, m, e.n, ats, threads, vtcm, &mc, &nc, &pipe, &total) && total <= vtcm;
            if (!ok || (vtcm >> 20 == 8 && threads == 6 && m == 4160)) printf("%-16s m %u vtcm %zu threads %u: %s mc %u nc %u\n", e.name, m, vtcm >> 20, threads, ok ? "ok" : "REFUSED", mc, nc);
            bad += !ok;
        }
    }
    printf(bad ? "FAIL: %d refused\n" : "solve: every product fits, %d refused\n", bad);
    return bad != 0;
}

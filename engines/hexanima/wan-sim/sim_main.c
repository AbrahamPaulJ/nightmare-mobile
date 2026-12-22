// Wan's block ops (flux3 modes 90, 91, 92 with backend-patches/hexanima/006) on the Hexagon simulator, no phone: the kernel's own
// blk.c / gemm2.c / kern.c with the thread pool run in line. Reads the case mkcase.py wrote in the current folder, runs its calls in
// order, writes the activation blob back. mkcase.py compares it with a reference computed in Wan's own form.
#include <hexagon_standalone.h>
#include <hexagon_types.h>
#include <malloc.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "mega.h"
#include "pool.h"

uint8_t *g_sim_vtcm; uint64_t g_sim_us;
extern void *g_sim_ptr[4];
void power_max(void *c) {}
static int g_n;
int pool_init(int n) { g_n = n; return 0; }
void pool_start(pool_fn fn, void *arg) { for (int i = 0; i < g_n; i++) fn(arg, i, g_n); }
void pool_wait(void) {}
void pool_run(pool_fn fn, void *arg) { pool_start(fn, arg); }
void pool_quit(void) { g_n = 0; }
int pool_n(void) { return g_n; }

static uint8_t g_mem[WANSIM_MB << 20] __attribute__((aligned(4096)));
static size_t g_used;
static void *rd(const char *name, size_t *bytes) {
    FILE *f = fopen(name, "rb");
    if (!f) { printf("wansim: missing %s\n", name); exit(1); }
    fseek(f, 0, SEEK_END); size_t n = ftell(f); fseek(f, 0, SEEK_SET);
    uint8_t *p = g_mem + g_used; g_used += (n + 4095) & ~(size_t)4095;
    if (g_used > sizeof g_mem) { printf("wansim: %s does not fit\n", name); exit(1); }
    for (size_t o = 0; o < n;) { size_t k = fread(p + o, 1, n - o > 65536 ? 65536 : n - o, f); if (!k) { printf("wansim: short %s\n", name); exit(1); } o += k; }
    fclose(f); *bytes = n; return p;
}
int main(void) {
    SIM_ACQUIRE_HVX;
    uint32_t ssr; __asm__ volatile("%0 = ssr" : "=r"(ssr)); ssr |= 1u << 26; __asm__ volatile("ssr = %0; isync" : : "r"(ssr));   // HMX on
    const uint32_t vb = __rdcfg(__vtcm_base) << 16;
    // One 16 MB (or two 4 MB) pages: an HMX range that crosses a page faults, and the kernel's ranges ignore 1 MB borders.
    if ((vb & 0xffffff) == 0) add_translation_extended(1, (void *)vb, vb, 64, 7, 4, 0, 0, 3);
    else for (int i = 0; i < 2; i++) add_translation_extended(1 + i, (void *)(vb + ((uint32_t)i << 22)), vb + ((uint32_t)i << 22), 32, 7, 4, 0, 0, 3);
    g_sim_vtcm = (uint8_t *)vb;
    size_t nb, nw, nm, nc;
    int *calls = rd("calls.i32", &nc); g_sim_ptr[1] = rd("wts.bin", &nw); g_sim_ptr[2] = rd("blob.bin", &nb); uint8_t *mod = rd("mod.bin", &nm);
    // calls.i32: [ncalls][nmeta], then per call [mod byte offset][mod bytes][meta ...]
    const int n = calls[0], nmeta = calls[1]; int *c = calls + 2;
    printf("wansim: %d calls, vtcm %08lx, weights %u, blob %u\n", n, (unsigned long)vb, (unsigned)nw, (unsigned)nb);
    for (int i = 0; i < n; i++, c += 2 + nmeta) {
        int times[32], rc = -99, r = mega_block(0, c + 2, nmeta, 1, 2, mod + c[0], c[1], times, 32, &rc);
        printf("wansim: call %d r %d rc %d\n", i, r, rc);
        if (r || rc) return 1;
    }
    FILE *f = fopen("out.bin", "wb"); const uint8_t *b = g_sim_ptr[2];
    for (size_t o = 0; o < nb;) { size_t k = fwrite(b + o, 1, nb - o > 65536 ? 65536 : nb - o, f); if (!k) return 1; o += k; }
    fclose(f); printf("wansim: done\n");
    return 0;
}

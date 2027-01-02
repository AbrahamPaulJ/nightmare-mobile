// 4-bit weights by 8-bit inputs on the matrix unit, no kernel yet: how large may a sum grow, which nibble is which weight, and the cycles of
// the bare loop against the 8-bit one. The instruction forms are those of Qualcomm's public manual (80-N2040-62, 4.7 and 10.2.1).
#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <hexagon_standalone.h>
#include <hexagon_types.h>
static uint8_t *ACT, *WT, *OUT, *BIAS;
static inline uint32_t ctl(int frac, int sat, int keep) { return (1u << 15) | (frac << 14) | (sat << 1) | keep; }
static void bank(uint8_t * at, uint32_t e, uint32_t ib) { for (int i = 0; i < 32; i++) { ((uint32_t *) at)[i] = (e & 31) << 10; ((uint32_t *) at)[32 + i] = ib; } }
#define BIASLOAD(p) __asm__ volatile("bias = mxmem2(%0)\n" : : "r"(p) : "memory")
#define CVT(form, c, o) __asm__ volatile("cvt.ub = acc(%0)" form "\n mxmem(%1, %2):cm = cvt\n" : : "r"(c), "r"(o), "r"(0x3Fu << 5) : "memory")
static void mul4(const uint8_t * a, const uint8_t * w, int n) { __asm__ volatile("{ activation.ub = mxmem(%0, %1):deep:cm\n weight.n = mxmem(%2, %3):2x }\n" : : "r"(a), "r"(2048u * n - 1), "r"(w), "r"((1024u * n - 128) | 0x7f) : "memory"); }
static void mul8(const uint8_t * a, const uint8_t * w, int n) { __asm__ volatile("{ activation.ub = mxmem(%0, %1):deep:cm\n weight.b = mxmem(%2, %3) }\n" : : "r"(a), "r"(2048u * n - 1), "r"(w), "r"((1024u * n - 128) | 0x7f) : "memory"); }
// two sums (columns 0..31 and, in 4 bit, 32..63) as sum >> p; which = column of the output, row 0
static int S0[32], S1[32];
static int sS, sE;  // how the bias and the exponent stand in 4-bit mode, found by calibrate()
static void readout(int four, int p) {
    uint32_t ib = (uint32_t) ((32768ull << p) << (four ? sS : 0)); int e = four ? sE : 0;
    bank(BIAS, 16 - p + e, ib); bank(BIAS + 256, 24 - p + e, ib);
    if (four) {
        BIASLOAD(BIAS); CVT(":sc0", ctl(0, 0, 1), OUT); BIASLOAD(BIAS + 256); CVT(":sc0", ctl(0, 1, 1), OUT + 2048);
        BIASLOAD(BIAS); CVT(":sc1", ctl(0, 0, 1), OUT + 4096); BIASLOAD(BIAS + 256); CVT(":sc1", ctl(0, 1, 0), OUT + 6144);
    } else { BIASLOAD(BIAS); CVT("", ctl(0, 0, 1), OUT); BIASLOAD(BIAS + 256); CVT("", ctl(0, 1, 0), OUT + 2048); }
    for (int c = 0; c < 32; c++) { S0[c] = (OUT[c] << 8 | OUT[2048 + c]) - 32768; S1[c] = four ? (OUT[4096 + c] << 8 | OUT[6144 + c]) - 32768 : 0; }
}
static void clear(void) { __asm__ volatile("mxclracc\n" : : : "memory"); }
static int near(long long got, long long want) { return got - want <= 1 && want - got <= 1; }
static void sums(int four, int a, int lo, int hi, int n, int p) {
    memset(ACT, a, 2048 * 32); memset(WT, four ? (lo & 15) | (hi & 15) << 4 : lo, 1024 * 32); clear();
    for (int k = 0; k < n; k += 32) { int m = n - k < 32 ? n - k : 32; four ? mul4(ACT, WT, m) : mul8(ACT, WT, m); }
    readout(four, p);
}
static int calibrate(void) {
    for (sS = 0; sS <= 6; sS++) for (sE = -6; sE <= 6; sE++) { int ok = 1;
        static const int T[5][3] = {{255, 7, 1}, {255, -8, 7}, {9, 3, -5}, {200, 0, 7}, {77, -1, -8}};
        for (int i = 0; i < 5 && ok; i++) { sums(1, T[i][0], T[i][1], T[i][2], 1, 2); ok = near(S0[0], 8 * T[i][0] * T[i][1]) && near(S1[0], 8 * T[i][0] * T[i][2]); }
        if (ok) { printf("calibrated: bias << %d, exponent %+d\n", sS, sE); return 1; } }
    sS = sE = 0; printf("NOT CALIBRATED\n");
    for (sS = 0; sS <= 4; sS += 4) for (sE = -4; sE <= 4; sE += 4) for (int w = 0; w < 3; w++) { sums(1, 255, w ? 7 : 0, w == 2 ? 1 : 0, 1, 2); printf("  bias %d exp %d weights %d: raw %d %d\n", sS, sE, w, S0[0] + 32768, S1[0] + 32768); }
    return 0;
}
static int fits(int four, int a, int lo, int hi, int n, long long * g) {
    long long s0 = 32ll * n * a * lo, s1 = 32ll * n * a * (four ? hi : lo), big = s0 < 0 ? -s0 : s0, b1 = s1 < 0 ? -s1 : s1; if (b1 > big) big = b1;
    int p = 0; while (big >> p >= 32000) p++;
    if (p > 11) return -1;  // the bias of this readout is 32768 << p << 4 in 32 bits: past 11 the reading breaks, not the sum
    sums(four, a, lo, hi, n, p); g[0] = s0; g[1] = s1; g[2] = (long long) S0[0] << p; g[3] = (long long) S1[0] << p;
    for (int c = 0; c < 32; c++) if (!near(S0[c], s0 >> p) || four && !near(S1[c], s1 >> p)) { g[2] = (long long) S0[c] << p; g[3] = (long long) S1[c] << p; return 0; }
    return 1;
}
static void limit(const char * name, int four, int a, int lo, int hi) {  // doubling, then halving between the last right and the first wrong
    long long g[4], w[4]; int good = 0, bad = 0;
    for (int n = 1; n <= 2048; n *= 2) { int r = fits(four, a, lo, hi, n, g); if (r < 0) break; if (!r) { bad = n; memcpy(w, g, sizeof w); break; } good = n; }
    if (!bad) { printf("limit %-22s right to %d inputs, as far as tried\n", name, good * 32); fflush(stdout); return; }
    while (bad - good > 1) { int m = (bad + good) / 2; if (fits(four, a, lo, hi, m, g) == 1) good = m; else { bad = m; memcpy(w, g, sizeof w); } }
    printf("limit %-22s right to %d inputs; at %d inputs want %lld %lld, got %lld %lld\n", name, good * 32, bad * 32, w[0], w[1], w[2], w[3]); fflush(stdout);
}
// one weight of 1 at a time: where does it land?
static void layout(void) {
    int wrong = 0, seen = 0;
    for (int way = 0; way < 2; way++) { wrong = seen = 0;
        for (int i = 0; i < 2048; i++) ACT[i] = (way ? i >> 6 : i & 31) * 4 + 4;
        for (int x = 0; x < 2048; x += 29) {
            int b = x >> 1, h = x & 1, p = b >> 7, r = b >> 2 & 31, j = b & 3, k = 4 * p + j; memset(WT, 0, 1024); WT[b] = h ? 16 : 1; clear(); mul4(ACT, WT, 1); readout(1, 0);
            int * S = h ? S1 : S0, * O = h ? S0 : S1, bad = 0; for (int c = 0; c < 32; c++) bad |= S[c] != (c == r ? 4 * k + 4 : 0) || O[c]; 
            if (bad && wrong++ < 2) { printf("  way %d nibble %d (column %d, input %d):", way, x, r + 32 * h, k); for (int c = 0; c < 32; c++) if (S0[c] || S1[c]) printf(" [%d] %d/%d", c, S0[c], S1[c]); printf("\n"); }
            seen++; }
        printf("layout way %d: %d of %d nibbles land on byte 128p+4r+j = column r, input 4p+j, high half = column r+32\n", way, seen - wrong, seen); }
}
#include <hexagon_sim_timer.h>
static inline unsigned long long cyc(void) { __asm__ volatile("isync\n" : : : "memory"); return hexagon_sim_read_pcycles(); }
static void speed(void) {
    const int K = 32; bank(BIAS, 8, 0); bank(BIAS + 256, 16, 0); uint32_t o = 0x3Fu << 5;  // 1,024 inputs, 64 rows
    for (int four = 0; four < 2; four++) for (int rep = 0; rep < 2; rep++) {
        unsigned long long t = cyc();
        for (int part = 0; part < (four ? 1 : 2); part++) { clear();  // 64 columns: one pass in 4 bit, two in 8 bit
            for (int k = 0; k < K; k += 32) { const uint8_t * a = ACT + 2048 * k, * w = WT + 1024 * (k + K * part); four ? mul4(a, w, 32) : mul8(a, w, 32); } }
        unsigned long long m = cyc(); four ? readout(1, 4) : readout(0, 4); unsigned long long e = cyc();
        printf("cycles %s: products %llu, readout with our slow unpacking %llu\n", four ? "4-bit" : "8-bit", m - t, e - m); fflush(stdout); }
    (void) o;
}
int main(void) {
    SIM_ACQUIRE_HVX;
    uint32_t ssr; __asm__ volatile("%0 = ssr" : "=r"(ssr)); ssr |= 1u << 26; __asm__ volatile("ssr = %0; isync" : : "r"(ssr));
    uint32_t vb = __rdcfg(__vtcm_base) << 16; for (uint32_t o = 0; o < 8u << 20; o += 1u << 20) add_translation((void *) (vb + o), (void *) (vb + o), 0);
    printf("fast memory at %08lx, %lu KB\n", (unsigned long) vb, (unsigned long) __rdcfg(__tcm_size)); fflush(stdout);
    ACT = (uint8_t *) vb; WT = ACT + (512 << 10); OUT = ACT + (768 << 10); BIAS = ACT + (896 << 10);  // inside one 1 MB page: v81 has 2 MB here
    // the control: the 8-bit form with our kernel's own numbers must come out right, or the bench is wrong
#ifndef SPEED
    limit("8 bit 255 x 127", 0, 255, 127, 0); limit("8 bit 255 x -128", 0, 255, -128, 0);
    if (calibrate()) {
        limit("both 255 x 7", 1, 255, 7, 7); limit("both 255 x -8", 1, 255, -8, -8); limit("255 x 7 beside -8", 1, 255, 7, -8); limit("255 x -8 beside 7", 1, 255, -8, 7);
        limit("255 x 7 beside 0", 1, 255, 7, 0); limit("255 x 0 beside -8", 1, 255, 0, -8); limit("128 x 1 both", 1, 128, 1, 1); limit("128 x 3 beside -3", 1, 128, 3, -3);
        layout();
    }
#endif
    fflush(stdout); speed(); printf("probe: end\n"); return 0;
}

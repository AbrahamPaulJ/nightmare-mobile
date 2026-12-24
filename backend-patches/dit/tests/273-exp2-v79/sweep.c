// dit/273 on the Hexagon simulator: hvx_vec_exp2_f16 against libm over -8 < x <= 0, and what a raw qf16 constant is read as on this arch.
#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <math.h>
#include <hexagon_standalone.h>
#include "hvx-utils.h"
#include "hvx-exp.h"

static __fp16 h0(HVX_Vector v) { __fp16 a[64] __attribute__((aligned(128))); *(HVX_Vector *) a = v; return a[0]; }
static unsigned u0(HVX_Vector v) { uint16_t a[64] __attribute__((aligned(128))); *(HVX_Vector *) a = v; return a[0]; }

int main(void) {
    SIM_ACQUIRE_HVX;
    uint32_t ssr;
    __asm__ volatile("%0 = ssr" : "=r"(ssr));
    ssr |= (1u << 26);
    __asm__ volatile("ssr = %0; isync" : : "r"(ssr));
    volatile int raw_bits = 0x5082, one_bits = 0x3c00;  // volatile: worked out by the vector unit, not by the compiler
    const HVX_Vector raw = Q6_Vh_vsplat_R(raw_bits), one = Q6_Vh_vsplat_R(one_bits), zero = Q6_V_vzero();
    const HVX_Vector one_q = Q6_Vqf16_vadd_VhfVhf(one, zero);
    printf("OUT v%d format: qf16 of 1.0 is stored as 0x%04x; 0x5082 taken as qf16 is %g, times 1.0 %g\n", __HVX_ARCH__, u0(one_q),
           (double) h0(Q6_Vhf_equals_Vqf16(raw)), (double) h0(Q6_Vhf_equals_Vqf16(Q6_Vqf16_vmpy_Vqf16Vqf16(raw, one_q))));
    static __fp16 in[64] __attribute__((aligned(128))), out[64] __attribute__((aligned(128)));
    float all = 0; double mean = 0; int n = 0;
    for (int band = 0; band < 8; band++) {
        float worst = 0, at = 0, sum = 0;
        for (int i = 0; i < 1024; i += 64) {
            for (int j = 0; j < 64; j++) in[j] = (__fp16) (-(float) band - (i + j) / 1024.0f);
            *(HVX_Vector *) out = hvx_vec_exp2_f16(*(HVX_Vector *) in);
            for (int j = 0; j < 64; j++) {
                const float e = (float) out[j] / exp2f((float) in[j]) - 1;
                sum += e;
                if (fabsf(e) > fabsf(worst)) { worst = e; at = in[j]; }
            }
        }
        printf("OUT v%d %s 0..-1 less %d: worst %+.5f at %.5f, mean %+.5f\n", __HVX_ARCH__, WHICH, band, worst, at, sum / 1024);
        all = fmaxf(all, fabsf(worst)); mean += sum; n += 1024;
    }
    printf("OUT v%d %s ALL: worst %.5f mean %+.5f\n", __HVX_ARCH__, WHICH, all, mean / n);
    return 0;
}

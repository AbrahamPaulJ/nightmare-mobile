// one tile of the matrix unit without any ggml code: 32 rows of 1.0 times 0.5, every output must be 16. Then the same as a product on the vector unit.
#include <stdio.h>
#include <string.h>
#include <hexagon_standalone.h>
#include "hvx-base.h"
#include "hvx-arith.h"
#include "hvx-reduce.h"
#include "hmx-utils.h"
int main(void) {
    SIM_ACQUIRE_HVX;
    uint32_t ssr;
    __asm__ volatile("%0 = ssr" : "=r"(ssr));
    ssr |= (1u << 26);
    __asm__ volatile("ssr = %0; isync" : : "r"(ssr));
    const uint32_t vb = __rdcfg(__vtcm_base) << 16;
    for (uint32_t off = 0; off < (8u << 20); off += (1u << 20)) add_translation((void *) (vb + off), (void *) (vb + off), 0);
    __fp16 * a = (__fp16 *) vb, * w = a + 1024, * o = a + 2048, * s = a + 3072;
    int bad = 0;
    for (int form = 0; form < 3; form++) {  // 0: stored with :after, as ggml does; 1: through cvt; 2: activation not :deep
        for (int i = 0; i < 1024; i++) { a[i] = 1.0f; w[i] = 0.5f; o[i] = -7.0f; }
        hmx_init_column_scales(s, Q6_V_vsplat_R(0x3c003c00));
        const unsigned range = 2047;
        asm volatile("bias = mxmem2(%0)\n" :: "r"(s) : "memory");
        asm volatile("mxclracc.hf\n");
        if (form == 2) asm volatile("{\nactivation.hf = mxmem(%0, %2)\nweight.hf = mxmem(%1, %2)\n}\n" :: "r"(a), "r"(w), "r"(range) : "memory");
        else asm volatile("{\nactivation.hf = mxmem(%0, %2):deep\nweight.hf = mxmem(%1, %2)\n}\n" :: "r"(a), "r"(w), "r"(range) : "memory");
        if (form == 1) asm volatile("cvt.hf = acc(%0)\nmxmem(%1, %2) = cvt\n" :: "r"(2), "r"(o), "r"(0) : "memory");
        else asm volatile("mxmem(%0, %1):after.hf = acc\n" :: "r"(o), "r"(0) : "memory");
        int zero = 0, kept = 0, right = 0;
        for (int i = 0; i < 1024; i++) { zero += o[i] == 0.0f; kept += o[i] == -7.0f; right += o[i] == 16.0f; }
        printf("tile: matrix unit, form %d: first %.3f, %d right, %d zero, %d not written\n", form, (float) o[0], right, zero, kept);
        bad += right != 1024;
    }
    static float x[32] __attribute__((aligned(128))), y[32] __attribute__((aligned(128))), r[32] __attribute__((aligned(128)));
    for (int i = 0; i < 32; i++) { x[i] = 1.0f + i; y[i] = 0.5f; }
    HVX_Vector sum = Q6_V_vzero();
    for (int k = 0; k < 32; k++) sum = hvx_vec_add_f32_f32(sum, hvx_vec_mul_f32_f32(hvx_vmem(x), hvx_vmem(y)));
    hvx_vmem(r) = sum;
    int vright = 0;
    for (int i = 0; i < 32; i++) vright += r[i] == 16.0f * (1 + i);
    printf("tile: vector unit: %d of 32 right\n", vright);
    printf("tile: %s\n", bad || vright != 32 ? "FAIL" : "PASS");
    return 0;
}

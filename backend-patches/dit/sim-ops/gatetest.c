// dit/354 on the Hexagon simulator: x*sigmoid(g) in one op against SIGMOID's and MUL's own kernels on every row: the same bytes, in VTCM sizes that give one
// and several rows a block, with the output lying on either input, for gates far outside where a sigmoid has anything to say. Swapped inputs must be seen.
#define main main_of_335
#include "normtest.c"
#undef main
#include "hvx-arith.h"
#include "hvx-sigmoid.h"
static int gate(struct htp_tensor * x, struct htp_tensor * g, struct htp_tensor * dst) {
    struct htp_ops_context o; memset(&o, 0, sizeof(o));
    o.ctx = &ctx; o.op = HTP_OP_GATED_RESIDUAL; o.n_threads = ctx.n_threads;
    o.src[0] = x; o.src[1] = g; o.dst = dst; o.op_params[1] = 2;
    memset(ctx.vtcm_base, 0x5a, ctx.vtcm_size); sim_w = sim_r = 0;
    return op_modulation(&o);
}
int main(void) {
    SIM_ACQUIRE_HVX;
    static uint8_t vtcm[1 << 20] __attribute__((aligned(4096)));
    ctx.vtcm_base = vtcm; ctx.n_threads = 3;
    struct htp_tensor * x = tens(T), * g = tens(T), * apart = tens(T), * one = tens(T);
    const size_t n = (size_t) C * T * 4; int bad = 0;
    for (int i = 0; i < C; i++) { ((float *) P(g))[3 * C + i] *= 60.0f; ((float *) P(g))[4 * C + i] = i % 2 ? 1e6f : -1e6f; }
    for (int r = 0; r < T; r++) {
        uint8_t * out = (uint8_t *) P(apart) + r * C * 4;
        hvx_sigmoid_f32_aa(out, (uint8_t *) P(g) + r * C * 4, C);
        hvx_mul_f32_aaa(out, (uint8_t *) P(x) + r * C * 4, out, C);
    }
    const size_t sizes[] = { 3 * 3 * 2 * C * 4, 200000, 1 << 20 };
    for (int s = 0; s < 3; s++) {
        ctx.vtcm_size = sizes[s]; memset(P(one), 0, n);
        if (gate(x, g, one) != HTP_STATUS_OK || memcmp(P(one), P(apart), n)) { printf("gatetest: other bytes than the two ops, vtcm %u\n", (unsigned) sizes[s]); bad++; }
        memcpy(P(one), P(x), n);
        if (gate(one, g, one) != HTP_STATUS_OK || memcmp(P(one), P(apart), n)) { printf("gatetest: other bytes on x\n"); bad++; }
        memcpy(P(one), P(g), n);
        if (gate(x, one, one) != HTP_STATUS_OK || memcmp(P(one), P(apart), n)) { printf("gatetest: other bytes on g\n"); bad++; }
        gate(g, x, one);
        if (!memcmp(P(one), P(apart), n)) { printf("gatetest: swapped inputs are not seen\n"); bad++; }
    }
    float e2 = 0, top = 0;  // and the numbers themselves: 1/(1+2^(-g*log2 e)), by squaring the thousandth root
    for (int r = 8; r < T; r++) for (int i = 0; i < C; i++) {
        const float v = ((float *) P(g))[r * C + i], xv = ((float *) P(x))[r * C + i], y = ((float *) P(apart))[r * C + i];
        double k = 1.0 - (double) v / 1048576.0; for (int j = 0; j < 20; j++) k *= k;
        const float d = (float) (xv / (1.0 + k)) - y; e2 += d * d; top += y * y;
    }
    if (!(e2 < 1e-6f * top)) { printf("gatetest: far from the plain numbers\n"); bad++; }
    printf("gatetest: %s\n", bad ? "FAIL" : "PASS");
    return bad;
}

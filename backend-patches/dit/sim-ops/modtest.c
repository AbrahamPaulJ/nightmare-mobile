// dit/353 on the Hexagon simulator: op_modulation that norms its input itself against the norm's own kernel on every row, the product with the weights as
// MUL does it, and then the plain op: the same bytes, for both norms, with weights and without, one set of values and two, in VTCM sizes that give one and
// several rows a block, and with the output lying on the input. A wrong epsilon, a left out weight and the other norm must be seen.
#define main main_of_335
#include "normtest.c"
#undef main
#include "hvx-arith.h"

static int mod(struct htp_tensor * x, struct htp_tensor ** p, int two, struct htp_tensor * w, uint32_t norm, struct htp_tensor * dst, float eps) {
    struct htp_ops_context o; memset(&o, 0, sizeof(o));
    o.ctx = &ctx; o.op = HTP_OP_MODULATE; o.n_threads = ctx.n_threads;
    o.src[0] = x; o.src[1] = p[0]; o.src[2] = p[1]; o.src[3] = two ? p[2] : NULL; o.src[4] = two ? p[3] : NULL; o.src[5] = w; o.dst = dst;
    o.op_params[0] = two ? 40 : T; o.op_params[1] = norm; memcpy(&o.op_params[2], &eps, 4);
    memset(ctx.vtcm_base, 0x5a, ctx.vtcm_size); sim_w = sim_r = 0;
    return op_modulation(&o);
}

int main(void) {
    SIM_ACQUIRE_HVX;
    static uint8_t vtcm[1 << 20] __attribute__((aligned(4096)));
    ctx.vtcm_base = vtcm; ctx.n_threads = 3;
    struct htp_tensor * x = tens(T), * p[4] = { tens(1), tens(1), tens(1), tens(1) }, * weight = tens(1), * normed = tens(T), * apart = tens(T), * one = tens(T);
    const size_t n = (size_t) C * T * 4; const float eps = 1e-5f; int bad = 0, runs = 0;
    memset((uint8_t *) P(x) + 5 * C * 4, 0, C * 4);  // a row of zeros: epsilon alone under the root
    for (int i = 0; i < C; i++) ((float *) P(x))[7 * C + i] += 3.0f;  // a row whose mean is far from zero
    const size_t sizes[] = { 5 * C * 4 + 3 * 2 * 2 * C * 4, 200000, 1 << 20 };
    for (int s = 0; s < 3; s++) for (uint32_t norm = 1; norm <= 2; norm++) for (int two = 0; two < 2; two++) for (int ww = 0; ww < 2; ww++) {
        ctx.vtcm_size = sizes[s]; runs++;
        struct htp_tensor * w = ww ? weight : NULL;
        for (int r = 0; r < T; r++) {
            uint8_t * in = (uint8_t *) P(x) + r * C * 4, * out = (uint8_t *) P(normed) + r * C * 4;
            if (norm == 1) hvx_fast_rms_norm_f32(in, out, C, eps); else hvx_fast_norm_f32(in, out, C, eps);
            if (w) hvx_mul_f32_aaa(out, out, P(w), C);
        }
        if (mod(normed, p, two, NULL, 0, apart, 0) != HTP_STATUS_OK) { printf("FARF the plain op failed\n"); bad++; }
        memset(P(one), 0, n);
        if (mod(x, p, two, w, norm, one, eps) != HTP_STATUS_OK) { printf("FARF the op with a norm failed\n"); bad++; }
        if (memcmp(P(one), P(apart), n)) { printf("modtest: other bytes than the separate ops: vtcm %u norm %u sets %d weight %d\n", (unsigned) sizes[s], (unsigned) norm, two + 1, ww); bad++; }
        memcpy(P(one), P(x), n);
        if (mod(one, p, two, w, norm, one, eps) != HTP_STATUS_OK || memcmp(P(one), P(apart), n)) { printf("modtest: other bytes in place\n"); bad++; }
        mod(x, p, two, w, norm, one, 1e-2f);
        if (!memcmp(P(one), P(apart), n)) { printf("modtest: a wrong epsilon is not seen\n"); bad++; }
        mod(x, p, two, w, 3 - norm, one, eps);
        if (!memcmp(P(one), P(apart), n)) { printf("modtest: the other norm is not seen\n"); bad++; }
        mod(x, p, two, ww ? NULL : weight, norm, one, eps);
        if (!memcmp(P(one), P(apart), n)) { printf("modtest: a weight too many or too few is not seen\n"); bad++; }
    }
    if (mod(x, p, 0, weight, 0, one, eps) == HTP_STATUS_OK || mod(x, p, 0, NULL, 3, one, eps) == HTP_STATUS_OK) { printf("modtest: a form that does not exist is taken\n"); bad++; }
    // the fused RMS_NORM+MUL that some models have today (their weights are plain): how far its bytes are from these
    unsigned other = 0;
    for (int r = 0; r < T; r++) {
        hvx_fast_rms_norm_mul_f32((uint8_t *) P(x) + r * C * 4, P(weight), (uint8_t *) P(one) + r * C * 4, C, eps);
        hvx_fast_rms_norm_f32((uint8_t *) P(x) + r * C * 4, (uint8_t *) P(normed) + r * C * 4, C, eps);
        hvx_mul_f32_aaa((uint8_t *) P(normed) + r * C * 4, (uint8_t *) P(normed) + r * C * 4, P(weight), C);
    }
    for (size_t i = 0; i < n / 4; i++) other += ((uint32_t *) P(one))[i] != ((uint32_t *) P(normed))[i];
    printf("modtest: RMS_NORM+MUL in one op against two: %u of %u numbers differ\n", other, (unsigned) (n / 4));
    printf("modtest: %d forms, %s\n", runs, bad ? "bad" : "the same bytes");
    printf("modtest: %s\n", bad ? "FAIL" : "PASS");
    return bad;
}

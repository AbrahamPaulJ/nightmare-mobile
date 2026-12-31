// Attention on the HMX in fp16, one head of 128, 1029 keys: padded to 1280 and masked, or as they are; the values divided by 256 before
// they become fp16, or not. Against plain C. "size" is the answer's size against the reference's: 1 is right, below 1 it shrinks.
#include "simcommon.h"
#include "flash-attn-ops.c"
int hmx_flash_attn_w8a8(struct htp_ops_context * o) { return HTP_STATUS_NO_SUPPORT; }  // the 8-bit one, not asked for here
#ifndef CASE
#define CASE 0
#endif
int main(void) {
    SIM_ACQUIRE_HVX; sim_start(2);
    enum { D = 128, NQ = 64, REAL = 1029, PAD = 1280 };
    const int pad = CASE & 1, div = CASE & 2 ? 256 : 1, sharp = CASE & 4, kv = pad ? PAD : REAL;
    float * q = memalign(128, NQ * D * 4), * y = memalign(128, NQ * D * 4), * v = memalign(128, PAD * D * 4);
    __fp16 * k = memalign(128, PAD * D * 2), * vs = memalign(128, PAD * D * 2), * mk = memalign(128, NQ * PAD * 2);
    memset(k, 0, PAD * D * 2); memset(vs, 0, PAD * D * 2); memset(y, 0x7f, NQ * D * 4);
    for (int i = 0; i < REAL * D; i++) { k[i] = (__fp16) (gauss() * (sharp ? 1.4f : 0.7f)); v[i] = gauss(); vs[i] = (__fp16) (v[i] / div); }
    for (int i = 0; i < NQ; i++) for (int j = 0; j < D; j++) q[i * D + j] = gauss() * (sharp ? 1.4f : 0.7f) + (sharp ? 0.5f * (float) k[(i * 7) * D + j] : 0);
    for (int i = 0; i < NQ; i++) for (int j = 0; j < PAD; j++) mk[i * PAD + j] = (__fp16) (j < REAL ? 0.0f : -30000.0f);
    struct htp_tensor tq = tens(q, HTP_TYPE_F32, 4, D, NQ, 1, 1), tk = tens(k, HTP_TYPE_F16, 2, D, kv, 1, 1), tv = tens(vs, HTP_TYPE_F16, 2, D, kv, 1, 1), tm = tens(mk, HTP_TYPE_F16, 2, PAD, NQ, 1, 1), ty = tens(y, HTP_TYPE_F32, 4, D, 1, NQ, 1);
    octx.src[0] = &tq; octx.src[1] = &tk; octx.src[2] = &tv; octx.src[3] = pad ? &tm : NULL; octx.src[4] = NULL; octx.dst = &ty; octx.op = HTP_OP_FLASH_ATTN_EXT;
    // as ggml_hexagon_precompute_flash_attn_params fills them, the layout for two threads but one at work: a second would be waited for in a spin
    struct htp_fa_kernel_params * p = (struct htp_fa_kernel_params *) octx.kernel_params;
    size_t Br = 0, Bc = 0; bool keep = false;
    if (hmx_fa_find_chunk_size(&Br, &Bc, 1, D, D, NQ, kv, ctx.vtcm_size, ctx.n_threads, true, pad, &keep)) { printf("fatest: no layout FAIL\n"); return 1; }
    p->kernel_type = HTP_FA_KERNEL_HMX; p->is_q_fp32 = 1; p->is_dst_fp32 = 1; p->n_threads = 1; p->Br = Br; p->Bc = Bc; p->n_kv_blocks = (kv + Bc - 1) / Bc; p->G = 1;
    p->scale = 1.0f / sqrtf(D); p->m0 = p->m1 = 1; p->n_head_log2 = 1;
    p->u.hmx.g_br = hex_align_up(Br, 32); p->u.hmx.pipeline = p->n_kv_blocks >= 3 ? (keep ? 2 : 1) : 0;
    p->vtcm_size = hmx_fa_compute_vtcm_usage(1, D, D, Br, Bc, 1, p->u.hmx.pipeline != 0, true, p->u.hmx.pipeline == 2 ? kv : 0);
    p->u.hmx.row_buf_stride = hex_align_up(Bc * 2, 256) / 128; p->u.hmx.mask_buf_row_stride = hex_align_up(Bc * 2, 128) / 2; p->u.hmx.mask_broadcast = pad; p->u.hmx.div_G = init_fastdiv_values(1);
    p->src3_div2 = p->src3_div3 = p->broadcast_rk2 = p->broadcast_rk3 = p->broadcast_rv2 = p->broadcast_rv3 = init_fastdiv_values(1);
    const uint64_t c0 = hexagon_sim_read_pcycles();
    const int rc = op_flash_attn_ext(&octx);
    const uint64_t c1 = hexagon_sim_read_pcycles();
    float * s = malloc(REAL * 4); double ee = 0, oo = 0, yo = 0;
    for (int i = 0; i < NQ; i += 5) {
        float m = -1e30f, sum = 0;
        for (int c = 0; c < REAL; c++) { float x = 0; for (int j = 0; j < D; j++) x += q[i * D + j] * (float) k[c * D + j]; s[c] = x * p->scale; if (s[c] > m) m = s[c]; }
        for (int c = 0; c < REAL; c++) sum += s[c] = expf(s[c] - m);
        for (int j = 0; j < D; j++) { float o = 0; for (int c = 0; c < REAL; c++) o += s[c] * v[c * D + j]; o /= sum; const float a = y[i * D + j] * div; ee += (a - o) * (a - o); oo += o * o; yo += a * o; }
    }
    const double rel = sqrt(ee / oo), size = yo / oo;
    printf("fatest: %s, values divided by %d, %s rows, %u by %u: rc %d size %.4f rel-err %.4f, %u cycles %s\n", pad ? "padded and masked" : "keys as they are", div, sharp ? "sharp" : "flat", (unsigned) Br, (unsigned) Bc, rc, size, rel, (unsigned) (c1 - c0), rc == HTP_STATUS_OK && rel < 0.01 ? "GOOD" : "OFF");
    return 0;
}

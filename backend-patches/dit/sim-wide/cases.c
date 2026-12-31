// Krea 2's mlp.down below v75: K 16,384, so an f32 row is 65,536 bytes. dit/107 takes such a product off the HMX while a LoRA is
// live; here the same product on the kernels the engine picks without the rule and with it. 64 rows, 64 columns.
#define K 16384
#define N 64
#define M 64
static struct htp_tensor * mxfp4(float * W) {
    static const float kv[16] = { 0, 1, 2, 3, 4, 6, 8, 12, 0, -1, -2, -3, -4, -6, -8, -12 };
    struct htp_tensor * w = tens(HTP_TYPE_MXFP4, K, N, 17, K / 32 * 17, (size_t) K * N / 32 * 17);
    for (int ct = 0; ct < N / 32; ct++) for (int kt = 0; kt < K / 32; kt++) {
        uint8_t * tile = (uint8_t *) (uintptr_t) w->data + ((size_t) ct * (K / 32) + kt) * 544;
        for (int r = 0; r < 32; r++) {
            tile[512 + r] = 121 + r % 4;
            for (int i = 0; i < 32; i++) {
                const int q = (int) ((frnd() + 1.0f) * 7.99f);
                tile[(i / 2) * 32 + r] |= (uint8_t) (i & 1 ? q << 4 : q);
                W[(size_t) (ct * 32 + r) * K + kt * 32 + i] = ldexpf(kv[q], 121 + r % 4 - 128);
            }
        }
    }
    return w;
}
int main(void) {
    SIM_ACQUIRE_HVX;
    uint32_t ssr;
    __asm__ volatile("%0 = ssr" : "=r"(ssr));
    ssr |= (1u << 26);
    __asm__ volatile("ssr = %0; isync" : : "r"(ssr));
    const uint32_t vb = __rdcfg(__vtcm_base) << 16; sim_vb = vb;
    const uint64_t e = ((uint64_t) ((3u << 30) | (vb >> 12)) << 32) | (15u << 28) | (6u << 24) | ((vb >> 12) << 1) | 64;
    __asm__ volatile("tlbw(%0, %1); isync" : : "r"(e), "r"(40));  // one 16 MB page
    // 1 fp16 HMX, 2 INT8 HMX, 3 HVX (the rule); 4, 5: 1 and 2 with the copy from before dit/177; 6, 7: a LoRA's fp16 half, HMX and HVX
    const int kind = CASE == 4 ? 1 : CASE == 5 ? 2 : CASE; OLD = CASE == 4 || CASE == 5;
    const bool f16 = kind >= 6, hvx = kind == 3 || kind == 7, i8 = kind == 2;
    const int T = hvx ? 1 : 3;  // the bench runs the threads one after another, and the HVX path has a barrier between them
    ctx.n_threads = T; ctx.n_threads_div = init_fastdiv_values(T); ctx.vtcm_base = (uint8_t *) vb; ctx.vtcm_size = (kind == 3 || f16 ? 8u : 4u) << 20; ctx.mdev.count = 1;
    float * W = calloc((size_t) K * N, 4);
    struct htp_tensor * w;
    if (f16) { w = tens(HTP_TYPE_F16, K, N, 2, K * 2, (size_t) K * N * 2); for (int i = 0; i < K * N; i++) { const uint16_t h = f2h(frnd() * 0.05f); ((uint16_t *) (uintptr_t) w->data)[i] = h; W[i] = h2f(h); } }
    else w = mxfp4(W);
    struct htp_tensor * x = tens(HTP_TYPE_F32, K, M, 4, K * 4, (size_t) K * M * 4), * dst = tens(HTP_TYPE_F32, N, M, 4, N * 4, (size_t) N * M * 4);
    float * X = (float *) (uintptr_t) x->data; const float * Y = (const float *) (uintptr_t) dst->data;
    for (int i = 0; i < K * M; i++) X[i] = h2f(f2h(frnd() * (1.0f + i % 3)));
    struct htp_ops_context o; memset(&o, 0, sizeof(o));
    o.ctx = &ctx; o.op = HTP_OP_MUL_MAT; o.n_threads = T; o.n_threads_div = ctx.n_threads_div; o.src[0] = w; o.src[1] = x; o.dst = dst;
    struct htp_mm_kernel_params * kp = (struct htp_mm_kernel_params *) o.kernel_params;
    const uint32_t ats = htp_mm_get_weight_aligned_tile_size(w->type);
    kp->n_threads = T; kp->tile_size = htp_mm_get_weight_tile_size(w->type); kp->aligned_tile_size = ats; kp->div_ne00_padded = init_fastdiv_values(K);
    if (hvx) {
        kp->kernel_type = f16 ? HTP_MM_KERNEL_HVX_F16_F16_VTCM : HTP_MM_KERNEL_HVX_QUANT_ROW_FLAT; kp->n_prefetch = f16 ? 2 : 16;
        kp->src1_row_size = htp_mm_q8_0_flat_row_size(K);
        const int rows[4] = { 1, 64, 1024, 4096 };
        for (int t = 1; t <= 4 && !f16; t += 3) for (int q = 0; q < 4; q++) {  // the host's two layouts of this path, tiled first; over the VTCM, the product goes to the CPU
            struct htp_mm_hvx_vtcm_layout a, b;
            htp_mm_hvx_vtcm_layout_build(&a, HTP_MM_KERNEL_HVX_QUANT_ROW, w->type, K, rows[q], t, dst->nb[1], w->nb[1], x->nb[1], 0, 2, false, false);
            htp_mm_hvx_vtcm_layout_build(&b, HTP_MM_KERNEL_HVX_QUANT_ROW_FLAT, w->type, K, rows[q], t, dst->nb[1], w->nb[1], x->nb[1], 0, 16, false, false);
            printf("room: %d rows, %d threads on HVX need %u KB of VTCM tiled, %u KB flat\n", rows[q], t, (unsigned) (a.total_bytes >> 10), (unsigned) (b.total_bytes >> 10));
        }
    } else if (i8) {
        uint32_t mc = 0, nc = 0; bool pipe = false; size_t total = 0;
        if (!htp_mm_w8a8_solve(K, M, N, ats, T, ctx.vtcm_size, &mc, &nc, &pipe, &total)) { printf("solve FAILED\n"); return 1; }
        kp->kernel_type = HTP_MM_KERNEL_HMX_W8A8_2D; kp->n_hmx = 1; kp->pipeline = pipe; kp->m_chunk = mc; kp->n_chunk = nc; kp->n_act_threads = T; kp->vtcm_size = total;
        kp->div_n_act_threads = init_fastdiv_values(T);
    } else {
        size_t mc = 0, nc = 0, total = 0; int at = 0; const bool pipe = htp_mm_hmx_pipeline(M);
        if (!htp_mm_hmx_solve_2d_params(w->type, K, 0, N, M, M, T, pipe, false, ats, ctx.vtcm_size, &mc, &nc, &at, &total)) { printf("solve FAILED\n"); return 1; }
        kp->kernel_type = HTP_MM_KERNEL_HMX_2D; kp->n_hmx = 1; kp->pipeline = pipe; kp->m_chunk = mc; kp->n_chunk = nc; kp->n_act_threads = at; kp->vtcm_size = total;
        kp->div_n_act_threads = init_fastdiv_values(at);
    }
    memset(ctx.vtcm_base, 0x5a, ctx.vtcm_size);
    sim_w = sim_r = sim_wide = sim_empty = 0; sim_dma = 0;
    const unsigned long long t0 = hexagon_sim_read_pcycles();
    const int rc = op_matmul(&o);
    const unsigned long long t = hexagon_sim_read_pcycles() - t0;
    float e2 = 0, r2 = 0;
    for (int m = 0; m < M; m++) for (int n = 0; n < N; n++) {
        float ref = 0; const float * a = W + (size_t) n * K, * b = X + (size_t) m * K;
        for (int k = 0; k < K; k++) ref += a[k] * b[k];
        const float d = Y[m * N + n] - ref; e2 += d * d; r2 += ref * ref;
    }
    const float rel = sqrtf(e2 / r2);
    const bool ok = rc == HTP_STATUS_OK && rel < (i8 || (hvx && !f16) ? 0.015f : 0.004f) && sim_empty == 0;
    printf("wide v%d case %d %s %s%s: rc %d rel-err %.5f, mc %d nc %d vtcm %d KB, wide copies %u, pops of an empty queue %u, cycles %llu and %llu of stand-in DMA %s\n", __HVX_ARCH__, CASE,
           f16 ? "f16" : "mxfp4", hvx ? "HVX" : i8 ? "INT8 HMX" : "fp16 HMX", OLD ? ", copy before 177" : "", rc, rel, (int) kp->m_chunk, (int) kp->n_chunk, (int) kp->vtcm_size >> 10, sim_wide, sim_empty, t - sim_dma, sim_dma, ok ? "ok" : "WRONG");
    return !ok;
}

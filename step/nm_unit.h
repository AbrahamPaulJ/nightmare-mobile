// What the HTP's matrix unit makes of a product, imitated on a processor, to see a whole stage as such a chip would draw it. Test builds only.
// NM_UNIT=zeros : every product and attention that would run on the 16-bit unit comes back as zeros, as on a chip whose unit fails its self-test that way.
// NM_UNIT=i8    : the 8-bit unit alone. Products with Q8_0 weights as in hmx-mm-w8a8-kernels.h (rows turned by a signed Hadamard of 32, one scale a row and
//                 2048 inputs, weights with one scale an output and 2048 inputs, sums kept to 16 bits), attention as in flash-attn-w8a8.c. All else as it was.
#include <pthread.h>
typedef struct { const void * data; int64_t k, n; uint64_t mark; int groups; int8_t * w; float * scale; int * p; int ready; } nm_unit_entry;
static nm_unit_entry nm_unit_all[4096];
static int nm_unit_count = 0;
int nm_unit_off = 0;   // set by the program for a stage that runs on the processor on a phone too
static nm_unit_entry * nm_unit_cur;
static const int8_t nm_unit_sign[32] = {1,1,1,-1,1,1,-1,1,1,1,1,-1,-1,-1,1,-1,1,1,1,-1,1,1,-1,1,-1,-1,-1,1,1,1,-1,1};

static int nm_unit_mode(void) {
    static int mode = -1;
    if (mode < 0) { const char * e = getenv("NM_UNIT"); mode = !e ? 0 : !strcmp(e, "zeros") ? 1 : !strcmp(e, "i8") ? 2 : 0; }
    return nm_unit_off ? 0 : mode;
}
static inline float nm_unit_half(float x) { return GGML_FP16_TO_FP32(GGML_FP32_TO_FP16(x)); }
static inline void nm_unit_turn(float * x) {
    for (int i = 0; i < 32; ++i) x[i] *= nm_unit_sign[i];
    for (int b = 1; b < 32; b *= 2) for (int i = 0; i < 32; i += 2 * b) for (int j = i; j < i + b; ++j) { const float a = x[j], c = x[j + b]; x[j] = a + c; x[j + b] = a - c; }
}
static inline int nm_unit_clamp(float x) { const int v = (int) floorf(x + 0.5f); return v > 127 ? 127 : v < -127 ? -127 : v; }
static int nm_unit_p(int64_t l1) { int p = 0; while (((l1 << 7) >> (p + 15)) > 0) ++p; return p; }   // the sum, shifted by p, fits 16 bits

static bool nm_unit_takes(const struct ggml_tensor * w, const struct ggml_tensor * x) {
    return w->type == GGML_TYPE_Q8_0 && x->type == GGML_TYPE_F32 && w->ne[2] * w->ne[3] == 1 && x->ne[2] * x->ne[3] == 1 && w->ne[0] % 64 == 0 && w->ne[1] % 32 == 0 && x->ne[1] > 4;
}

static bool nm_unit_mul_mat(const struct ggml_compute_params * params, struct ggml_tensor * dst) {
    const struct ggml_tensor * w = dst->src[0], * x = dst->src[1];
    const int mode = nm_unit_mode(), ith = params->ith, nth = params->nth;
    if (mode == 1 && ggml_nrows(x) > 4 && (w->type == GGML_TYPE_Q8_0 || w->type == GGML_TYPE_F16)) {
        ggml_barrier(params->threadpool);
        if (ith == 0) memset(dst->data, 0, ggml_nbytes(dst));
        ggml_barrier(params->threadpool);
        return true;
    }
    if (mode != 2 || !nm_unit_takes(w, x)) return false;
    static long long took = 0; if (ith == 0 && (++took == 1 || took % 2000 == 0)) fprintf(stderr, "NM_UNIT: %lld products on the 8-bit unit\n", took);
    const int64_t k = w->ne[0], n = w->ne[1], m = x->ne[1], groups = (k + 2047) / 2048;
    GGML_ASSERT(params->wsize >= (size_t) (m * (k + groups * 4)));
    if (ith == 0) {
        uint64_t mark = 1469598103934665603ull;   // a later stage's model may lie where the first one's did
        const uint8_t * b = (const uint8_t *) w->data; const size_t bytes = ggml_nbytes(w);
        for (size_t i = 0; i < 4096 && i < bytes; ++i) mark = (mark ^ b[i] ^ ((uint64_t) b[bytes - 1 - i] << 8)) * 1099511628211ull;
        nm_unit_cur = NULL;
        for (int i = 0; i < nm_unit_count; ++i) if (nm_unit_all[i].data == w->data) nm_unit_cur = &nm_unit_all[i];
        if (!nm_unit_cur) { GGML_ASSERT(nm_unit_count < 4096); nm_unit_cur = &nm_unit_all[nm_unit_count++]; }
        nm_unit_entry * e = nm_unit_cur;
        if (!e->ready || e->mark != mark || e->k != k || e->n != n) {
            free(e->w); free(e->scale); free(e->p);
            *e = (nm_unit_entry) { w->data, k, n, mark, (int) groups, malloc(k * n), malloc(n * groups * sizeof(float)), malloc(n * groups * sizeof(int)), 0 };
            GGML_ASSERT(e->w && e->scale && e->p);
        }
    }
    ggml_barrier(params->threadpool);
    nm_unit_entry * e = nm_unit_cur;
    if (!e->ready) {
        for (int64_t c = ith; c < n; c += nth) {
            const block_q8_0 * b = (const block_q8_0 *) ((const char *) w->data + c * w->nb[1]);
            for (int64_t g = 0; g < groups; ++g) {
                const int64_t b0 = g * 64, b1 = MIN(b0 + 64, k / 32);
                float mx = 0; int64_t l1 = 0;
                for (int64_t i = b0; i < b1; ++i) mx = MAX(mx, fabsf(GGML_FP16_TO_FP32(b[i].d)));
                for (int64_t i = b0; i < b1; ++i) {
                    const float s = mx > 1e-30f ? floorf(GGML_FP16_TO_FP32(b[i].d) * 127.0f / mx + 0.5f) : 0.0f;
                    float t[32];
                    for (int j = 0; j < 32; ++j) t[j] = floorf(b[i].qs[j] * s / 16.0f + 0.5f);
                    nm_unit_turn(t);
                    for (int j = 0; j < 32; ++j) { const int v = nm_unit_clamp(t[j] / 64.0f); e->w[c * k + i * 32 + j] = (int8_t) v; l1 += abs(v); }
                }
                e->scale[c * groups + g] = mx * 32.0f / 127.0f;
                e->p[c * groups + g] = nm_unit_p(l1);
            }
        }
    }
    int8_t * act = (int8_t *) params->wdata; float * as = (float *) (act + m * k);
    if ((m * k) % 4) as = (float *) ((uintptr_t) (as + 1) & ~(uintptr_t) 3);
    for (int64_t r = ith; r < m; r += nth) {
        const float * from = (const float *) ((const char *) x->data + r * x->nb[1]);
        for (int64_t g = 0; g < groups; ++g) {
            const int64_t k0 = g * 2048, k1 = MIN(k0 + 2048, k);
            float t[2048], mx = 0;
            memcpy(t, from + k0, (k1 - k0) * sizeof(float));
            for (int64_t i = 0; i < k1 - k0; i += 32) nm_unit_turn(t + i);
            for (int64_t i = 0; i < k1 - k0; ++i) mx = MAX(mx, fabsf(t[i]));
            const float inv = mx > 1e-30f ? 127.0f / mx : 0.0f;
            for (int64_t i = 0; i < k1 - k0; ++i) act[r * k + k0 + i] = (int8_t) nm_unit_clamp(t[i] * inv);
            as[r * groups + g] = mx / 127.0f;
        }
    }
    ggml_barrier(params->threadpool);
    if (ith == 0) e->ready = 1;
    const int64_t c0 = n * ith / nth, c1 = n * (ith + 1) / nth;
    for (int64_t cc = c0; cc < c1; cc += 32) {
        for (int64_t r = 0; r < m; ++r) {
            float * to = (float *) ((char *) dst->data + r * dst->nb[1]);
            for (int64_t c = cc; c < MIN(cc + 32, c1); ++c) {
                float sum = 0;
                for (int64_t g = 0; g < groups; ++g) {
                    const int64_t k0 = g * 2048, k1 = MIN(k0 + 2048, k);
                    const int8_t * a = act + r * k, * b = e->w + c * k;
                    int32_t s = 0;
                    for (int64_t i = k0; i < k1; ++i) s += (int32_t) a[i] * b[i];
                    const int p = e->p[c * groups + g];
                    s = ((s + ((1 << p) >> 1)) >> p) * (1 << p);
                    sum += (float) s * e->scale[c * groups + g] * as[r * groups + g];
                }
                to[c] = sum;
            }
        }
    }
    ggml_barrier(params->threadpool);
    return true;
}

static bool nm_unit_attention(const struct ggml_compute_params * params, struct ggml_tensor * dst) {
    const struct ggml_tensor * q = dst->src[0], * k = dst->src[1], * v = dst->src[2];
    const int mode = nm_unit_mode(), ith = params->ith, nth = params->nth;
    if (mode == 0) return false;
    if (mode == 1) {
        ggml_barrier(params->threadpool);
        if (ith == 0) memset(dst->data, 0, ggml_nbytes(dst));
        ggml_barrier(params->threadpool);
        return true;
    }
    // ggml_hexagon_flash_attn_is_w8a8_eligible; whatever does not fit there runs on HVX, here as it always did
    if (dst->src[3] || q->type != GGML_TYPE_F32 || k->type != GGML_TYPE_F16 || v->type != GGML_TYPE_F16 || q->ne[2] != k->ne[2] || q->ne[3] != 1 || q->ne[0] % 64 || v->ne[0] % 64 || q->ne[1] < 5 || k->ne[1] > 32768) {
        static int said = 0; if (ith == 0 && !said++) fprintf(stderr, "NM_UNIT: an attention that the 8-bit unit does not take\n");
        return false;
    }
    const int64_t dk = q->ne[0], dv = v->ne[0], nq = q->ne[1], nk = k->ne[1], nh = q->ne[2];
    float scale; memcpy(&scale, dst->op_params, sizeof scale);
    int8_t * kq = malloc(nk * dk), * vq = malloc(nk * dv);
    float * ks = malloc(nk * 4), * vs = malloc(dv * 4), * vf = malloc(nk * dv * 4), * sc = malloc(nk * 4), * out = malloc(dv * 4), * vi = malloc(dv * 4);
    int * kp = malloc(nk * sizeof(int));
    GGML_ASSERT(kq && vq && ks && vs && vf && sc && out && vi && kp);
    for (int64_t h = ith; h < nh; h += nth) {
        for (int64_t i = 0; i < nk; ++i) {
            const ggml_fp16_t * p = (const ggml_fp16_t *) ((const char *) k->data + h * k->nb[2] + i * k->nb[1]);
            float mx = 0; int64_t l1 = 0;
            for (int64_t j = 0; j < dk; ++j) mx = MAX(mx, fabsf(GGML_FP16_TO_FP32(p[j])));
            const float inv = nm_unit_half(127.0f / MAX(mx, 0.004f));
            for (int64_t j = 0; j < dk; ++j) { const int a = nm_unit_clamp(GGML_FP16_TO_FP32(p[j]) * inv); kq[i * dk + j] = (int8_t) a; l1 += abs(a); }
            ks[i] = 1.0f / inv; kp[i] = nm_unit_p(l1);
        }
        for (int64_t j = 0; j < dv; ++j) vs[j] = 0;
        for (int64_t i = 0; i < nk; ++i) {
            const ggml_fp16_t * p = (const ggml_fp16_t *) ((const char *) v->data + h * v->nb[2] + i * v->nb[1]);
            for (int64_t j = 0; j < dv; ++j) { vf[i * dv + j] = GGML_FP16_TO_FP32(p[j]); vs[j] = MAX(vs[j], fabsf(vf[i * dv + j])); }
        }
        for (int64_t j = 0; j < dv; ++j) vi[j] = nm_unit_half(127.0f / MAX(vs[j], 0.004f));
        for (int64_t i = 0; i < nk; ++i) for (int64_t j = 0; j < dv; ++j) vf[i * dv + j] = (float) nm_unit_clamp(vf[i * dv + j] * vi[j]);
        for (int64_t r = 0; r < nq; ++r) {
            const float * p = (const float *) ((const char *) q->data + h * q->nb[2] + r * q->nb[1]);
            int8_t a[1024]; float mx = 0, top = -1e30f, big = 0, sum = 0;
            for (int64_t j = 0; j < dk; ++j) mx = MAX(mx, fabsf(p[j]));
            for (int64_t j = 0; j < dk; ++j) a[j] = (int8_t) nm_unit_clamp(mx > 1e-30f ? p[j] * 127.0f / mx : 0.0f);
            const float dq = mx / 127.0f * scale * 1.44269504f;
            for (int64_t i = 0; i < nk; ++i) {
                int32_t s = 0; const int8_t * b = kq + i * dk;
                for (int64_t j = 0; j < dk; ++j) s += (int32_t) a[j] * b[j];
                s = ((s + ((1 << kp[i]) >> 1)) >> kp[i]) * (1 << kp[i]);
                sc[i] = (float) s * dq * ks[i]; big = MAX(big, dq * ks[i] * (float) (1 << kp[i]));
            }
            int e = 0; while (e < 10 && big * (float) (2 << e) < 0.999f) ++e;   // scores in steps of 2^-e
            for (int64_t i = 0; i < nk; ++i) { sc[i] = floorf(sc[i] * (float) (1 << e) + 0.5f) / (float) (1 << e); top = MAX(top, sc[i]); }
            for (int64_t j = 0; j < dv; ++j) out[j] = 0;
            for (int64_t i = 0; i < nk; ++i) {
                const float z = sc[i] - top; if (z <= -16.0f) continue;
                const float w = floorf(exp2f(z) * 32768.0f); if (w <= 0) continue;
                sum += w; const float * b = vf + i * dv;
                for (int64_t j = 0; j < dv; ++j) out[j] += w * b[j];
            }
            float * to = (float *) ((char *) dst->data + r * dst->nb[2] + h * dst->nb[1]);
            for (int64_t j = 0; j < dv; ++j) to[j] = out[j] / (sum + 1e-9f) / vi[j];
        }
    }
    free(kq); free(vq); free(ks); free(vs); free(vf); free(sc); free(out); free(vi); free(kp);
    ggml_barrier(params->threadpool);
    return true;
}

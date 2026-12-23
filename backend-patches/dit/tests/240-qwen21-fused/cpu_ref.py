# test only: the CPU computes AND offers the head and SwiGLU forms of GGML_OP_MUL_MAT_EX, so a CPU render runs the fused graph
import re
p="ggml/src/ggml-cpu/binary-ops.cpp"; s=open(p).read()
a="void ggml_compute_forward_mul_mat_ex(const ggml_compute_params * params, ggml_tensor * dst) {\n"
assert s.count(a)==1
s=s.replace(a,'''static float mm_ex_test_dot(const float * a, const float * b, int64_t n) {
    float s[16] = {0};
    for (int64_t i = 0; i < n; i += 16) for (int j = 0; j < 16; ++j) s[j] += a[i + j]*b[i + j];
    float t = 0; for (float v : s) t += v; return t;
}
static bool mm_ex_test_ref(const ggml_compute_params * params, ggml_tensor * dst) {
    const int act = ggml_get_op_params_i32(dst, 4);
    const bool sw = act == GGML_MUL_MAT_EX_SWIGLU, plain = act == GGML_MUL_MAT_EX_HEADS, qk = act == GGML_MUL_MAT_EX_HEADS_QKNORM_PAIRS;
    if (!sw && !plain && !qk) return false;
    GGML_ASSERT(ggml_get_op_params_i32(dst, 0) == 0);
    static bool said[8]; if (!said[act] && params->ith == 0) { said[act] = true; fprintf(stderr, "MM_EX_TEST act %d runs\\n", act); }
    const ggml_tensor * w = dst->src[0], * x = dst->src[1], * norm = dst->src[2], * last = dst->src[9];
    const int64_t K = w->ne[0], N = w->ne[1], M = x->ne[1];
    auto xr = [&](int64_t m) { return (const float *) ((const char *) x->data + m*x->nb[1]); };
    std::vector<float> r(K), g(K);
    if (sw) {
        for (int64_t n = N*params->ith/params->nth; n < N*(params->ith + 1)/params->nth; ++n) {
            mm_ex_row_to_float(w, n, r.data()); mm_ex_row_to_float(last, n, g.data());
            for (int64_t m = 0; m < M; ++m) {
                const float u = mm_ex_test_dot(xr(m), r.data(), K), t = mm_ex_test_dot(xr(m), g.data(), K);
                ((float *) ((char *) dst->data + m*dst->nb[1]))[n] = u*t/(1.0f + expf(-t));
            }
        }
        return true;
    }
    const int64_t D = dst->ne[0], H = dst->ne[2]; const float eps = ggml_get_op_params_f32(dst, 5);
    std::vector<float> y(M*D);
    for (int64_t h = H*params->ith/params->nth; h < H*(params->ith + 1)/params->nth; ++h) {
        for (int64_t d = 0; d < D; ++d) {
            mm_ex_row_to_float(w, h*D + d, r.data());
            for (int64_t m = 0; m < M; ++m) y[m*D + d] = mm_ex_test_dot(xr(m), r.data(), K);
        }
        for (int64_t m = 0; m < M; ++m) {
            float * v = &y[m*D];
            if (qk) {
                float q = 0; for (int64_t d = 0; d < D; ++d) q += v[d]*v[d];
                q = 1.0f/sqrtf(q/D + eps);
                const float * nw = (const float *) norm->data, * th = (const float *) last->data + m*2*D;
                for (int64_t d = 0; d < D; ++d) v[d] *= q*nw[d];
                for (int64_t j = 0; j < D/2; ++j) {
                    const float a = v[2*j], b = v[2*j + 1];
                    v[2*j] = th[4*j]*a + th[4*j + 1]*b; v[2*j + 1] = th[4*j + 2]*a + th[4*j + 3]*b;
                }
            }
            char * o = (char *) dst->data + h*dst->nb[2] + m*dst->nb[1];
            if (dst->type == GGML_TYPE_F16) ggml_fp32_to_fp16_row(v, (ggml_fp16_t *) o, D); else memcpy(o, v, D*sizeof(float));
        }
    }
    return true;
}

'''+a+"    if (mm_ex_test_ref(params, dst)) return;\n")
open(p,"w").write(s)
p="ggml/src/ggml-cpu/ggml-cpu.cpp"; s=open(p).read()
s,n=re.subn(r'        case GGML_OP_MUL_MAT_EX:[^\n]*\n',"        case GGML_OP_MUL_MAT_EX: { const int a = ggml_get_op_params_i32(op, 4); return ggml_get_op_params_i32(op, 0) == 0 && (a == GGML_MUL_MAT_EX_SWIGLU || a == GGML_MUL_MAT_EX_HEADS || a == GGML_MUL_MAT_EX_HEADS_QKNORM_PAIRS); }\n",s,count=1); assert n==1
open(p,"w").write(s)

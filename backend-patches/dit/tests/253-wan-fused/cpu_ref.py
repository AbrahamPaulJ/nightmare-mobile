# test only: the CPU computes AND offers the forms of GGML_OP_MUL_MAT_EX that Wan's block takes (dit/252), so its fused graph runs here
import re
p="ggml/src/ggml-cpu/binary-ops.cpp"; s=open(p).read()
a="void ggml_compute_forward_mul_mat_ex(const ggml_compute_params * params, ggml_tensor * dst) {\n"
assert s.count(a)==1
s=s.replace(a,'''static bool mm_ex_test_ref(const ggml_compute_params * params, ggml_tensor * dst) {
    const int act = ggml_get_op_params_i32(dst, 4);
    const bool gelu = act == GGML_MUL_MAT_EX_GELU, plain = act == GGML_MUL_MAT_EX_HEADS, norm = act == GGML_MUL_MAT_EX_HEADS_ROWNORM, head = act == GGML_MUL_MAT_EX_HEADS_QKNORM_PAIRS;
    if (!gelu && !plain && !norm && !(head && !dst->src[9])) return false;
    GGML_ASSERT(ggml_get_op_params_i32(dst, 0) == 0);
    const ggml_tensor * w = dst->src[0], * x = dst->src[1], * b = head ? nullptr : dst->src[norm ? 3 : 2], * th = dst->src[9];
    const int64_t K = w->ne[0], N = w->ne[1], M = x->ne[1];
    std::vector<float> W(K*N), y(N);
    for (int64_t n = 0; n < N; ++n) mm_ex_row_to_float(w, n, &W[n*K]);
    for (int64_t m = M*params->ith/params->nth; m < M*(params->ith + 1)/params->nth; ++m) {
        const float * xv = (const float *) ((const char *) x->data + m*x->nb[1]);
        for (int64_t n = 0; n < N; ++n) {
            float t = b ? ((const float *) b->data)[n] : 0.0f;
            for (int64_t k = 0; k < K; ++k) t += xv[k]*W[n*K + k];
            y[n] = t;
        }
        if (gelu) {
            for (int64_t n = 0; n < N; ++n) ((float *) ((char *) dst->data + m*dst->nb[1]))[n] = 0.5f*y[n]*(1.0f + tanhf(0.79788456f*y[n]*(1.0f + 0.044715f*y[n]*y[n])));
            continue;
        }
        const int64_t D = dst->ne[0];
        if (norm) {
            float q = 0; for (float v : y) q += v*v;
            q = 1.0f/sqrtf(q/N + ggml_get_op_params_f32(dst, 5));
            for (int64_t n = 0; n < N; ++n) y[n] *= q*((const float *) dst->src[2]->data)[n];
            for (int64_t n = 0; th && n < N; n += 2) {
                const float * t = (const float *) th->data + m*2*D + n%D*2, a0 = y[n], a1 = y[n + 1];
                y[n] = t[0]*a0 + t[1]*a1; y[n + 1] = t[2]*a0 + t[3]*a1;
            }
        }
        for (int64_t h = 0; head && h < N/D; ++h) {
            float q = 0; for (int64_t i = 0; i < D; ++i) q += y[h*D + i]*y[h*D + i];
            q = 1.0f/sqrtf(q/D + ggml_get_op_params_f32(dst, 5));
            for (int64_t i = 0; i < D; ++i) y[h*D + i] *= q*((const float *) dst->src[2]->data)[i];
        }
        for (int64_t h = 0; h < N/D; ++h) {
            char * o = (char *) dst->data + h*dst->nb[2] + m*dst->nb[1];
            if (dst->type == GGML_TYPE_F16) ggml_fp32_to_fp16_row(&y[h*D], (ggml_fp16_t *) o, D); else memcpy(o, &y[h*D], D*sizeof(float));
        }
    }
    return true;
}

'''+a+"    if (mm_ex_test_ref(params, dst)) return;\n")
open(p,"w").write(s)
p="ggml/src/ggml-cpu/ggml-cpu.cpp"; s=open(p).read()
s,n=re.subn(r'        case GGML_OP_MUL_MAT_EX:[^\n]*\n',"        case GGML_OP_MUL_MAT_EX: { const int a = ggml_get_op_params_i32(op, 4); return ggml_get_op_params_i32(op, 0) == 0 && op->src[1]->ne[1] > 32 && (a == GGML_MUL_MAT_EX_GELU || a == GGML_MUL_MAT_EX_HEADS || a == GGML_MUL_MAT_EX_HEADS_ROWNORM || (a == GGML_MUL_MAT_EX_HEADS_QKNORM_PAIRS && !op->src[9])); }\n",s,count=1); assert n==1
open(p,"w").write(s)

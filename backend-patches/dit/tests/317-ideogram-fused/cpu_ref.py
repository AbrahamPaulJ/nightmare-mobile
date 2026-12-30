# test only, after 240's cpu_ref.py (and 285's and 293's): the CPU also computes and offers the heads rotated on their split halves (act HEADS_QKNORM), and heads with LoRAs
p = "ggml/src/ggml-cpu/binary-ops.cpp"; s = open(p).read()
def put(a, b):
    global s; assert s.count(a) == 1, (s.count(a), a); s = s.replace(a, b)
if "mm_ex_test_scale" not in s:
    put("            if (qk) {\n", "            const float mm_ex_test_scale = plain ? ggml_get_op_params_f32(dst, 6) : 0.0f;\n            if (mm_ex_test_scale != 0.0f) for (int64_t d = 0; d < D; ++d) v[d] *= mm_ex_test_scale;\n            if (qk) {\n")
if "mm_ex_test_z" not in s:
    put(" act == GGML_MUL_MAT_EX_HEADS_QKNORM_PAIRS;", " act == GGML_MUL_MAT_EX_HEADS_QKNORM_PAIRS || act == GGML_MUL_MAT_EX_HEADS_QKNORM;")
    put("    GGML_ASSERT(ggml_get_op_params_i32(dst, 0) == 0);\n", "    const int n_lora = ggml_get_op_params_i32(dst, 0); GGML_ASSERT(!sw || n_lora == 0);\n")
    put("    std::vector<float> y(M*D);\n", """    std::vector<float> y(M*D);
    std::vector<std::vector<float>> mm_ex_test_z(n_lora);
    for (int l = 0; l < n_lora; ++l) {
        const ggml_tensor * down = dst->src[3 + 2*l]; const int64_t R = down->ne[1];
        mm_ex_test_z[l].resize(M*R);
        for (int64_t i = 0; i < R; ++i) {
            mm_ex_row_to_float(down, i, r.data());
            for (int64_t m = 0; m < M; ++m) mm_ex_test_z[l][m*R + i] = mm_ex_test_dot(xr(m), r.data(), K)*ggml_get_op_params_f32(dst, 1 + l);
        }
    }
""")
    put("y[m*D + d] = mm_ex_test_dot(xr(m), r.data(), K);\n", """y[m*D + d] = mm_ex_test_dot(xr(m), r.data(), K);
            for (int l = 0; l < n_lora; ++l) {
                const ggml_tensor * up = dst->src[4 + 2*l]; const int64_t R = up->ne[0];
                std::vector<float> u(R); mm_ex_row_to_float(up, h*D + d, u.data());
                for (int64_t m = 0; m < M; ++m) y[m*D + d] += mm_ex_test_dot(&mm_ex_test_z[l][m*R], u.data(), R);
            }
""")
    put("v[d] *= q*nw[d];\n", "v[d] *= q*nw[d];\n                if (act == GGML_MUL_MAT_EX_HEADS_QKNORM) { std::vector<float> u(v, v + D); for (int64_t j = 0; j < D/2; ++j) { v[2*j] = u[j]; v[2*j + 1] = u[j + D/2]; } }\n")
    open(p, "w").write(s)
    p = "ggml/src/ggml-cpu/ggml-cpu.cpp"; s = open(p).read()
    put("return ggml_get_op_params_i32(op, 0) == 0 && (a == GGML_MUL_MAT_EX_SWIGLU ||", "return (ggml_get_op_params_i32(op, 0) == 0 || a != GGML_MUL_MAT_EX_SWIGLU) && (a == GGML_MUL_MAT_EX_HEADS_QKNORM || a == GGML_MUL_MAT_EX_SWIGLU ||")
open(p, "w").write(s)

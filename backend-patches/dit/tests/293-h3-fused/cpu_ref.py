# test only, after 240's cpu_ref.py (and 285's scale, if it ran): the CPU also computes and offers dit/292's heads with the partial rope, and the plain heads' scale
p = "ggml/src/ggml-cpu/binary-ops.cpp"; s = open(p).read()
def put(a, b):
    global s; assert s.count(a) == 1, a; s = s.replace(a, b)
if "mm_ex_test_scale" not in s:
    put("            if (qk) {\n", "            const float mm_ex_test_scale = plain ? ggml_get_op_params_f32(dst, 6) : 0.0f;\n            if (mm_ex_test_scale != 0.0f) for (int64_t d = 0; d < D; ++d) v[d] *= mm_ex_test_scale;\n            if (qk) {\n")
if "QKNORM_PART" not in s:
    put("qk = act == GGML_MUL_MAT_EX_HEADS_QKNORM_PAIRS;", "part = act == GGML_MUL_MAT_EX_HEADS_QKNORM_PART, qk = part || act == GGML_MUL_MAT_EX_HEADS_QKNORM_PAIRS;")
    put("static bool said[8];", "static bool said[16];")
    put("v[d] *= q*nw[d];\n", "v[d] *= q*nw[d];\n                if (part) { float u[96]; for (int j = 0; j < 48; ++j) { u[2*j] = v[j]; u[2*j + 1] = v[j + 48]; } memcpy(v, u, sizeof(u)); }\n")
    open(p, "w").write(s)
    p = "ggml/src/ggml-cpu/ggml-cpu.cpp"; s = open(p).read()
    put("a == GGML_MUL_MAT_EX_HEADS_QKNORM_PAIRS)", "a == GGML_MUL_MAT_EX_HEADS_QKNORM_PAIRS || a == GGML_MUL_MAT_EX_HEADS_QKNORM_PART)")
open(p, "w").write(s)

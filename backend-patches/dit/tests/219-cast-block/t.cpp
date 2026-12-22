// dit/219: ggml_ext_cast_f32 of a block type (a LoHa or a .diff LoRA adds its delta to the weight in f32), computed on the CPU, against ggml's own
// dequantizer. Without the patch the graph aborts, in a child process here: exit code 1.
#include <math.h>
#include <stdio.h>
#include <string.h>
#include <sys/wait.h>
#include <unistd.h>
#include <vector>
#include "core/ggml_extend.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "ggml.h"

static int one_type(ggml_type type) {
    const int K = 64, N = 32;
    ggml_context* ctx = ggml_init({16 * 1024 * 1024, nullptr, false});
    ggml_tensor* one  = ggml_new_tensor_1d(ctx, GGML_TYPE_F32, 1);
    ggml_set_name(one, "ggml_runner_build_in_tensor:one");
    *(float*)one->data = 1.0f;
    std::vector<float> src(K * N), want(K * N);
    for (int i = 0; i < K * N; i++) src[i] = 0.1f * sinf((float)i);
    ggml_tensor* w = ggml_new_tensor_2d(ctx, type, K, N);
    if (type == GGML_TYPE_F32) memcpy(w->data, src.data(), src.size() * 4);
    else ggml_quantize_chunk(type, src.data(), w->data, 0, N, K, nullptr);
    if (type == GGML_TYPE_F32) want = src;
    else ggml_get_type_traits(type)->to_float(w->data, want.data(), K * N);
    ggml_backend_t cpu = ggml_backend_cpu_init();
    ggml_tensor* out   = ggml_ext_cast_f32(ctx, cpu, w);
    ggml_cgraph* gf    = ggml_new_graph(ctx);
    ggml_build_forward_expand(gf, out);
    ggml_graph_compute_with_ctx(ctx, gf, 2);
    if (out->type != GGML_TYPE_F32 || out->ne[0] != K || out->ne[1] != N) return 1;
    return memcmp(out->data, want.data(), want.size() * 4) != 0;
}

int main() {
    int bad = 0;
    for (ggml_type t : {GGML_TYPE_F32, GGML_TYPE_F16, GGML_TYPE_Q8_0, GGML_TYPE_Q4_0, GGML_TYPE_Q4_1}) {
        fflush(stdout);
        const pid_t p = fork();
        if (p == 0) _exit(one_type(t));
        int st = 0;
        waitpid(p, &st, 0);
        const bool ok = WIFEXITED(st) && WEXITSTATUS(st) == 0;
        printf("%s: %s\n", ggml_type_name(t), ok ? "ok" : WIFSIGNALED(st) ? "ABORTED" : "WRONG");
        // F32 and F16 worked before too: if they fail, the test itself is wrong
        if (!ok && (t == GGML_TYPE_F32 || t == GGML_TYPE_F16)) return 3;
        bad += !ok;
    }
    return bad ? 1 : 0;
}

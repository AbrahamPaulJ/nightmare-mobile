// dit/278: the engine's own Conv2d on a stand-in for the NPU's backend, which has a name, says which convolutions it runs, and computes nothing.
#include <cstdio>
#include <string>
#include "ggml-backend-impl.h"
#include "ggml-impl.h"
#include "model/common/ggml_block.hpp"

static bool can_run = true;  // the session has a matrix unit that runs convolutions: only then are the weights stored as tiles
static bool supports(ggml_backend_dev_t, const ggml_tensor* op) {
    if (op->op != GGML_OP_CONV_2D && op->op != GGML_OP_CONV_2D_BIAS) return true;
    return can_run && ggml_get_op_params_i32(op, 0) == 1 && op->src[0]->type == GGML_TYPE_F16 && op->src[0]->ne[2] % 32 == 0;
}
static std::string logged;
static void log_cb(sd_log_level_t level, const char* text, void*) { if (level == SD_LOG_ERROR && text) logged += text; }

int main() {
    sd_set_log_callback(log_cb, nullptr);
    ggml_backend_device dev{}; dev.iface.supports_op = supports;
    ggml_backend npu{}; npu.device = &dev; npu.iface.get_name = [](ggml_backend_t) { return "HTP0"; };
    ggml_context* g = ggml_init({64 << 20, nullptr, true}); int bad = 0;
    auto look = [&](const char* what, int k, int stride, int ic, bool bias, bool direct, bool runs, bool warns) {
        can_run = runs; logged.clear();
        GGMLRunnerContext ctx; ctx.backend = &npu; ctx.ggml_ctx = g; ctx.conv2d_direct_enabled = direct;
        Conv2d conv(ic, 64, {k, k}, {stride, stride}, {k / 2, k / 2}, {1, 1}, bias); conv.init(g, {}, "c");
        ggml_tensor* out = conv.forward(&ctx, ggml_new_tensor_4d(g, GGML_TYPE_F32, 40, 30, ic, 1));
        bool plain = false; for (ggml_tensor* t = out; t; t = t->src[0]) plain |= t->op == GGML_OP_MUL_MAT;
        const bool said = logged.find("will be wrong") != std::string::npos, ok = said == warns && plain == !direct;
        printf("  %s: %s, %s: %s\n", what, plain ? "a plain product" : "a convolution", said ? "warned" : "silent", ok ? "ok" : "WRONG"); bad += !ok;
    };
    // the line comes once a process, so the silent ones first
    look("1x1 without a bias, as in Wan's tiny decoder", 1, 1, 64, false, true, true, false);
    look("3x3 with a bias", 3, 1, 64, true, true, true, false);
    look("3x3 in steps of two, which the CPU computes", 3, 2, 64, false, true, true, false);
    look("a plain product, 48 inputs: never tiles", 1, 1, 48, false, false, true, false);
    look("a plain product, no matrix unit: no tiles", 1, 1, 64, false, false, false, false);
    look("a plain product over tiles", 1, 1, 64, false, false, true, true);
    printf("278: %s\n", bad ? "FAIL" : "PASS"); return bad ? 1 : 0;
}

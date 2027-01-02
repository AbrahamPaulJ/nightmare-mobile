#include <algorithm>
#include <atomic>
#include <cstdarg>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <string>
#include <vector>
#if !defined(__aarch64__)
#define __fp16 short  // only its size counts here
#endif
#include "ggml.h"
extern "C" {
#include "htp-ops.h"
#include "matmul-ops.h"
}

static int off_lines = 0;
#define GGML_LOG_INFO(...) (void) (off_lines++)
#undef GGML_ABORT
#define GGML_ABORT(...) do { printf("FAIL aborted: "); printf(__VA_ARGS__); exit(1); } while (0)
#define GGML_HEXAGON_TENSOR_REPACK 1u
struct ggml_backend_buffer { int usage; };
enum { GGML_BACKEND_BUFFER_USAGE_WEIGHTS_ = 1 };
#define GGML_BACKEND_BUFFER_USAGE_WEIGHTS GGML_BACKEND_BUFFER_USAGE_WEIGHTS_
static int ggml_backend_buffer_get_usage(ggml_backend_buffer * b) { return b->usage; }
static bool ggml_hexagon_is_tile_slice(const ggml_tensor *) { return true; }
// ggml's own three, so no library is needed
extern "C" int ggml_n_dims(const ggml_tensor * t) { for (int i = 3; i >= 1; --i) if (t->ne[i] > 1) return i + 1; return 1; }
extern "C" size_t ggml_nbytes(const ggml_tensor * t) { return t->ne[1] * t->nb[1]; }
struct htp_opnode {
    std::vector<const ggml_tensor *> in;
    std::vector<const ggml_tensor *> get_inputs() const { return in; }
    std::string op_name() const { return "op"; }
};
#include "keep.inc"

static ggml_backend_buffer weights_buffer{GGML_BACKEND_BUFFER_USAGE_WEIGHTS_};
struct Weight {  // loaded once: gone with its buffer, as a piece of the model is
    ggml_tensor t{};
    ggml_hexagon_tensor_extra * extra = new ggml_hexagon_tensor_extra();
    Weight(int64_t k, int64_t n) {
        t.type = GGML_TYPE_F8_E4M3;
        t.ne[0] = k; t.ne[1] = n; t.ne[2] = t.ne[3] = 1;
        t.nb[0] = 1; t.nb[1] = k; t.nb[2] = t.nb[3] = k * n;
        t.data = (void *) 0x10000;
        t.buffer = &weights_buffer;
        extra->flags = GGML_HEXAGON_TENSOR_REPACK;
        t.extra = extra;
    }
    Weight(int64_t k, int64_t n, const char * name) : Weight(k, n) {  // dit/336
        t.type = GGML_TYPE_Q8_0; t.nb[0] = 34; t.nb[1] = k / 32 * 34; t.nb[2] = t.nb[3] = t.nb[1] * n;
        snprintf(t.name, sizeof t.name, "%s", name);
    }
    ~Weight() { delete extra; }
};
static ggml_tensor rows_of(int64_t k, int64_t m) {
    ggml_tensor x{};
    x.type = GGML_TYPE_F32;
    x.ne[0] = k; x.ne[1] = m; x.ne[2] = x.ne[3] = 1;
    return x;
}
// 0: made anew, 1: stored, 2: fetched. The gate's half too, where there is one.
static int use(Weight & w, int64_t m, int opcode = HTP_OP_MUL_MAT_EX, Weight * gate = nullptr) {
    ggml_tensor x = rows_of(w.t.ne[0], m);
    htp_opnode node;
    node.in = {&w.t, &x};
    htp_op_desc o{};
    o.opcode = opcode;
    auto * kp = (htp_mm_kernel_params *) o.kernel_params;
    kp->kernel_type = HTP_MM_KERNEL_HMX_W8A8_2D;
    const uint32_t k = w.t.ne[0], n = w.t.ne[1] * (gate ? 2 : 1), ats = htp_mm_get_weight_aligned_tile_size(HTP_TYPE_F8_E4M3);
    if (opcode == HTP_OP_MUL_MAT_EX) {
        size_t mc = 0, nc = 0, v = 0;
        if (!htp_mm_ex_i8_solve(k, 0, n, 64, m, 6, ats, 8u << 20, &mc, &nc, &v)) { printf("no fit\n"); exit(3); }
        kp->m_chunk = mc;
    } else {
        uint32_t mc = 0, nc = 0; bool p = false; size_t v = 0;
        if (!htp_mm_w8a8_solve(k, m, n, ats, 6, 8u << 20, &mc, &nc, &p, &v)) { printf("no fit\n"); exit(3); }
        kp->m_chunk = mc;
    }
    if (gate) {
        node.in.resize(10, nullptr);
        node.in[9] = &gate->t;
        o.params[4] = GGML_MUL_MAT_EX_SWIGLU;
    }
    ggml_hexagon_keep_weights(node, o);
    return o.params[HTP_MM_W8A8_KEEP_MODE];
}

static int bad = 0;
static void is(const char * what, bool ok) { printf("%s %s\n", ok ? "ok  " : "FAIL", what); bad += !ok; }
static void fresh() { nm_keep_wasted = 0; off_lines = 0; nm_keep_allowed = true; }

// A picture of 4 steps: some weights stay in memory, the others are read again in every step. How many uses were not as they should be?
static int picture(int64_t m, int stay, int pieces) {
    std::vector<std::unique_ptr<Weight>> held, gone;
    int wrong = 0;
    for (int i = 0; i < stay; i++) held.push_back(std::make_unique<Weight>(3072, 9216));
    for (int step = 0; step < 4; step++) {
        for (auto & w : held) wrong += use(*w, m) != (step ? HTP_MM_W8A8_KEEP_FETCH : HTP_MM_W8A8_KEEP_STORE);
        for (int i = 0; i < pieces; i++) {
            gone.push_back(std::make_unique<Weight>(3072, 9216));
            wrong += use(*gone.back(), m) != HTP_MM_W8A8_KEEP_STORE;
        }
    }
    return wrong;  // the old pieces' records go with their buffers, at the picture's end
}

int main() {
    opt_w8a8 = 1;
    char s[200];
    fresh();
    for (int p = 1; p <= 4; p++) {
        const int wrong = picture(4608, 10, 14);
        snprintf(s, sizeof s, "picture %d in one process, weights in pieces, 4608 rows: all stored, those in memory fetched (%d not)", p, wrong);
        is(s, wrong == 0);
    }
    is("the engine never said that it stops", off_lines == 0);

    fresh();
    int stored = 0;
    for (int i = 0; i < 40; i++) { Weight w(3072, 9216); stored += use(w, 256) == HTP_MM_W8A8_KEEP_STORE; }
    snprintf(s, sizeof s, "one batch of rows, read again before a second use: storing only costs, so it stops after 16 (%d stored of 40)", stored);
    is(s, stored == 16);
    is("... and is said once", off_lines == 1);
    { Weight w(3072, 9216); is("... an op of several batches stores all the same", use(w, 4608) == HTP_MM_W8A8_KEEP_STORE); }

    fresh();
    nm_keep_wasted = 1000;
    for (int op : {HTP_OP_MUL_MAT, HTP_OP_MUL_MAT_ADD, HTP_OP_MUL_MAT_SEGMENTED, HTP_OP_MUL_MAT_EX}) {
        Weight a(3072, 9216), b(3072, 9216);
        snprintf(s, sizeof s, "op %d: several batches store, one does not", op);
        is(s, use(a, 4608, op) == HTP_MM_W8A8_KEEP_STORE && use(b, 256, op) == 0);
    }
    { Weight a(3840, 10240), b(3840, 10240); is("a gated pair: both halves are stored, then fetched", use(a, 4096, HTP_OP_MUL_MAT_EX, &b) == HTP_MM_W8A8_KEEP_STORE &&
        !a.extra->kept.empty() && !b.extra->kept.empty() && use(a, 4096, HTP_OP_MUL_MAT_EX, &b) == HTP_MM_W8A8_KEEP_FETCH); }

    fresh();
    nm_keep_allowed = false;
    { Weight w(3072, 9216); is("a LoRA merged into the weights (GGML_HEXAGON_W8A8_STORE=0): nothing is stored", use(w, 4608) == 0 && w.extra->kept.empty()); }
    fresh();
    const std::string b = "model.diffusion_model.net.blocks.3.";
    { Weight w(2048, 8192, (b + "mlp.layer1.weight").c_str()); is("Q8_0: nothing is kept unless GGML_HEXAGON_W8A8_KEEP=2", use(w, 4608) == 0 && w.extra->kept.empty() && ggml_hexagon_keep_tail_size(&w.t) == 0); }
#ifdef NO_336
    printf("left out of this list: dit/336\n");
#else
    opt_w8a8_keep = 2;
    for (const char * s1 : {"mlp.layer1.weight", "self_attn.q_proj.weight", "cross_attn.q_proj.weight", "cross_attn.output_proj.weight"}) {
        Weight w(2048, 2048, (b + s1).c_str());
        snprintf(s, sizeof s, "Q8_0, kept: %s is stored, then fetched, its room 1 in 109", s1);
        is(s, use(w, 4096) == HTP_MM_W8A8_KEEP_STORE && use(w, 4096) == HTP_MM_W8A8_KEEP_FETCH && ggml_hexagon_keep_tail_size(&w.t) == 2048 / 32 * 640);
    }
    for (const std::string & s1 : {b + "cross_attn.k_proj.weight", b + "cross_attn.v_proj.weight", std::string("model.diffusion_model.net.llm_adapter.blocks.0.self_attn.q_proj.weight"),
                                   std::string("model.diffusion_model.net.t_embedder.1.linear_1.weight"), std::string("text_encoders.llm.model.layers.0.mlp.up_proj.weight")}) {
        Weight w(2048, 2048, s1.c_str());
        snprintf(s, sizeof s, "Q8_0, read by text: %s stays as it was", s1.c_str());
        is(s, use(w, 512) == 0 && w.extra->kept.empty());
    }
    { Weight w(16384, 6144, "model.diffusion_model.blocks.3.mlp.down.weight"); is("Q8_0, 65,536 bytes a row (HVX below v75 with a LoRA): stays as it was", use(w, 4096) == 0 && w.extra->kept.empty()); }
    opt_w8a8_keep = 1;
#endif
#ifdef HAS_KEEPS  // dit/337: whose chunks does dit/331 leave alone?
    {
        Weight f(3072, 9216), q(2048, 8192, "model.diffusion_model.blocks.3.mlp.layer1.weight"), text(2048, 8192, "model.diffusion_model.blocks.3.cross_attn.k_proj.weight");
        ggml_tensor rows = f.t; rows.view_src = &f.t; rows.ne[1] = 4608;
        is("an fp8 weight and rows of it are kept", ggml_hexagon_keeps(&f.t) && ggml_hexagon_keeps(&rows));
        is("a Q8_0 weight is not, KEEP=1", !ggml_hexagon_keeps(&q.t));
        opt_w8a8_keep = 2;
        is("a Q8_0 weight of a block is, KEEP=2; one the text passes is not", ggml_hexagon_keeps(&q.t) && !ggml_hexagon_keeps(&text.t));
        opt_w8a8_keep = 0;
        is("none is, KEEP=0", !ggml_hexagon_keeps(&f.t) && !ggml_hexagon_keeps(&q.t));
        opt_w8a8_keep = 1;
    }
#elif defined(NO_337)
    printf("left out of this list: dit/337\n");
#else
    is("dit/337's rule is there", false);
#endif

    fresh();
    opt_w8a8_keep = 0;
    { Weight w(3072, 9216); is("GGML_HEXAGON_W8A8_KEEP=0: nothing is stored", use(w, 4608) == 0 && w.extra->kept.empty()); }
    return bad ? 1 : 0;
}

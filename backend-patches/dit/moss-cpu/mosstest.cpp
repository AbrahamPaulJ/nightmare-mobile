// dit/176 without a phone: one MOSS-Image block as sd.cpp builds it for a backend that takes MUL_MAT_EX (the rules of ggml-hexagon's
// ggml_hexagon_supported_mul_mat_ex, v79), computed on the CPU. The CPU backend has no heads and no weight scale in that op, so it and
// every plain product run as f32 loops here: fused and separate graphs then differ by rounding alone, and by anything wired wrong.
//   mosstest <layout: split|qkv> <weight: q4_0|q8_0|fp8|fp8row> <n_lora 0..4> <lora keys: parts|whole|q8|lokr> <refs 0|1|2> <out.bin>
//   refs 1: an edit's references (dit/047); 2: a kept reference the image reads (dit/280)
// Prints one line of op counts and, with DUMP=1, the graph. BAD=scale|part|slice breaks the fused op on purpose.
#include <csignal>
#include <sys/prctl.h>
#include <unistd.h>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <map>
#include <random>

#include "ggml-backend-impl.h"
#include "ggml-cpu.h"
#include "ggml-impl.h"
#include "model/adapter/lora.hpp"
#include "model/diffusion/moss_image.hpp"

static const int DIM = 256, FFN = 512, HD = 128, M = 70;
static std::mt19937 rng(7);
static float gauss(float s) { return std::normal_distribution<float>(0.f, s)(rng); }
static const char* bad() { const char* e = getenv("BAD"); return e ? e : ""; }

static std::vector<float> row_of(const ggml_tensor* t, int64_t r) {
    std::vector<float> v(t->ne[0]);
    const char* p = (const char*)t->data + r * t->nb[1];
    if (t->type == GGML_TYPE_F32) memcpy(v.data(), p, v.size() * 4);
    else ggml_get_type_traits(t->type)->to_float(p, v.data(), v.size());
    return v;
}

// y [M][N] = x w^T
static std::vector<float> product(const ggml_tensor* w, const std::vector<float>& x, int64_t m) {
    const int64_t K = w->ne[0], N = w->ne[1];
    std::vector<float> y(m * N);
    for (int64_t n = 0; n < N; n++) {
        auto r = row_of(w, n);
        for (int64_t i = 0; i < m; i++) {
            float s = 0;
            for (int64_t k = 0; k < K; k++) s += x[i * K + k] * r[k];
            y[i * N + n] = s;
        }
    }
    return y;
}
static std::vector<float> rows_of(const ggml_tensor* x) {
    std::vector<float> v;
    for (int64_t i = 0; i < x->ne[1]; i++) { auto r = row_of(x, i); v.insert(v.end(), r.begin(), r.end()); }
    return v;
}

struct Saved { ggml_tensor t; };
// ggml's GELU on the CPU is a table over f16
static float gelu_as_ggml(float x) {
    if (x <= -10.f) return 0.f;
    if (x >= 10.f) return x;
    x = ggml_fp16_to_fp32(ggml_fp32_to_fp16(x));
    return ggml_fp16_to_fp32(ggml_fp32_to_fp16(0.5f * x * (1.f + tanhf(0.79788456080286535587989211986876f * x * (1.f + 0.044715f * x * x)))));
}
static void run_plain(ggml_tensor* dst, int ith, int, void*) {
    if (ith) return;
    auto y = product(dst->src[0], rows_of(dst->src[1]), dst->src[1]->ne[1]);
    memcpy(dst->data, y.data(), y.size() * 4);
}
static void run_ex(ggml_tensor* dst, int ith, int, void* u) {
    if (ith) return;
    const ggml_tensor& o = ((Saved*)u)->t;
    const int n_lora = o.op_params[0], act = o.op_params[4];
    const ggml_tensor* w = o.src[0];
    const int64_t K = w->ne[0], N = w->ne[1], m = o.src[1]->ne[1];
    const bool qk = act == GGML_MUL_MAT_EX_HEADS_QKNORM || act == GGML_MUL_MAT_EX_HEADS_QKNORM_PAIRS;
    auto x = rows_of(o.src[1]);
    ggml_tensor wrong = *w;
    if (!strcmp(bad(), "slice") && w->view_src && w->view_offs) { wrong.data = (char*)wrong.data - 32 * w->nb[1]; }
    auto y = product(&wrong, x, m);
    const ggml_tensor* ws = act == 0 ? o.src[9] : o.op_params[7] ? o.src[3 + 2 * n_lora] : nullptr;
    if (ws && strcmp(bad(), "scale")) for (int64_t i = 0; i < m * N; i++) y[i] *= ((float*)ws->data)[ggml_nelements(ws) == 1 ? 0 : i % N];
    for (int l = 0; l < n_lora; l++) {
        float s; memcpy(&s, &o.op_params[1 + l], 4);
        auto z = product(o.src[3 + 2 * l], x, m);
        for (auto& f : z) f *= s;
        ggml_tensor up = *o.src[4 + 2 * l];
        if (!strcmp(bad(), "part") && l == 0 && act == GGML_MUL_MAT_EX_HEADS) { for (auto& f : z) f = -f; }  // V's LoRA, another sign
        auto d = product(&up, z, m);
        for (size_t i = 0; i < y.size(); i++) y[i] += d[i];
    }
    if (act == GGML_MUL_MAT_EX_NONE) {
        if (o.src[2]) for (int64_t i = 0; i < m * N; i++) y[i] += ((float*)o.src[2]->data)[i % N];
        memcpy(dst->data, y.data(), y.size() * 4);
    } else if (act == GGML_MUL_MAT_EX_GELU) {
        for (int64_t i = 0; i < m * N; i++) ((float*)dst->data)[i] = gelu_as_ggml(y[i]);
    } else if (act == GGML_MUL_MAT_EX_SWIGLU) {  // y is the up product; the gate's is src 9's, with its own scale
        auto g = product(o.src[9], x, m);
        const float gs = o.op_params[7] ? ((float*)o.src[4 + 2 * n_lora]->data)[0] : 1.f;
        for (int64_t i = 0; i < m * N; i++) {
            float a = y[i], b = g[i] * gs;
            if (!strcmp(bad(), "gate")) std::swap(a, b);
            ((float*)dst->data)[i] = a * b / (1 + expf(-b));
        }
    } else if (act == GGML_MUL_MAT_EX_SITU) {
        const int64_t H = N / 2;
        for (int64_t i = 0; i < m; i++) for (int64_t j = 0; j < H; j++) {
            const float v = y[i * N + j], g = y[i * N + H + j];
            ((float*)dst->data)[i * H + j] = 4 * tanhf(g / 4) / (1 + expf(-g)) * 25 * tanhf(v / 25);
        }
    } else {
        GGML_ASSERT(qk || act == GGML_MUL_MAT_EX_HEADS);
        const int64_t D = dst->ne[0];
        float eps; memcpy(&eps, &o.op_params[5], 4);
        for (int64_t i = 0; i < m; i++) for (int64_t h = 0; h < N / D; h++) {
            float* in = &y[i * N + h * D], out[256];
            if (qk) {
                const float *nw = (float*)o.src[2]->data, *t = (float*)o.src[9]->data + i * 2 * D;
                float q[256], s2 = 0;
                for (int j = 0; j < D; j++) s2 += in[j] * in[j];
                const float k = 1 / sqrtf(s2 / D + eps);
                for (int j = 0; j < D; j++) q[j] = in[j] * k * nw[j];
                for (int j = 0; j < D / 2; j++) {
                    const bool near = act == GGML_MUL_MAT_EX_HEADS_QKNORM_PAIRS;
                    const float a = near ? q[2 * j] : q[j], b = near ? q[2 * j + 1] : q[j + D / 2];
                    out[2 * j]     = a * t[4 * j] - b * t[4 * j + 2];
                    out[2 * j + 1] = a * t[4 * j + 2] + b * t[4 * j];
                }
            } else {
                float vs; memcpy(&vs, &o.op_params[6], 4);  // dit/164: V times a scale, to fit f16
                if (vs == 0 || !strcmp(bad(), "vscale")) vs = 1;
                for (int j = 0; j < D; j++) out[j] = in[j] * vs;
            }
            char* p = (char*)dst->data + h * dst->nb[2] + i * dst->nb[1];
            if (dst->type == GGML_TYPE_F16) ggml_fp32_to_fp16_row(out, (ggml_fp16_t*)p, D);
            else memcpy(p, out, D * 4);
        }
    }
}

static ggml_backend_dev_t cpu_dev;
static bool is_slice(const ggml_tensor* t) {
    const ggml_tensor* b = t->view_src;
    return b && !b->view_src && t->ne[0] == b->ne[0] && t->nb[1] == b->nb[1] && t->view_offs % (32 * b->nb[1]) == 0 && t->ne[1] % 32 == 0;
}
static bool supports(ggml_backend_dev_t, const ggml_tensor* op) {
    if (op->op != GGML_OP_MUL_MAT_EX) {
        if (op->op == GGML_OP_MUL_MAT && op->src[0]->type == GGML_TYPE_F8_E4M3) return true;  // as the NPU's, v79
        if (op->op == GGML_OP_GATED_RESIDUAL) return op->type == GGML_TYPE_F32;  // dit/335's with a norm too, as the NPU's
        return ggml_backend_dev_supports_op(cpu_dev, op);
    }
    if (getenv("NO_EX")) return false;  // an engine below v75
    const ggml_tensor *w = op->src[0], *x = op->src[1];
    const int act = op->op_params[4], n_lora = op->op_params[0];
    const bool f8 = w->type == GGML_TYPE_F8_E4M3, qk = act == 3 || act == 7, heads = act == 2 || qk;
    if (w->type != GGML_TYPE_Q4_0 && w->type != GGML_TYPE_Q8_0 && w->type != GGML_TYPE_F16 && w->type != GGML_TYPE_MXFP4 && !f8) return false;
    if (act != 0) {
        if (op->op_params[7]) for (int s = 0; s < (act == 6 ? 2 : 1); s++) {
            const ggml_tensor* t = op->src[3 + 2 * n_lora + s];
            if (!f8 || !t || t->type != GGML_TYPE_F32 || ggml_nelements(t) != 1) return false;
        }
        if ((act == 4 || act == 5 || act == 6) && op->src[2]) return false;
        if (act == 6) {
            const ggml_tensor* g = op->src[9];
            if (n_lora || !g || g->type != w->type || !ggml_are_same_shape(g, w) || (g->view_src && !is_slice(g))) return false;
        }
    } else if (op->src[9] && ggml_nelements(op->src[9]) != 1 && (!f8 || ggml_nelements(op->src[9]) != w->ne[1])) return false;
    if (x->type != GGML_TYPE_F32 || w->ne[0] % 32 || w->ne[1] % 32 || x->ne[1] <= 32 || x->ne[2] != 1 || (w->view_src && !is_slice(w))) return false;
    if (heads && (op->ne[0] % 64 || (act == 2 && op->type != GGML_TYPE_F16) || (qk && (!op->src[2] || !op->src[9])))) return false;
    for (int i = 0; i < n_lora; i++) {
        const ggml_tensor *d = op->src[3 + 2 * i], *u = op->src[4 + 2 * i];
        if (!ggml_is_contiguous(d) || !ggml_is_contiguous(u) || d->ne[0] != w->ne[0] || u->ne[1] != w->ne[1] || d->ne[1] != u->ne[0]) return false;
    }
    return true;
}

static void fill(ggml_tensor* t, float s, const ggml_tensor* scale) {  // rows of gaussians in t's own type
    for (int64_t r = 0; r < ggml_nrows(t); r++) {
        std::vector<float> v(t->ne[0]);
        const float sc = scale ? ((float*)scale->data)[ggml_nelements(scale) == 1 ? 0 : r] : 1.f;
        for (auto& f : v) f = gauss(s) / sc;
        void* p = (char*)t->data + r * t->nb[1];
        if (t->type == GGML_TYPE_F32) memcpy(p, v.data(), v.size() * 4);
        else if (t->type == GGML_TYPE_F8_E4M3) {
            for (size_t i = 0; i < v.size(); i++) {  // nearest of the 256 codes
                static std::vector<float> code;
                if (code.empty()) for (int c = 0; c < 256; c++) { uint8_t b = c; float f[1]; ggml_get_type_traits(t->type)->to_float(&b, f, 1); code.push_back(f[0]); }
                int best = 0;
                for (int c = 0; c < 256; c++) if (std::isfinite(code[c]) && fabsf(code[c] - v[i]) < fabsf(code[best] - v[i])) best = c;
                ((uint8_t*)p)[i] = best;
            }
        } else ggml_quantize_chunk(t->type, v.data(), p, 0, 1, t->ne[0], nullptr);
    }
}

static void compute_and_report(ggml_context* c, ggml_tensor* y, std::vector<std::shared_ptr<LoraModel>>& loras, const char* out) {
    ggml_cgraph* g = ggml_new_graph_custom(c, 8192, false);
    ggml_build_forward_expand(g, y);
    std::map<const ggml_tensor*, int> at;
    std::map<std::string, int> count;
    std::vector<std::unique_ptr<Saved>> saved;
    for (int i = 0; i < g->n_nodes; i++) {
        ggml_tensor* t = g->nodes[i];
        at[t] = i;
        std::string op = ggml_op_name(t->op);
        if (t->op == GGML_OP_MUL_MAT_EX) op += ":" + std::to_string(t->op_params[4]) + (t->op_params[7] || (!t->op_params[4] && t->src[9]) ? "s" : "") + "+" + std::to_string(t->op_params[0]);
        if (t->op == GGML_OP_GLU || t->op == GGML_OP_UNARY) op = ggml_op_desc(t);
        if (t->op != GGML_OP_RESHAPE && t->op != GGML_OP_VIEW && t->op != GGML_OP_PERMUTE) count[op]++;
        if (getenv("DUMP")) {
            printf("%d %s %s [%ld %ld %ld %ld] off %zu p", i, op.c_str(), ggml_type_name(t->type), (long)t->ne[0], (long)t->ne[1], (long)t->ne[2], (long)t->ne[3], t->view_offs);
            for (int k = 0; k < GGML_MAX_OP_PARAMS / 4; k++) printf(" %x", t->op_params[k]);
            for (int k = 0; k < GGML_MAX_SRC; k++) if (t->src[k]) { auto f = at.find(t->src[k]); if (f != at.end()) printf(" #%d", f->second); else printf(" %s[%ld,%ld]%s", t->src[k]->name, (long)t->src[k]->ne[0], (long)t->src[k]->ne[1], ggml_type_name(t->src[k]->type)); } else printf(" -");
            printf("\n");
        }
    }
    for (int i = 0; i < g->n_nodes; i++) {
        ggml_tensor* t = g->nodes[i];
        const bool ex = t->op == GGML_OP_MUL_MAT_EX, mm = t->op == GGML_OP_MUL_MAT && t->src[1]->ne[2] == 1 && t->src[1]->type == GGML_TYPE_F32;
        if (!ex && !mm) continue;
        saved.emplace_back(new Saved{*t});
        ggml_custom_op_params p = {ex ? run_ex : run_plain, 1, saved.back().get()};
        t->op = GGML_OP_CUSTOM;
        memset(t->op_params, 0, sizeof(t->op_params));
        memcpy(t->op_params, &p, sizeof(p));
    }
    ggml_graph_compute_with_ctx(c, g, 4);
    FILE* f = fopen(out, "wb");
    fwrite(y->data, 4, ggml_nelements(y), f);
    fclose(f);
    size_t applied = 0, all = 0;
    for (auto& l : loras) { applied += l->applied_lora_tensors.size(); all += l->lora_tensors.size(); }
    for (auto& [n, k] : count) printf("%s=%d ", n.c_str(), k);
    printf("| lora %zu/%zu\n", applied, all);
    loras.clear();
}

// A crash leaves with its number, never with a memory dump (WSL writes those to C: whatever ulimit says, 9.5 GB on 2026-12-23).
static void no_dumps() {
    prctl(PR_SET_DUMPABLE, 0);
    for (int s : {SIGABRT, SIGSEGV, SIGBUS, SIGFPE, SIGILL}) signal(s, [](int n) { _exit(128 + n); });
}

int main(int argc, char** argv) {
    no_dumps();
    GGML_ASSERT(argc == 7);
    const bool split = !strcmp(argv[1], "split"), rowscale = !strcmp(argv[2], "fp8row"), fp8 = !strncmp(argv[2], "fp8", 3);
    const int refs = atoi(argv[5]);
    const ggml_type wt = fp8 ? GGML_TYPE_F8_E4M3 : !strcmp(argv[2], "q8_0") ? GGML_TYPE_Q8_0 : GGML_TYPE_Q4_0;
    const int n_lora = atoi(argv[3]);
    const std::string keys = argv[4];
    ggml_backend_t cpu = ggml_backend_cpu_init();
    cpu_dev = cpu->device;
    ggml_backend_device dev = *cpu_dev;
    dev.iface.supports_op = supports;
    ggml_backend npu = *cpu;
    npu.device = &dev;

    MOSSImage::MOSSImageConfig cfg;
    cfg.dim = DIM; cfg.ffn_dim = FFN; cfg.head_dim = HD; cfg.split_qkv = split;
    ggml_init_params ip = {size_t(512) << 20, nullptr, false};
    ggml_context* pc = ggml_init(ip);
    ggml_context* c  = ggml_init(ip);

    const std::string pre = "model.diffusion_model.layers.0";
    String2TensorStorage map;
    std::vector<std::pair<std::string, std::pair<int, int>>> lin = {{"proj.o", {DIM, DIM}}, {"proj.ffn_up_gate", {DIM, 2 * FFN}}, {"proj.ffn_down", {FFN, DIM}}};
    if (split) for (auto n : {"proj.q", "proj.k", "proj.v"}) lin.push_back({n, {DIM, DIM}});
    else lin.push_back({"proj.qkv", {DIM, 3 * DIM}});
    for (auto& [n, s] : lin) {
        TensorStorage t; t.name = pre + "." + n + ".weight"; t.type = wt; t.n_dims = 2; t.ne[0] = s.first; t.ne[1] = s.second;
        map[t.name] = t;
        if (fp8) { TensorStorage q; q.name = pre + "." + n + ".weight_scale"; q.type = GGML_TYPE_F32; q.n_dims = 1; q.ne[0] = rowscale ? s.second : 1; map[q.name] = q; }
    }
    MOSSImage::Block block(cfg);
    block.init(pc, map, pre);
    std::map<std::string, ggml_tensor*> params;
    block.get_param_tensors(params, pre);
    std::set<std::string> names;
    for (auto& [n, t] : params) {
        names.insert(n);
        if (ends_with(n, "weight_scale")) for (int64_t i = 0; i < ggml_nelements(t); i++) ((float*)t->data)[i] = 0.0011f * (1 + (i % 5) * 0.2f);
    }
    for (auto& [n, t] : params) {
        if (ends_with(n, "weight_scale")) continue;
        if (contains(n, "norm")) { for (int64_t i = 0; i < t->ne[0]; i++) ((float*)t->data)[i] = 1 + gauss(0.2f); continue; }
        auto ws = params.find(n + "_scale");
        fill(t, 0.06f, ws == params.end() ? nullptr : ws->second);
    }

    std::vector<std::shared_ptr<LoraModel>> loras;
    static const int ranks[4] = {128, 32, 16, 32};
    static const ggml_type types[4] = {GGML_TYPE_F32, GGML_TYPE_BF16, GGML_TYPE_F16, GGML_TYPE_F32};
    for (int l = 0; l < n_lora; l++) {
        auto lm = std::make_shared<LoraModel>("l" + std::to_string(l), cpu, cpu, nullptr, 0, VERSION_MOSS_IMAGE);
        lm->multiplier = l == 0 ? 1.f : 0.8f;
        const int R = keys == "q8" ? 64 : ranks[l];
        const ggml_type ty = keys == "q8" ? GGML_TYPE_Q8_0 : types[l];
        auto add = [&](const std::string& n, int K, int N) {
            if (keys == "lokr" && l == 0) {
                for (auto [s, a, b] : {std::tuple{".lokr_w1", 8, 8}, std::tuple{".lokr_w2", K / 8, N / 8}}) {
                    auto t = ggml_new_tensor_2d(pc, GGML_TYPE_F32, a, b); fill(t, 0.05f, nullptr); lm->lora_tensors["lora." + n + s] = t;
                }
                return;
            }
            auto d = ggml_new_tensor_2d(pc, ty, K, R), u = ggml_new_tensor_2d(pc, ty, R, N);
            fill(d, 0.05f, nullptr); fill(u, 0.05f, nullptr);
            lm->lora_tensors["lora." + n + ".lora_down"] = d;
            lm->lora_tensors["lora." + n + ".lora_up"]   = u;
            if (l) {
                auto a = ggml_new_tensor_1d(pc, GGML_TYPE_F32, 1); ((float*)a->data)[0] = R * 0.5f;
                lm->lora_tensors["lora." + n + ".alpha"] = a; lm->scalar_values[a] = R * 0.5f;
            }
        };
        for (auto& [n, s] : lin) if (n != "proj.qkv" || keys == "whole" || keys == "lokr") add(pre + "." + n + ".weight", s.first, s.second);
        if (!split && keys != "whole" && keys != "lokr") for (auto n : {".proj.q", ".proj.k", ".proj.v"}) add(pre + n + ".weight", DIM, DIM);
        lm->preprocess_lora_tensors(names);
        loras.push_back(lm);
    }

    GGMLRunnerContext ctx;
    ctx.backend = &npu; ctx.ggml_ctx = c; ctx.flash_attn_enabled = true;
    if (n_lora) ctx.weight_adapter = std::make_shared<MultiLoraAdapter>(loras);
    auto x = ggml_new_tensor_3d(c, GGML_TYPE_F32, DIM, M, 1), mod = ggml_new_tensor_2d(c, GGML_TYPE_F32, 6 * DIM, 1);
    for (int i = 0; i < DIM * M; i++) ((float*)x->data)[i] = gauss(1.f);
    for (int i = 0; i < 6 * DIM; i++) ((float*)mod->data)[i] = gauss(0.3f);
    std::vector<std::vector<float>> ids;
    for (int i = 0; i < M; i++) ids.push_back({0.f, float(i % 3), float(i / 10), float(i % 10)});
    auto pd = Rope::embed_nd(ids, 1, 10000.f, std::vector<int>(4, HD / 4));
    auto pe = ggml_new_tensor_4d(c, GGML_TYPE_F32, 2, 2, HD / 2, M);
    memcpy(pe->data, pd.data(), pd.size() * 4);
    ggml_tensor *rk = nullptr, *rv = nullptr;
    auto y = refs == 1 ? block.forward(&ctx, x, pe, mod, nullptr, nullptr, &rk, &rv) : nullptr;
#if __has_include("model/diffusion/moss_snapref.hpp")
    if (refs == 2) {  // dit/280: one pass keeps its k and v, the next one's first 40 tokens read them with a draw LoRA of their own
        auto draw = std::make_shared<LoraModel>("draw", cpu, cpu, nullptr, 0, VERSION_MOSS_IMAGE);
        auto read = std::make_shared<LoraModel>("read", cpu, cpu, nullptr, 0, VERSION_MOSS_IMAGE);
        MossSnapRef::Tap kept, tap;
        auto pair = [&](const std::string& n, LoraModel& lm) {
            MossSnapRef::Pair p = {ggml_new_tensor_2d(pc, GGML_TYPE_BF16, DIM, 64), ggml_new_tensor_2d(pc, GGML_TYPE_BF16, 64, DIM), 1.f};
            fill(p.down, 0.05f, nullptr); fill(p.up, 0.05f, nullptr);
            lm.lora_tensors["lora." + pre + n + ".weight.lora_down"] = p.down;
            lm.lora_tensors["lora." + pre + n + ".weight.lora_up"]   = p.up;
            return p;
        };
        tap.draw_q = pair(".proj.q", *draw); tap.draw_o = pair(".proj.o", *draw);
        for (auto n : {".proj.q", ".proj.k", ".proj.v", ".proj.o"}) pair(n, *read);
        read->preprocess_lora_tensors(names);
        auto user = ctx.weight_adapter;
        auto reader = loras; reader.push_back(read);
        ctx.weight_adapter = std::make_shared<MultiLoraAdapter>(reader);
        kept.record = true;
        block.forward(&ctx, x, pe, mod, nullptr, nullptr, nullptr, nullptr, &kept);
        GGML_ASSERT(kept.ok);
        ctx.weight_adapter = user;
        tap.k = kept.k; tap.v = kept.v; tap.layout = kept.layout; tap.image = 40;
        auto with = loras; with.push_back(draw);
        auto x2 = ggml_new_tensor_3d(c, GGML_TYPE_F32, DIM, M, 1);
        for (int i = 0; i < DIM * M; i++) ((float*)x2->data)[i] = gauss(1.f);
        y = block.forward(&ctx, x2, pe, mod, nullptr, nullptr, nullptr, nullptr, &tap, std::make_shared<MultiLoraAdapter>(with));
        GGML_ASSERT(tap.ok);
    } else
#endif
    y = block.forward(&ctx, refs ? y : x, pe, mod, rk, rv);

    compute_and_report(c, y, loras, argv[6]);
    return 0;
}

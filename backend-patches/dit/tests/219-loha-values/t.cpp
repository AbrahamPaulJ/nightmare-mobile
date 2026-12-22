// dit/219: what a LoHa does to a linear layer, by value, through the engine's own lora.hpp on the CPU: a random LoHa (both factors, alpha != rank,
// a strength), and a plain LoRA with its twin written as a LoHa (second factor ones), which must change the output alike.
#include <math.h>
#include <stdio.h>
#include <string.h>
#include <random>
#include <vector>
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "ggml.h"
#include "model/adapter/lora.hpp"

static const int K = 64, N = 96, R = 4, TOK = 5;
static const float ALPHA = 6.f, MULT = 0.7f;
typedef std::vector<float> V;
static ggml_context* ctx;
static ggml_backend_t cpu;

static V rnd(int n, float s, int seed) { std::mt19937 g(seed); std::normal_distribution<float> d(0, s); V v(n); for (float& x : v) x = d(g); return v; }
static ggml_tensor* T(ggml_type t, int a, int b, const V& v) {
    ggml_tensor* r = ggml_new_tensor_2d(ctx, t, a, b);
    if (t == GGML_TYPE_F32) memcpy(r->data, v.data(), v.size() * 4);
    else ggml_quantize_chunk(t, v.data(), r->data, 0, b, a, nullptr);
    return r;
}
static V run(ggml_tensor* o) {
    ggml_cgraph* gf = ggml_new_graph(ctx);
    ggml_build_forward_expand(gf, o);
    ggml_graph_compute_with_ctx(ctx, gf, 2);
    V v(ggml_nelements(o));
    memcpy(v.data(), o->data, v.size() * 4);
    return v;
}
// rows of w are outputs: out[t][n] = sum_k w[n][k] x[t][k]
static V mul(const V& w, const V& x) { V o(N * TOK); for (int t = 0; t < TOK; t++) for (int n = 0; n < N; n++) { double s = 0; for (int k = 0; k < K; k++) s += (double)w[n * K + k] * x[t * K + k]; o[t * N + n] = s; } return o; }
static V low(const V& up, const V& down) { V o(N * K); for (int n = 0; n < N; n++) for (int k = 0; k < K; k++) { double s = 0; for (int r = 0; r < R; r++) s += (double)up[n * R + r] * down[r * K + k]; o[n * K + k] = s; } return o; }
static V sub(V a, const V& b) { for (size_t i = 0; i < a.size(); i++) a[i] -= b[i]; return a; }
static double rel(const V& a, const V& b) { double d = 0, n = 0; for (size_t i = 0; i < a.size(); i++) { d += pow((double)a[i] - b[i], 2); n += pow(b[i], 2); } return sqrt(d / n); }

typedef std::vector<std::pair<std::string, ggml_tensor*>> Named;
static V with(ggml_type type, const V& w, const V& x, const Named& parts) {
    std::vector<std::shared_ptr<LoraModel>> ms;
    if (!parts.empty()) {
        auto m = std::make_shared<LoraModel>("t", cpu, cpu, nullptr, 0, VERSION_COUNT);
        m->multiplier = MULT;
        for (auto& p : parts) m->lora_tensors["lora.layer.weight." + p.first] = p.second;
        ggml_tensor* a = ggml_new_tensor_1d(ctx, GGML_TYPE_F32, 1);
        m->lora_tensors["lora.layer.weight.alpha"] = a;
        m->scalar_values[a] = ALPHA;
        ms.push_back(m);
    }
    MultiLoraAdapter ad(ms);
    WeightAdapter::ForwardParams fp;
    fp.op_type = WeightAdapter::ForwardParams::op_type_t::OP_LINEAR;
    return run(ad.forward_with_lora(ctx, cpu, T(GGML_TYPE_F32, K, TOK, x), T(type, K, N, w), nullptr, "layer.", fp));
}

int main() {
    ctx = ggml_init({256 * 1024 * 1024, nullptr, false});
    cpu = ggml_backend_cpu_init();
    ggml_tensor* one = ggml_new_tensor_1d(ctx, GGML_TYPE_F32, 1);
    ggml_set_name(one, "ggml_runner_build_in_tensor:one");
    *(float*)one->data = 1.0f;
    const V w = rnd(N * K, 0.02f, 1), x = rnd(TOK * K, 1.f, 2);
    const V a1 = rnd(N * R, 0.2f, 3), b1 = rnd(R * K, 0.2f, 4), a2 = rnd(N * R, 0.5f, 5), b2 = rnd(R * K, 0.5f, 6);
    V delta = low(a1, b1), second = low(a2, b2);
    V plain = delta;
    for (int i = 0; i < N * K; i++) { delta[i] *= second[i] * ALPHA / R * MULT; plain[i] *= ALPHA / R * MULT; }
    const V o1(N * R, 1.f / R), o2(R * K, 1.f);
    auto F = [&](int a, int b, const V& v) { return T(GGML_TYPE_F32, a, b, v); };
    int bad = 0;
    for (ggml_type t : {GGML_TYPE_F16, GGML_TYPE_Q8_0, GGML_TYPE_Q4_0, GGML_TYPE_Q4_1}) {
        V back(N * K);
        ggml_tensor* q = T(t, K, N, w);
        if (t == GGML_TYPE_F16) ggml_fp16_to_fp32_row((const ggml_fp16_t*)q->data, back.data(), N * K);
        else ggml_get_type_traits(t)->to_float(q->data, back.data(), N * K);
        const V base = mul(back, x);
        const double e1 = rel(sub(with(t, w, x, {{"hada_w1_a", F(R, N, a1)}, {"hada_w1_b", F(K, R, b1)}, {"hada_w2_a", F(R, N, a2)}, {"hada_w2_b", F(K, R, b2)}}), base), mul(delta, x));
        const double e2 = rel(sub(with(t, w, x, {{"hada_w1_a", F(R, N, a1)}, {"hada_w1_b", F(K, R, b1)}, {"hada_w2_a", F(R, N, o1)}, {"hada_w2_b", F(K, R, o2)}}), base), mul(plain, x));
        const double e3 = rel(sub(with(t, w, x, {{"lora_up", F(R, N, a1)}, {"lora_down", F(K, R, b1)}}), with(t, w, x, {})), mul(plain, x));
        const double e4 = rel(with(t, w, x, {}), base);
        const bool ok = e1 < 1e-3 && e2 < 1e-3 && e3 < 1e-3;
        bad += !ok;
        printf("%s: the LoRA's change against the exact one: LoHa %.1e, plain as LoHa %.1e, plain %.1e; the layer alone, quantized multiply against exact %.1e %s\n",
               ggml_type_name(t), e1, e2, e3, e4, ok ? "ok" : "WRONG");
    }
    return bad ? 1 : 0;
}

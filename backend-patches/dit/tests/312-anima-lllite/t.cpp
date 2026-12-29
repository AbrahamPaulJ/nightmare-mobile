// dit/312 without a model: the features of a picture and one block's inputs, by the engine, for reference.py to check.
//   NM_ANIMA_LLLITE=<pack> t FOLDER BLOCK W H S0 S1     reads FOLDER/{picture,x}.bin, writes c0 c1 q k v mlp .bin (f32)
#include <cstdio>
#include <fstream>
#include "model/diffusion/anima.hpp"
static std::string dir;
static std::vector<float> get(const std::string& n) {
    std::ifstream f(dir + "/" + n + ".bin", std::ios::binary | std::ios::ate);
    std::vector<float> v((size_t)f.tellg() / 4); f.seekg(0); f.read((char*)v.data(), v.size() * 4); return v;
}
static void put(const std::string& n, const float* d, size_t k) { std::ofstream(dir + "/" + n + ".bin", std::ios::binary).write((const char*)d, k * 4); }
int main(int, char** a) {
    dir = a[1]; const int block = atoi(a[2]); const int64_t w = atoi(a[3]), h = atoi(a[4]), T = w / 16 * (h / 16);
    AnimaLLLite::Call call; call.strength.s[0] = (float)atof(a[5]); call.strength.s[1] = (float)atof(a[6]);
    // the arguments, and which steps a share of them is
    using namespace AnimaLLLite;
    const char* args = "x=1,nm_inpaint_strength=0.5,nm_control_end=0.5,nm_inpaint_start=0.3";
    auto on = [&](int step) { auto s = at_step(args, 1.5f, step, 10); return s.s[SCENE] * 10 + s.s[POSE]; };
    if (on(1) != 1.5f || on(3) != 1.5f || on(4) != 6.5f || on(-5) != 6.5f || on(6) != 5.f || on(10) != 5.f || at_step(nullptr, 0, 1, 10).any()) { puts("steps: WRONG"); return 1; }
    ModelLoader loader;
    if (!loader.init_from_file(path())) return 2;
    auto& map = loader.get_tensor_storage_map(); const Layout layout = Layout::detect(map, "");
    printf("blocks %d, scene %d %d, pose %d %d\n", (int)layout.blocks, layout.slot[0], layout.mlp[0], layout.slot[1], layout.mlp[1]);
    ggml_init_params ip{(size_t)64 << 20, nullptr, true}; ggml_context* pc = ggml_init(ip);
    Block b(layout, 2048); b.init(pc, map, "b"); std::map<std::string, ggml_tensor*> ps; b.get_param_tensors(ps, "b");
    ggml_backend_t cpu = sd_backend_cpu_init(); ggml_backend_alloc_ctx_tensors(pc, cpu);
    for (auto& [n, t] : ps) {
        std::vector<float> v; const std::string from = "lllite.blocks." + std::to_string(block) + n.substr(1);
        if (!loader.load_float_tensor(from, v, 4) || (int64_t)v.size() != ggml_nelements(t)) { printf("%s: WRONG\n", from.c_str()); return 1; }
        if (t->type == GGML_TYPE_F16) { std::vector<ggml_fp16_t> f(v.size()); ggml_fp32_to_fp16_row(v.data(), f.data(), v.size()); ggml_backend_tensor_set(t, f.data(), 0, ggml_nbytes(t)); }
        else ggml_backend_tensor_set(t, v.data(), 0, ggml_nbytes(t));
    }
    ggml_context* c = ggml_init(ip); std::vector<std::pair<ggml_tensor*, std::vector<float>>> in;
    auto input = [&](int64_t n, std::vector<float> v) { auto t = ggml_new_tensor_2d(c, GGML_TYPE_F32, n, T); in.emplace_back(t, std::move(v)); return t; };
    auto px = get("picture");
    for (int s = 0; s < 2; s++) if (layout.slot[s] && call.strength.s[s] != 0) {
        const int64_t t0 = ggml_time_ms(); auto f = features(s, px.data() + (s == POSE ? 0 : 3 * w * h), w, h, 4);
        if ((int64_t)f.size() != 64 * T) return 3;
        printf("slot %d read in %d ms\n", s, (int)(ggml_time_ms() - t0)); put("c" + std::to_string(s), f.data(), f.size()); call.c[s] = input(64, f);
    }
    call.nothing = input(64, std::vector<float>(64 * T, 0.f));
    for (int m = 0; m < 2; m++) {
        const bool* present = m ? layout.mlp : layout.slot; std::vector<float> v(32 * T, 0.f);
        for (int s = 0, col = 0; s < 2; s++) if (present[s]) { for (int64_t t = 0; t < T; t++) v[t * 32 + col] = call.strength.s[s]; col++; }
        (m ? call.bias_mlp : call.bias_attn) = input(32, v);
    }
    auto x = input(2048, get("x")); GGMLRunnerContext rc; rc.ggml_ctx = c; rc.backend = cpu;
    auto out = b.forward(&rc, x, call, false); out.push_back(b.forward(&rc, x, call, true)[0]);
    ggml_cgraph* gf = ggml_new_graph(c); for (auto o : out) ggml_build_forward_expand(gf, o);
    ggml_backend_alloc_ctx_tensors(c, cpu); for (auto& [t, v] : in) ggml_backend_tensor_set(t, v.data(), 0, ggml_nbytes(t));
    if (ggml_backend_graph_compute(cpu, gf) != GGML_STATUS_SUCCESS) return 4;
    const char* names[] = {"q", "k", "v", "mlp"};
    for (int i = 0; i < 4; i++) { std::vector<float> v(2048 * T); ggml_backend_tensor_get(out[i], v.data(), 0, v.size() * 4); put(names[i], v.data(), v.size()); }
    printf("%d ops for one block\n", ggml_graph_n_nodes(gf)); return 0;
}

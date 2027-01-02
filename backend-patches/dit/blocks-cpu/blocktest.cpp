// The fused blocks of FLUX.2 (163, 165), Z-Image (164), Anima (127, 129, 135) and Krea 2 (154) without a phone, as moss-cpu does MOSS's: the block
// as sd.cpp builds it for a backend that takes MUL_MAT_EX by the NPU's rules, computed on the CPU, fused and from separate ops.
//   blocktest <flux1s: single|fluxd: double|yak: single, FIBO's order|zimage|zimagem: with its modulation|anima|krea> <q4_0|q8_0|fp8|fp8row> <n_lora 0..4> <keys: all|attn|ffn> <out.bin>
// keys: which layers the LoRAs train. Same output line, DUMP and BAD as mosstest.cpp; BAD=gate|vscale break the ops MOSS has not.
#define main moss_main
#include "../moss-cpu/mosstest.cpp"
#undef main
#include "model/diffusion/anima.hpp"
#include "model/diffusion/flux.hpp"
#include "model/diffusion/krea2.hpp"
#include "model/diffusion/z_image.hpp"

static bool ends(const std::string& s, const char* e) { return ends_with(s, e); }

int main(int argc, char** argv) {
    no_dumps();
    GGML_ASSERT(argc == 6);
    const std::string fam = argv[1], keys = argv[4];
    const bool rowscale = !strcmp(argv[2], "fp8row"), fp8 = !strncmp(argv[2], "fp8", 3);
    const ggml_type wt = fp8 ? GGML_TYPE_F8_E4M3 : !strcmp(argv[2], "q8_0") ? GGML_TYPE_Q8_0 : GGML_TYPE_Q4_0;
    const int n_lora = atoi(argv[3]), CTX = 128, TXT = 40;
    ggml_backend_t cpu = ggml_backend_cpu_init();
    cpu_dev = cpu->device;
    ggml_backend_device dev = *cpu_dev; dev.iface.supports_op = supports;
    ggml_backend npu = *cpu; npu.device = &dev;
    ggml_init_params ip = {size_t(96) << 20, nullptr, false};
    ggml_context *pc = ggml_init(ip), *c = ggml_init(ip), *probe = ggml_init(ip);

    std::shared_ptr<Flux::SingleStreamBlock> fs; std::shared_ptr<Flux::DoubleStreamBlock> fd; std::shared_ptr<ZImage::JointTransformerBlock> z;
    std::shared_ptr<Anima::TransformerBlock> a; std::shared_ptr<Krea2::KreaSingleStreamBlock> k;
    SDVersion version = VERSION_FLUX2_KLEIN;
    auto make = [&]() -> std::shared_ptr<GGMLBlock> {
        if (fam == "flux1s" || fam == "yak") return fs = std::make_shared<Flux::SingleStreamBlock>(DIM, DIM / HD, 2.f, 0, 0.f, false, true, false, fam == "yak", fam != "yak");
        if (fam == "fluxd") return fd = std::make_shared<Flux::DoubleStreamBlock>(DIM, DIM / HD, 2.f, 0, false, false, true, false, false, true);
        if (fam == "zimage") { version = VERSION_Z_IMAGE; return z = std::make_shared<ZImage::JointTransformerBlock>(0, DIM, HD, DIM / HD, DIM / HD, 256, 2.f, 1e-5f, true, false); }
        if (fam == "zimagem") { version = VERSION_Z_IMAGE; return z = std::make_shared<ZImage::JointTransformerBlock>(0, DIM, HD, DIM / HD, DIM / HD, 256, 2.f, 1e-5f, true, true); }
        if (fam == "anima") { version = VERSION_ANIMA; return a = std::make_shared<Anima::TransformerBlock>(DIM, CTX, DIM / HD, HD, 2, 64); }
        GGML_ASSERT(fam == "krea"); version = VERSION_KREA2;
        Krea2::Krea2Config cfg; cfg.features = DIM; cfg.heads = DIM / HD; cfg.kv_heads = 1; cfg.mlp_multiplier = 3;
        return k = std::make_shared<Krea2::KreaSingleStreamBlock>(cfg);
    };
    const std::string pre = "model.diffusion_model.block.0";
    // the layers and their shapes, from the block itself
    std::map<std::string, ggml_tensor*> params; String2TensorStorage map; std::vector<std::pair<std::string, std::pair<int, int>>> lin;
    auto shape = make(); shape->init(probe, {}, pre); shape->get_param_tensors(params, pre);
    for (auto& [n, t] : params) {
        if (!ends(n, ".weight") || ggml_n_dims(t) != 2 || t->ne[0] % 32 || t->ne[1] % 32) continue;
        if (contains(n, "adaln_modulation") || contains(n, "adaLN_modulation")) continue;  // one row in: never the fused op
        lin.push_back({n.substr(0, n.size() - 7), {(int)t->ne[0], (int)t->ne[1]}});
        TensorStorage s; s.name = n; s.type = wt; s.n_dims = 2; s.ne[0] = t->ne[0]; s.ne[1] = t->ne[1]; map[n] = s;
        if (fp8) { TensorStorage q; q.name = n + "_scale"; q.type = GGML_TYPE_F32; q.n_dims = 1; q.ne[0] = rowscale ? t->ne[1] : 1; map[q.name] = q; }
    }
    GGML_ASSERT(!lin.empty());
    auto block = make(); params.clear(); block->init(pc, map, pre); block->get_param_tensors(params, pre);
    std::set<std::string> names;
    for (auto& [n, t] : params) { names.insert(n); if (ends(n, "weight_scale")) for (int64_t i = 0; i < ggml_nelements(t); i++) ((float*)t->data)[i] = 0.0011f * (1 + ((i + names.size()) % 5) * 0.2f); }
    for (auto& [n, t] : params) {
        if (ends(n, "weight_scale")) continue;
        if (ggml_n_dims(t) == 1) { GGML_ASSERT(t->type == GGML_TYPE_F32); const float one = fam == "krea" ? 0.f : 1.f; for (int64_t i = 0; i < t->ne[0]; i++) ((float*)t->data)[i] = one + gauss(0.2f); continue; }
        auto ws = params.find(n + "_scale"); fill(t, 0.06f, ws == params.end() ? nullptr : ws->second);
    }

    std::vector<std::shared_ptr<LoraModel>> loras;
    static const int ranks[4] = {128, 32, 16, 32};
    static const ggml_type types[4] = {GGML_TYPE_F32, GGML_TYPE_BF16, GGML_TYPE_F16, GGML_TYPE_F32};
    for (int l = 0; l < n_lora; l++) {
        auto lm = std::make_shared<LoraModel>("l" + std::to_string(l), cpu, cpu, nullptr, 0, version); lm->multiplier = l == 0 ? 1.f : 0.8f;
        for (auto& [n, s] : lin) {
            const bool ffn = contains(n, "mlp") || contains(n, "feed_forward");
            if ((keys == "attn" && ffn) || (keys == "ffn" && !ffn)) continue;
            auto d = ggml_new_tensor_2d(pc, types[l], s.first, ranks[l]), u = ggml_new_tensor_2d(pc, types[l], ranks[l], s.second);
            fill(d, 0.05f, nullptr); fill(u, 0.05f, nullptr);
            const std::string key = "lora." + n + ".weight";
            lm->lora_tensors[key + ".lora_down"] = d; lm->lora_tensors[key + ".lora_up"] = u;
            if (l) { auto al = ggml_new_tensor_1d(pc, GGML_TYPE_F32, 1); ((float*)al->data)[0] = ranks[l] * 0.5f; lm->lora_tensors[key + ".alpha"] = al; lm->scalar_values[al] = ranks[l] * 0.5f; }
        }
        lm->preprocess_lora_tensors(names); loras.push_back(lm);
    }

    GGMLRunnerContext ctx; ctx.backend = &npu; ctx.ggml_ctx = c; ctx.flash_attn_enabled = true;
    if (n_lora) ctx.weight_adapter = std::make_shared<MultiLoraAdapter>(loras);
    auto one = ggml_new_tensor_1d(c, GGML_TYPE_F32, 1); ((float*)one->data)[0] = 1.f; ggml_set_name(one, "ggml_runner_build_in_tensor:one");  // as GGMLRunner makes it
    auto input = [&](std::initializer_list<int64_t> ne, float s) { auto t = ggml_new_tensor(c, GGML_TYPE_F32, (int)ne.size(), ne.begin()); for (int64_t i = 0; i < ggml_nelements(t); i++) ((float*)t->data)[i] = gauss(s); return t; };
    auto rope = [&](int n) {
        std::vector<std::vector<float>> ids; for (int i = 0; i < n; i++) ids.push_back({0.f, float(i % 3), float(i / 10), float(i % 10)});
        auto pd = Rope::embed_nd(ids, 1, 10000.f, std::vector<int>(4, HD / 4)); auto pe = ggml_new_tensor_4d(c, GGML_TYPE_F32, 2, 2, HD / 2, n); memcpy(pe->data, pd.data(), pd.size() * 4); return pe;
    };
    auto x = input({DIM, M, 1}, 1.f); ggml_tensor* y = nullptr;
    auto mod = [&]() { return Flux::ModulationOut(input({DIM, 1}, 0.3f), input({DIM, 1}, 0.3f), input({DIM, 1}, 0.3f)); };
    if (fs) y = fs->forward(&ctx, x, nullptr, rope(M), nullptr, {mod()});
    if (fd) { auto r = fd->forward(&ctx, x, input({DIM, TXT, 1}, 1.f), nullptr, rope(M + TXT), nullptr, {mod(), mod()}, {mod(), mod()}); y = ggml_concat(c, r.first, r.second, 1); }
    if (z && fam == "zimage") y = z->forward(&ctx, x, rope(M));
    if (z && fam == "zimagem") y = z->forward(&ctx, x, rope(M), nullptr, input({std::min(DIM, ZImage::ADALN_EMBED_DIM), 1}, 0.3f), ggml_ext_zeros(c, DIM, 1, 1, 1));
    if (a) y = a->forward(&ctx, x, input({CTX, TXT, 1}, 1.f), input({DIM, 1}, 0.3f), input({3 * DIM, 1}, 0.3f), rope(M));
    if (k) y = k->forward(&ctx, x, input({6 * DIM, 1}, 0.3f), rope(M));
    if (!ggml_is_contiguous(y)) y = ggml_cont(c, y);
    compute_and_report(c, y, loras, argv[5]);
    return 0;
}

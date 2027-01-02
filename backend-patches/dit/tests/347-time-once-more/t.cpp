// dit/347: the runners of FLUX.3, Ideogram 4.6 and MOSS-Image with random weights (5 small blocks or more), every way a step can differ from the one before.
// usage: t flux3|ideogram|moss; the lines are those of 340's test, whose steps and LoRAs these are (base.cpp: its t.cpp with another name for main).
#include "base.cpp"
#include "model/diffusion/flux3.hpp"
#include "model/diffusion/ideogram4.hpp"
#include "model/diffusion/moss_image.hpp"
int main(int argc, char** argv) {
    sd_set_log_callback([](sd_log_level_t l, const char* t, void*) { if (l == SD_LOG_ERROR) fputs(t, stderr); }, nullptr);
    ggml_backend_t cpu = ggml_backend_cpu_init(); ggml_backend_cpu_set_n_threads(cpu, 4); auto loaded = std::make_shared<Loaded>();
    const std::string which = argc > 1 ? argv[1] : "";
    const auto x = shaped(50, {8, 8, 4, 1}); const std::vector<sd::Tensor<float>> photo{shaped(90, {8, 8, 4, 1})};
    if (which == "flux3") {  // 2 blocks for each kind of token, 3 for all of them
        Flux3::Flux3Runner run(cpu, {}, P, loaded);
        auto& c = run.config; c.channels = 4; c.hidden_size = 256; c.context_dim = 128; c.mlp_dim = 512; c.heads = 2; c.depth = 2; c.single_depth = 3; c.flow_map = true;
        run.model = Flux3::Model(c); auto weights = weigh(run, run.model, cpu); const auto words = shaped(7, {128, 12});
        return all(run, weights, cpu, VERSION_FLUX3, {".time_in.in_layer.weight", ".ref_time_in.in_layer.weight", ".single_stream_modulations.txt.lin.weight", ".single_blocks.1.q_proj.weight"},
                   [&](const std::string& kind, const sd::Tensor<float>& time) {
            sd::Tensor<float> t(std::vector<int64_t>{1}), target(std::vector<int64_t>{1}); t.data()[0] = time.data()[0] / 1000.f; target.data()[0] = t.data()[0] / 2;
            DiffusionParams p; p.x = &x; p.timesteps = &t; p.context = &words; p.extra = Flux3DiffusionExtra{&target};
            if (kind == "image") { p.ref_latents = &photo; p.ref_image_params.pass_to_dit = true; }
            return run.compute(4, p);
        });
    }
    if (which == "ideogram") {
        Ideogram4::Ideogram4Runner run(cpu, {}, P, loaded, VERSION_IDEOGRAM4_6);
        auto& c = run.config; c.emb_dim = 256; c.num_layers = 5; c.num_heads = 2; c.intermediate_size = 512; c.adanln_dim = 64; c.ae_channels = 1; c.in_channels = 4; c.llm_features_dim = 13 * 8;
        run.model = Ideogram4::Ideogram4Transformer(c); auto weights = weigh(run, run.model, cpu); const auto words = shaped(7, {13 * 8, 12});
        return all(run, weights, cpu, VERSION_IDEOGRAM4_6, {".t_embedding.mlp_in.weight", ".adaln_proj.weight", ".layers.2.adaln_modulation.weight"}, [&](const std::string& kind, const sd::Tensor<float>& time) {
            DiffusionParams p; p.x = &x; p.timesteps = &time; p.context = &words;
            if (kind == "image") { p.ref_latents = &photo; p.ref_image_params.pass_to_dit = true; }
            return run.compute(4, p);
        });
    }
    if (which != "moss") { fputs("which model?\n", stderr); return 1; }
    MOSSImage::MOSSImageRunner run(cpu, {}, P, loaded);
    auto& c = run.config; c.dim = 256; c.ffn_dim = 512; c.text_dim = 128; c.channels = 4; c.head_dim = 128; c.depth = 5; c.freq_dim = 256;
    run.model = MOSSImage::Model(c); auto weights = weigh(run, run.model, cpu); const auto words = shaped(7, {128, 12});
    return all(run, weights, cpu, VERSION_MOSS_IMAGE, {".time_embedding.0.weight", ".shared_block_modulation.weight", ".layers.2.proj.o.weight"}, [&](const std::string& kind, const sd::Tensor<float>& time) {
        DiffusionParams p; p.x = &x; p.timesteps = &time; p.context = &words;
        if (kind == "image") { p.ref_latents = &photo; p.ref_image_params.pass_to_dit = true; }
        return run.compute(4, p);
    });
}

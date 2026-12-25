// dit/233: the engine's own encoders and its own prepare functions, with no weights to load, which is how an encode fails when memory runs
// out: the compute gives nothing back. Before the patch each case is a GGML_ASSERT that ends the process, so run.sh runs one case a process.
#ifdef TEST_VIDEO
#include "pipeline/video.cpp"
#else
#include "pipeline/image.cpp"
#endif
#include <csignal>
#include <cstdio>
#include <sys/prctl.h>
#include <unistd.h>
#include "ggml-cpu.h"
using namespace sd::pipeline;

// the old video function gives its result bare: never "no result"
static const ImageGenerationEmbeds* got(const std::optional<ImageGenerationEmbeds>& e) { return e ? &*e : nullptr; }
static const ImageGenerationEmbeds* got(const ImageGenerationEmbeds& e) { return &e; }
static std::string logged;
static void log_cb(sd_log_level_t level, const char* text, void*) { if (level == SD_LOG_ERROR && text) logged += text; }

struct Good : public Conditioner {  // an encoder that works
    bool ended = false, empty = false; int calls = 0;
    SDCondition get_learned_condition(int, const ConditionerParams&) override {
        ++calls; SDCondition c; if (!empty) c.c_crossattn = sd::Tensor<float>::from_vector({1.f, 2.f, 3.f}); return c;
    }
    void get_param_tensors(std::map<std::string, ggml_tensor*>&) override {}
    void set_flash_attention_enabled(bool) override {}
    void runner_end() override { ended = true; }
};

// A crash is an expected result here: leave with its number, never with a memory dump (WSL writes those to C: whatever ulimit says, 9.5 GB on 2026-12-23).
static void no_dumps() {
    prctl(PR_SET_DUMPABLE, 0);
    for (int s : {SIGABRT, SIGSEGV, SIGBUS, SIGFPE, SIGILL}) signal(s, [](int n) { _exit(128 + n); });
}

int main(int argc, char** argv) {
    no_dumps();
    const std::string which = argc > 1 ? argv[1] : "";
    sd_set_log_callback(log_cb, nullptr);
    ggml_backend_t cpu = ggml_backend_cpu_init();
    static StableDiffusionGGML engine; auto* sd = &engine; sd->n_threads = 1; sd->version = VERSION_Z_IMAGE;
    sd->model_manager = std::make_shared<ModelManager>();  // the engine always has one; dit/275 tells it of a one-prompt request
    auto good = std::make_shared<Good>();
    if (which == "anima") { sd->version = VERSION_ANIMA; sd->cond_stage_model = std::make_shared<AnimaConditioner>(cpu); }
    else if (which == "llm") sd->cond_stage_model = std::make_shared<LLMEmbedder>(cpu, String2TensorStorage{}, VERSION_Z_IMAGE);
    else if (which == "t5") { sd->version = VERSION_WAN2; sd->cond_stage_model = std::make_shared<T5CLIPEmbedder>(cpu, String2TensorStorage{{"text_encoders.t5xxl.transformer.shared.weight", TensorStorage()}}, true, 512, true); }
    else if (which == "empty") { auto e = std::make_shared<Good>(); e->empty = true; sd->cond_stage_model = e; }
    else { fprintf(stderr, "which?\n"); return 3; }

    GenerationRequest* request = (GenerationRequest*) calloc(1, sizeof(GenerationRequest)); new (&request->prompt) std::string("a red boat"); new (&request->negative_prompt) std::string();
    request->width = request->height = 512; request->clip_skip = -1;
    ImageGenerationLatents latents;
#ifdef TEST_VIDEO
    sd_vid_gen_params_t p{};
    auto once = [&]() { return prepare_video_generation_embeds(sd, &p, *request, latents); };
#else
    sd_img_gen_params_t p{}; SamplePlan* plan = (SamplePlan*) calloc(1, sizeof(SamplePlan)); RefImageParams rp{}; rp.pass_to_vlm = false; rp.pass_to_dit = false;
    auto once = [&]() { return prepare_image_generation_embeds(sd, &p, request, plan, &latents, rp); };
#endif
    int bad = 0; auto want = [&](bool ok, const char* what) { printf("  %s: %s\n", what, ok ? "ok" : "WRONG"); bad += !ok; };
    for (int i = 0; i < 2; ++i) {  // twice: the first failure must not be remembered as an answer
        logged.clear(); auto e = once();
        want(!got(e), "a failed encode ends the render"); want(logged.find("text encode failed") != std::string::npos, "and says so in the log");
    }
    sd->cond_stage_model = good; auto e = once();
    want(got(e) && good->calls == 1 && got(e)->cond.c_crossattn.numel() == 3, "the next render encodes and goes on"); want(good->ended, "the encoder was let go");
    printf("%s: %s\n", which.c_str(), bad ? "FAIL" : "PASS"); fflush(stdout); _exit(bad ? 1 : 0);
}

"""stub.py <tree>: for the comparison only, never in the series. NM_DL2_NOISE: the noise to start from. NM_DL2_DUMP: where each step's text, input and answer go."""
import sys
root = sys.argv[1]


def sub(path, old, new):
    s = open(f"{root}/{path}").read(); assert s.count(old) == 1, (path, old[:50]); open(f"{root}/{path}", "w").write(s.replace(old, new))


sub("src/pipeline/image.cpp", "            sd::Tensor<float> noise = sd::randn_like<float>(latents.init_latent, sd->rng);\n", """            sd::Tensor<float> noise = sd::randn_like<float>(latents.init_latent, sd->rng);
            if (FILE* f = fopen(getenv("NM_DL2_NOISE"), "rb")) {
                GGML_ASSERT(fread(noise.data(), 4, noise.numel(), f) == size_t(noise.numel()) && fgetc(f) == EOF);
                fclose(f);
            } else {
                GGML_ABORT("no noise");
            }
""")
sub("src/model/diffusion/dreamlite2.hpp", "            return restore_trailing_singleton_dims(GGMLRunner::compute(get_graph, n_threads, false), inputs.x->dim());\n", """            auto out = restore_trailing_singleton_dims(GGMLRunner::compute(get_graph, n_threads, false), inputs.x->dim());
            static int step = 0;
            auto dump = [&](const std::string& name, const sd::Tensor<float>& t) {
                FILE* f = fopen((std::string(getenv("NM_DL2_DUMP")) + "/" + name + ".bin").c_str(), "wb");
                fwrite(t.data(), 4, t.numel(), f);
                fclose(f);
            };
            const std::string n = std::to_string(step++);
            dump("t" + n, *inputs.timesteps);
            dump("x" + n, *inputs.x);
            dump("v" + n, out);
            if (n == "0") {
                dump("text", *inputs.context);
                if (inputs.ref_latents != nullptr && !inputs.ref_latents->empty()) {
                    dump("reference", (*inputs.ref_latents)[0]);
                }
            }
            return out;
""")
# NM_DL2_TEXT: the makers' text in place of ours, to tell its error from the model's
sub("src/model/diffusion/dreamlite2.hpp", "        sd::Tensor<float> compute(int n_threads, const DiffusionParams& inputs) override {\n", """        sd::Tensor<float> compute(int n_threads, const DiffusionParams& given) override {
            DiffusionParams inputs = given;
            sd::Tensor<float> text;
            if (FILE* f = getenv("NM_DL2_TEXT") ? fopen(getenv("NM_DL2_TEXT"), "rb") : nullptr) {
                text = *given.context;
                GGML_ASSERT(fread(text.data(), 4, text.numel(), f) == size_t(text.numel()) && fgetc(f) == EOF);
                fclose(f);
                inputs.context = &text;
            }
""")
# Where the time goes: the first thread's clock from one barrier to the next, added up by operation, types and sizes
cpu = "ggml/src/ggml-cpu/ggml-cpu.c"
sub(cpu, "static thread_ret_t ggml_graph_compute_thread(void * data) {\n", r"""static struct { char name[200]; int64_t us; int64_t n; } nm_prof[4096];
static int nm_prof_n = 0;
static void nm_prof_print(void) {
    int64_t all = 0;
    for (int i = 0; i < nm_prof_n; i++) all += nm_prof[i].us;
    for (int k = 0; k < 40 && k < nm_prof_n; k++) {
        int b = k;
        for (int i = k; i < nm_prof_n; i++) if (nm_prof[i].us > nm_prof[b].us) b = i;
        __typeof__(nm_prof[0]) t = nm_prof[b]; nm_prof[b] = nm_prof[k]; nm_prof[k] = t;
        fprintf(stderr, "OP %8.2f s %5.1f %% %6d x %s\n", t.us / 1e6, 100.0 * t.us / all, (int) t.n, t.name);
    }
}
static void nm_prof_add(const struct ggml_tensor * t, int64_t us) {
    char name[200];
    const struct ggml_tensor * a = t->src[0] ? t->src[0] : t, * b = t->src[1] ? t->src[1] : a;
    snprintf(name, sizeof(name), "%s %s[%d,%d,%d,%d] %s[%d,%d,%d,%d]", ggml_op_desc(t), ggml_type_name(a->type), (int) a->ne[0], (int) a->ne[1], (int) a->ne[2], (int) a->ne[3],
             ggml_type_name(b->type), (int) b->ne[0], (int) b->ne[1], (int) b->ne[2], (int) b->ne[3]);
    int i = 0;
    while (i < nm_prof_n && strcmp(nm_prof[i].name, name)) i++;
    if (i == 4096) return;
    if (i == nm_prof_n) { if (nm_prof_n++ == 0) atexit(nm_prof_print); strcpy(nm_prof[i].name, name); }
    nm_prof[i].us += us; nm_prof[i].n++;
}

static thread_ret_t ggml_graph_compute_thread(void * data) {
""")
sub(cpu, "        const int n_fused = ggml_cpu_try_fuse_ops(cgraph, node_n, &params, cplan);\n", "        const int64_t nm_t0 = ggml_time_us();\n        const int n_fused = ggml_cpu_try_fuse_ops(cgraph, node_n, &params, cplan);\n")
sub(cpu, """        if (node_n + 1 < cgraph->n_nodes) {
            ggml_barrier(state->threadpool);
        }
""", """        if (node_n + 1 < cgraph->n_nodes) {
            ggml_barrier(state->threadpool);
        }
        if (state->ith == 0) nm_prof_add(node, ggml_time_us() - nm_t0);
""")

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

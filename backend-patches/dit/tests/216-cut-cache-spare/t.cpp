// dit/216: what GraphCutTensorCache says the next segment's output will cost, when a spare of dit/064 is there to take it. On ggml's CPU backend.
#include <cstdio>
#include <vector>

#include "core/ggml_graph_cut.h"
#include "core/runner_cache.h"
#include "ggml-cpu.h"
#include "ggml.h"

using namespace sd;

int main() {
    int bad    = 0;
    auto check = [&](size_t got, size_t want, const char* what) {
        printf("%s %s: %zu bytes, %zu expected\n", got == want ? "ok  " : "FAIL", what, got, want);
        bad += got != want;
    };
    ggml_backend_t cpu = ggml_backend_cpu_init();
    ggml_context* ctx  = ggml_init({size_t(1) << 20, nullptr, true});
    // a chain of blocks, one hidden state a block (h1 to h3), then a block with two of that shape and one of another
    ggml_tensor* x = ggml_new_tensor_2d(ctx, GGML_TYPE_F32, 64, 32);
    std::vector<ggml_tensor*> h;
    ggml_cgraph* gf = ggml_new_graph(ctx);
    auto add        = [&](ggml_tensor* t, const char* name) {
        ggml_graph_cut::mark_graph_cut(t, name, "h");
        ggml_build_forward_expand(gf, t);
        h.push_back(t);
    };
    add(ggml_scale(ctx, x, 2.f), "b1");
    add(ggml_scale(ctx, h[0], 2.f), "b2");
    add(ggml_scale(ctx, h[1], 2.f), "b3");
    add(ggml_scale(ctx, h[2], 2.f), "b4");
    add(ggml_scale(ctx, h[2], 3.f), "b5");
    add(ggml_sum_rows(ctx, h[2]), "b6");
    ggml_backend_buffer_t buf = ggml_backend_alloc_ctx_tensors(ctx, cpu);
    std::vector<float> ones(64 * 32, 1.f);
    ggml_backend_tensor_set(x, ones.data(), 0, ggml_nbytes(x));
    if (buf == nullptr || ggml_backend_graph_compute(cpu, gf) != GGML_STATUS_SUCCESS) {
        printf("the graph did not run\n");
        return 3;
    }
    auto segment = [&](std::vector<ggml_tensor*> outs) {
        ggml_graph_cut::Segment s;
        for (auto t : outs) {
            for (int i = 0; i < ggml_graph_n_nodes(gf); ++i) {
                if (ggml_graph_node(gf, i) == t) {
                    s.output_node_indices.push_back(i);
                }
            }
            s.future_cut_names.insert(t->name);
        }
        return s;
    };
    const auto s1 = segment({h[0]}), s2 = segment({h[1]}), s3 = segment({h[2]}), s4 = segment({h[3], h[4], h[5]});
    const size_t one = ggml_nbytes(h[0]), other = ggml_nbytes(h[5]);

    GraphCutTensorCache cache(cpu);
    check(cache.estimate_output_bytes(gf, s1), one, "block 1, nothing to reuse");
    cache.capture(gf, s1, "t");
    cache.prune({h[0]->name});
    check(cache.estimate_output_bytes(gf, s2), one, "block 2, block 1's output still read");
    cache.capture(gf, s2, "t");
    cache.prune({h[1]->name});  // block 1's output is now the spare
    check(cache.estimate_output_bytes(gf, s3), 0, "block 3, which takes the spare");
    check(cache.estimate_output_bytes(gf, s3), 0, "asked again");
    cache.capture(gf, s3, "t");
    ggml_tensor* kept = cache.get(h[2]->name);
    float v           = 0;
    if (kept != nullptr) {
        ggml_backend_tensor_get(kept, &v, 0, sizeof(v));
    }
    printf("%s block 3's output in the spare's place: %g\n", v == 8.f ? "ok  " : "FAIL", v);
    bad += v != 8.f;
    cache.prune({h[2]->name});  // one spare again
    // the padding of the odd-shaped output is the backend's
    const size_t align = ggml_backend_buft_get_alignment(ggml_backend_get_default_buffer_type(cpu));
    check(cache.estimate_output_bytes(gf, s4), one + GGML_PAD(other, align), "two of that shape and one other, one spare");
    return bad ? 1 : 0;
}

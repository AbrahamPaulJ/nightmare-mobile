// dit/060: in the graph of one segment every node must read as used as often as in a whole graph, or a backend fuses nothing in it (0 uses), or
// fuses a node that two others read (too few), which is a wrong picture.
#include <cstdio>
#include "core/ggml_graph_cut.h"
#include "ggml.h"
#include "ggml-impl.h"

int main() {
    ggml_context* ctx = ggml_init({size_t(1) << 20, nullptr, true});
    ggml_tensor* x    = ggml_new_tensor_2d(ctx, GGML_TYPE_F32, 64, 32);
    ggml_tensor* w    = ggml_new_tensor_2d(ctx, GGML_TYPE_F32, 64, 64);
    ggml_tensor* once  = ggml_mul_mat(ctx, w, x);                    // read once: MUL_MAT + MUL may fuse
    ggml_tensor* mul   = ggml_mul(ctx, once, x);
    ggml_tensor* twice = ggml_rms_norm(ctx, mul, 1e-6f);             // read by two nodes: must not fuse
    ggml_tensor* a     = ggml_scale(ctx, twice, 2.f);
    ggml_tensor* b     = ggml_mul(ctx, twice, a);
    ggml_tensor* self  = ggml_mul(ctx, b, b);                        // read twice by one node
    ggml_tensor* view  = ggml_view_2d(ctx, self, 32, 32, self->nb[1], 0);
    ggml_tensor* out   = ggml_scale(ctx, view, 2.f);
    ggml_cgraph* gf    = ggml_new_graph(ctx);
    ggml_build_forward_expand(gf, out);
    sd::ggml_graph_cut::Segment s;
    for (int i = 0; i < ggml_graph_n_nodes(gf); ++i) s.internal_node_indices.push_back(i);
    s.output_node_indices.push_back(ggml_graph_n_nodes(gf) - 1);
    ggml_context* sc = nullptr;
    ggml_cgraph* sg  = sd::ggml_graph_cut::build_segment_graph(gf, s, &sc);
    int bad = 0;
    for (int i = 0; i < sg->n_nodes; ++i) {
        ggml_tensor* t = sg->nodes[i];
        const size_t p = ggml_hash_find(&sg->visited_hash_set, t);
        const int got = p == GGML_HASHSET_FULL || !ggml_bitset_get(sg->visited_hash_set.used, p) ? -1 : sg->use_counts[p];
        const int want = ggml_node_get_use_count(gf, i);
        printf("%s node %d (%s): used %d times, %d in the whole graph\n", got == want ? "ok  " : "FAIL", i, ggml_op_name(t->op), got, want);
        bad += got != want;
    }
    return bad ? 1 : 0;
}

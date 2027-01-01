// A GGUF whose narrow tensors were stored in rows of 256, with the real shape noted beside them, is read in the real shape.
#include <cstdio>
#include <string>
#include <vector>
#include "ggml.h"
#include "gguf.h"
#include "model_io/gguf_io.h"
static int bad = 0;
static void is(const std::vector<TensorStorage>& t, const char* name, int64_t a, int64_t b, int dims) {
    for (auto& x : t)
        if (x.name == name) {
            const bool ok = x.ne[0] == a && x.ne[1] == b && x.n_dims == dims;
            printf("%s %s: %lld x %lld, %d dims\n", ok ? "ok " : "BAD", name, (long long)x.ne[0], (long long)x.ne[1], x.n_dims);
            bad += !ok;
            return;
        }
    printf("BAD %s is missing\n", name), bad++;
}
int main(int argc, char** argv) {
    ggml_context* c = ggml_init({64u << 20, nullptr, false});
    gguf_context* g = gguf_init_empty();
    auto add = [&](const char* name, ggml_type type, int64_t a, int64_t b, std::vector<int32_t> noted) {
        ggml_tensor* t = ggml_new_tensor_2d(c, type, a, b);
        ggml_set_name(t, name);
        gguf_add_tensor(g, t);
        if (!noted.empty()) gguf_set_arr_data(g, (std::string("comfy.gguf.orig_shape.") + name).c_str(), GGUF_TYPE_INT32, noted.data(), noted.size());
    };
    add("first.weight", GGML_TYPE_Q4_0, 256, 1536, {6144, 64});  // Krea 2's: the width was read as 1536
    add("whole.weight", GGML_TYPE_BF16, 256, 1536, {6144, 64});
    add("plain.weight", GGML_TYPE_Q4_0, 6144, 64, {});
    add("wrong.weight", GGML_TYPE_Q4_0, 256, 1536, {6144, 65});   // a note that does not fit
    add("super.weight", GGML_TYPE_Q4_K, 256, 1536, {6144, 64});   // rows of 64 are no whole block of 256
    add("flat.scale", GGML_TYPE_F32, 128, 1, {1, 128});
    const char* f = argc > 1 ? argv[1] : "t.gguf";
    if (!gguf_write_to_file(g, f, false)) return 3;
    std::vector<TensorStorage> t;
    std::string e;
    if (!read_gguf_file(f, t, &e)) return printf("not read: %s\n", e.c_str()), 3;
    is(t, "first.weight", 64, 6144, 2);
    is(t, "whole.weight", 64, 6144, 2);
    is(t, "plain.weight", 6144, 64, 2);
    is(t, "wrong.weight", 256, 1536, 2);
    is(t, "super.weight", 256, 1536, 2);
    is(t, "flat.scale", 128, 1, 1);
    return bad ? 1 : 0;
}

// dit/192: a step reads [K_1; K_2; K_t], and a K laid out unlike the reading's is refused. On ggml's CPU backend.
#include <cstdio>
#include <cstdlib>

#include "ggml-cpu.h"
#include "model/diffusion/anima_snapref.hpp"

int main() {
    using namespace AnimaSnapRef;
    int bad    = 0;
    auto check = [&](bool ok, const char* what) { printf("%s %s\n", ok ? "ok  " : "FAIL", what); bad += !ok; };
    ggml_context* ctx = ggml_init({size_t(16) << 20, nullptr, false});
    const int D = 8, H = 3;
    auto make = [&](int tokens, float base) {
        ggml_tensor* t = ggml_new_tensor_3d(ctx, GGML_TYPE_F16, D, tokens, H);
        for (int64_t i = 0; i < ggml_nelements(t); i++) ((ggml_fp16_t*)t->data)[i] = ggml_fp32_to_fp16(base + i);
        return t;
    };
    ggml_tensor *k1 = make(5, 0), *v1 = make(5, 200), *k2 = make(2, 400), *v2 = make(2, 500), *kt = make(4, 600), *vt = make(4, 800);
    Tap tap;
    tap.layout = HEADS;
    tap.kept   = {{k1, v1}, {k2, v2}};
    ggml_tensor *k = kt, *v = vt;
    check(tap.join(ctx, k, v, HEADS) && tap.ok, "two pictures join");
    ggml_cgraph* gf = ggml_new_graph(ctx);
    ggml_build_forward_expand(gf, k);
    ggml_build_forward_expand(gf, v);
    ggml_graph_compute_with_ctx(ctx, gf, 1);
    auto same = [&](ggml_tensor* out, ggml_tensor* a, ggml_tensor* b, ggml_tensor* c) {
        bool ok = out->ne[0] == D && out->ne[1] == 11 && out->ne[2] == H;
        for (int h = 0; ok && h < H; h++) {
            int at = 0;
            for (ggml_tensor* part : {a, b, c}) {
                for (int t = 0; t < part->ne[1]; t++, at++) {
                    ok = ok && memcmp((char*)out->data + h * out->nb[2] + at * out->nb[1], (char*)part->data + h * part->nb[2] + t * part->nb[1], D * 2) == 0;
                }
            }
        }
        return ok;
    };
    check(same(k, k1, k2, kt), "K = [K_1; K_2; K_t] in every head");
    check(same(v, v1, v2, vt), "V = [V_1; V_2; V_t] in every head");
    ggml_tensor *k0 = kt, *v0 = vt;
    check(!tap.join(ctx, k0, v0, QKNORM) && !tap.ok && k0 == kt, "another channel order is refused");
    Tap none;
    none.layout = HEADS;
    check(!none.join(ctx, k0, v0, HEADS) && !none.ok, "a step with nothing read is refused");
    unsetenv("NM_SNAPREF_MODE");
    check(!duo() && first_reference(1) == 0 && first_reference(2) == 1, "one character: the last picture");
    setenv("NM_SNAPREF_MODE", "char_duo", 1);
    check(duo() && first_reference(1) == 0 && first_reference(2) == 0 && first_reference(3) == 1, "two characters: the last two pictures");
    ggml_free(ctx);
    return bad != 0;
}

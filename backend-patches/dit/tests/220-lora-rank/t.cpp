// dit/220: a rank-1 LoRA divided its alpha by the layer's input width. Shapes as ggml has them: a down is [in, rank], an up [rank, out].
#include <stdio.h>
#include <vector>
#include "ggml.h"
#include "fn.inc"
#include "rank.inc"

static ggml_context* ctx;
static int bad;
static ggml_tensor* T(int64_t a, int64_t b, int64_t c = 1, int64_t d = 1) { return ggml_new_tensor_4d(ctx, GGML_TYPE_F16, a, b, c, d); }
static void see(const char* what, int64_t r, int site, double got, double want) {
    if (got != want) { bad++; }
    printf("%s, rank %d, place %d: %g, must be %g %s\n", what, (int)r, site, got, want, got == want ? "ok" : "WRONG");
}

int main() {
    ctx = ggml_init({4 * 1024 * 1024, nullptr, true});
    for (int64_t r : {1, 4, 64}) {
        int s = 0;
        {
            ggml_tensor *lora_down = T(3072, r), *lora_up = T(r, 4096), *down = lora_down, *up = lora_up;
            for (int64_t v : std::vector<int64_t> LORA) see("linear LoRA", r, s++, v, r);
            for (int64_t v : std::vector<int64_t> FUSED) see("fused LoRA", r, s++, v, r);
        }
        {
            ggml_tensor *lora_down = T(3, 3, 320, r), *lora_up = T(1, 1, r, 640);
            s = 0;
            for (int64_t v : std::vector<int64_t> LORA) see("convolution LoRA", r, s++, v, r);
        }
        {
            ggml_tensor *hada_1_down = T(3072, r), *hada_1_up = T(r, 4096);
            s = 0;
            for (int64_t v : std::vector<int64_t> LOHA) see("LoHa", r, s++, v, r);
        }
        // a LoKr's scale at alpha 8: 8 / rank, and 1 when both factors are whole
        ggml_tensor *lokr_w1_b = T(16, r), *lokr_w1_a = T(r, 16), *lokr_w2_b = T(192, r), *lokr_w2_a = T(r, 256);
        const std::vector<int64_t> r1 LOKR1, r2 LOKR2, start LOKR_START, whole LOKR_WHOLE;
        for (int i = 0; i < 2; i++) {
            see("LoKr, first factor split", r, i, r1[i] == whole[i] ? 1.0 : 8.0 / r1[i], 8.0 / r);
            see("LoKr, second factor split", r, i, r2[i] == whole[i] ? 1.0 : 8.0 / r2[i], 8.0 / r);
            see("LoKr, both whole", 0, i, start[i] == whole[i] ? 1.0 : 8.0 / start[i], 1.0);
        }
    }
    return bad ? 1 : 0;
}

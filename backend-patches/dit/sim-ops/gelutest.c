// dit/223 on the Hexagon simulator: the kernel a GGML_UNARY_OP_GELU node gets, against ggml's GELU, 0.5 x (1 + tanh(sqrt(2/pi) (x + 0.044715 x^3))). Without
// the patch that is the quick form, up to 0.021 away.
#include <stdio.h>
#include <stdlib.h>
#include <hexagon_standalone.h>
#include "htp-ctx.h"
#define work_queue_run(...) ((void) 0)
#include "unary-ops.c"

bool dma_queue_push_wide(dma_queue * q, dma_ptr d, size_t ds, size_t ss, size_t rs, size_t n) { (void) q; (void) d; (void) ds; (void) ss; (void) rs; (void) n; return false; }
void HAP_debug_v2(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }
void HAP_debug_runtime(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }

#ifdef HAS_GELU
#define KERNEL hvx_gelu_tanh_f32_aa
#else
#define KERNEL tile_gelu_f32
#endif

static int run(int n, float lo, float hi, int tail) {  // tail: check that nothing past n is written
    float * x = memalign(128, n * 4 + 256), * y = memalign(128, n * 4 + 256);
    for (int i = 0; i < n + 32; i++) { x[i] = i < n ? lo + (hi - lo) * i / (n - 1) : 1e6f; y[i] = -7.0f; }
    KERNEL((uint8_t *) y, (const uint8_t *) x, n);
    float worst = 0, at = 0;
    int   odd = 0;
    for (int i = 0; i < n; i++) {
        const float want = 0.5f * x[i] * (1.0f + tanhf(0.797884561f * (x[i] + 0.044715f * x[i] * x[i] * x[i]))), d = fabsf(y[i] - want);
        if (!isfinite(y[i])) { odd++; } else if (d > worst) { worst = d; at = x[i]; }
    }
    int past = 0;
    for (int i = n; tail && i < n + 32; i++) past += y[i] != -7.0f;
    const int bad = !(worst < 0.002f) || odd || past;
    printf("gelutest: %d values from %.0f to %.0f: worst %.5f at %.3f, %d not finite, %d written past the end %s\n", n, lo, hi, worst, at, odd, past, bad ? "WRONG" : "ok");
    return bad;
}

int main(void) {
    SIM_ACQUIRE_HVX;
    int bad = run(4096, -6, 6, 0);
#ifdef HAS_GELU
    bad += run(4099, -8, 8, 1);  // a tail of 3
#endif
    bad += run(64, -60, 60, 0);
    printf("gelutest: %s\n", bad ? "FAIL" : "PASS");
    return bad;
}

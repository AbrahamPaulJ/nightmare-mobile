// Single-threaded stand-ins for QuRT's worker pool, the DMA queue and the HMX queue, so the WHOLE op
// (hmx-conv2d-snake-ops.c: plan, ring, chunks, kernels) runs on hexagon-sim. Force-included before everything.
#define HTP_DMA_H
#define HTP_WORKER_POOL_H
#define HMX_QUEUE_H
#include <stdint.h>
#include <stdbool.h>
#include <stddef.h>
#include <string.h>
#include <hexagon_types.h>

typedef struct { void * dst; const void * src; } dma_ptr;
typedef struct { int n; } dma_queue;
static inline dma_ptr dma_make_ptr(void * d, const void * s) { dma_ptr p = { d, s }; return p; }
static dma_ptr  fake_dma_fifo[256];  // pop hands back what was pushed, oldest first, as the real queue does
static unsigned fake_dma_in, fake_dma_out;
static inline bool dma_queue_push(dma_queue * q, dma_ptr p, size_t ds, size_t ss, size_t row, size_t n) {
    fake_dma_fifo[fake_dma_in++ % 256] = p;
    for (size_t i = 0; i < n; ++i) memcpy((uint8_t *) p.dst + i * ds, (const uint8_t *) p.src + i * ss, row);
    return true;
}
static inline bool dma_queue_push_ddr_to_vtcm(dma_queue * q, dma_ptr p, size_t ds, size_t ss, size_t n) { return dma_queue_push(q, p, ds, ss, ss, n); }
static inline bool dma_queue_push_vtcm_to_ddr(dma_queue * q, dma_ptr p, size_t ds, size_t ss, size_t n) { return dma_queue_push(q, p, ds, ss, ds, n); }
static inline dma_ptr dma_queue_pop(dma_queue * q) { dma_ptr p = { 0, 0 }; return fake_dma_out == fake_dma_in ? p : fake_dma_fifo[fake_dma_out++ % 256]; }

typedef void (*worker_callback_t)(unsigned int n, unsigned int i, void *);
typedef void * worker_pool_context_t;
static inline int worker_pool_run_func(worker_pool_context_t c, worker_callback_t f, void * d, unsigned int n) {
    for (unsigned int i = 0; i < n; ++i) f(n, i, d);
    return 0;
}

typedef void (*hmx_queue_func)(void *);
struct hmx_queue { int x; };
struct hmx_queue_desc { hmx_queue_func func; void * data; };
static inline struct hmx_queue_desc hmx_queue_make_desc(hmx_queue_func f, void * d) { struct hmx_queue_desc r = { f, d }; return r; }
static inline bool hmx_queue_push(struct hmx_queue * q, struct hmx_queue_desc d) { d.func(d.data); return true; }
static inline struct hmx_queue_desc hmx_queue_pop(struct hmx_queue * q) { struct hmx_queue_desc r = { 0, 0 }; return r; }
static inline void hmx_queue_suspend(struct hmx_queue * q) {}

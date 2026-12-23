#include "dma-queue.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int transfers;

void test_dma(void * p) {
    const dma_descriptor_1d * one = p;
    transfers++;
    if (one->desc_size == 0) {
        memcpy(one->dst, one->src, one->size);
    } else {
        const dma_descriptor_2d * d = p;
#if __HVX_ARCH__ < 75
        const size_t rows = d->nrows;
#else
        const size_t rows = d->nrows_lo | (size_t) d->nrows_hi << 8;
#endif
        for (size_t i = 0; i < rows; i++) {
            memcpy((uint8_t *) d->dst + i * d->dst_stride, (const uint8_t *) d->src + i * d->src_stride, d->row_size);
        }
    }
    ((dma_descriptor_1d *) p)->done = 1;
}

static uint8_t * filled(size_t n) {
    uint8_t * p = malloc(n);
    for (size_t i = 0; i < n; i++) p[i] = (uint8_t) (1 + (i * 31 + (i >> 9) + (i >> 17)) % 255);  // never 0: 0 means not written
    return p;
}

static dma_queue * queue(size_t capacity) {
    void * mem = NULL;
    if (posix_memalign(&mem, dma_queue_alignof(), dma_queue_sizeof(capacity))) exit(3);
    return dma_queue_init(mem, capacity, 0, 0, NULL);
}

// one push of rows from src, packed at dst; `by_dma`: it must still be the DMA that does it, not the slower HVX copy
static int copy(const char * what, size_t dst_stride, size_t src_stride, size_t row, size_t rows, int by_dma) {
    const size_t ns = (rows - 1) * src_stride + row, nd = (rows - 1) * dst_stride + row;
    uint8_t * src = filled(ns), * dst = calloc(nd, 1);
    dma_queue * q = queue(8);
    transfers = 0;
    const bool   ok     = dma_queue_push(q, dma_make_ptr(dst, src), dst_stride, src_stride, row, rows);
    const size_t depth  = dma_queue_depth(q);
    const bool   popped = dma_queue_pop(q).dst == dst && dma_queue_empty(q);
    size_t       wrong  = 0;
    for (size_t i = 0; i < rows; i++) {
        for (size_t j = 0; j < row; j++) wrong += dst[i * dst_stride + j] != src[i * src_stride + j];
    }
    const int bad = !ok || depth != 1 || !popped || wrong || transfers != by_dma;
    printf("%s %-46s %zu bytes wrong, %zu in the queue, %d by DMA\n", bad ? "FAIL" : "ok  ", what, wrong, depth, transfers);
    free(src); free(dst); free(q);
    return bad;
}

int main(void) {
    int bad = 0;
#if TEST == 213
    bad |= copy("65,536 x 255, under 16 MB", 65536, 65536, 65536, 255, 1);
    bad |= copy("65,536 x 256, 16 MB", 65536, 65536, 65536, 256, 0);
    bad |= copy("65,536 x 384, Anima's decoder at 1024x1024", 65536, 65536, 65536, 384, 0);
    bad |= copy("one row of 20,000,000", 20000000, 20000000, 20000000, 1, 0);
    bad |= copy("4,096 x 64, an ordinary one", 4096, 8192, 4096, 64, 1);
#elif TEST == 214
    bad |= copy("65,536 x 384", 65536, 65536, 65536, 384, 1);
    bad |= copy("64 x 3, 16,777,215 apart", 64, 16777215, 64, 3, 1);
    bad |= copy("64 x 3, 16,777,216 apart", 64, 16777216, 64, 3, 0);
    bad |= copy("64 x 65,535", 64, 128, 64, 65535, 1);
    bad |= copy("64 x 65,536", 64, 128, 64, 65536, 0);
    bad |= copy("one row of 20,000,000", 20000000, 20000000, 20000000, 1, 0);
#elif TEST == 215
    static uint8_t small[7][64], from[64];
    dma_queue * q = queue(8);
    for (int i = 0; i < 7; i++) {
        if (!dma_queue_push(q, dma_make_ptr(small[i], from), 64, 64, 64, 1)) { printf("FAIL the queue took %d\n", i); return 1; }
    }
    const size_t row = 4096, rows = 5, stride = 65536;
    uint8_t *    src = filled((rows - 1) * stride + row), * dst = calloc(rows, row);
    const bool   full = dma_queue_push(q, dma_make_ptr(dst, src), row, stride, row, rows);
    size_t       written = 0;
    for (size_t i = 0; i < rows * row; i++) written += dst[i] != 0;
    printf("%s a full queue: %s, %zu bytes written\n", full || written ? "FAIL" : "ok  ", full ? "taken" : "refused", written);
    bad |= full || written;
    dma_queue_flush(q);
    const bool again = dma_queue_push(q, dma_make_ptr(dst, src), row, stride, row, rows);
    int        wrong = 0;
    for (size_t i = 0; i < rows; i++) wrong += memcmp(dst + i * row, src + i * stride, row) != 0;
    printf("%s after a flush: %s, %d rows wrong\n", !again || wrong ? "FAIL" : "ok  ", again ? "taken" : "refused", wrong);
    bad |= !again || wrong;
#endif
    return bad;
}

#!/bin/bash
# run.sh <dma-queue.c>: dma_queue_push_wide copies every byte and never prefetches past the rows it reads (GitHub #148)
set -e
B=$(mktemp -d); { cat <<'X'
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
typedef struct { uint8_t b[128]; } HVX_UVector;
typedef struct { void * dst; const void * src; } dma_ptr;
typedef struct { int done; } dma_descriptor_2d;
typedef struct { uint32_t pop_idx, push_idx, idx_mask; dma_descriptor_2d * desc; } dma_ring;
typedef struct { dma_ring * ring; } dma_queue;
static const uint8_t * lo, * hi; static size_t stride_, row_; static long past, fetched;
static void dmpoll(void) {}
static bool dma_is_vtcm(dma_queue * q, const void * p) { (void) q; (void) p; return false; }
static bool dma_queue_push_single_2d(dma_queue * q, dma_ptr d, size_t a, size_t b, size_t c, size_t n) { (void) q; (void) d; (void) a; (void) b; (void) c; return n == 0; }
static void hex_l2fetch(const void * p, uint32_t w, uint32_t s, uint32_t h) {
    const uint8_t * a = p; (void) w; fetched++;
    for (uint32_t i = 0; i < h; i++) { const uint8_t * l = a + (size_t) i * s; if (l < lo || l >= hi || (size_t) (l - lo) % stride_ >= row_) past++; }
}
X
sed -n '/^bool dma_queue_push_wide/,/^}/p' "$1" | tr -d '\r'
cat <<'X'
int main(void) {
    static const struct { size_t spatial, count, rows; const char * what; } c[] = {  // floats a channel, floats in the chunk, channels
        { 802816, 64, 96, "896x896, last chunk" },   { 811008, 1024, 96, "1152x704, last chunk" }, { 819200, 1984, 96, "1280x640, last chunk" },
        { 798720, 3200, 96, "832x960, last chunk" }, { 802816, 7232, 96, "896x896, first chunk" }, { 16384, 8192, 512, "MOSS, 2 x 8192 a row" },
        { 20000, 3104, 7, "rows of 12,416 bytes" },  { 20000, 1000, 5, "a tail that is no whole vector" } };
    int bad = 0;
    for (size_t k = 0; k < sizeof(c) / sizeof(c[0]); k++) {
        const size_t st = c[k].spatial * 4, row = c[k].count * 4, n = c[k].rows, size = (n - 1) * st + row;
        uint8_t * src = malloc(size), * dst = calloc(n, row); for (size_t i = 0; i < size; i++) src[i] = (uint8_t) (i * 31 + (i >> 9));
        dma_ring r = { 0, 0, 7, 0 }; dma_queue q = { &r }; dma_ptr p = { dst, src };
        lo = src; hi = src + size; stride_ = st; row_ = row; past = fetched = 0;
        const bool ok = dma_queue_push_wide(&q, p, row, st, row, n);
        int diff = 0; for (size_t i = 0; i < n; i++) diff += memcmp(dst + i * row, src + i * st, row) != 0;
        printf("%-32s rows of %5zu bytes: %d rows wrong, %ld lines prefetched outside the rows, %ld prefetches\n", c[k].what, row, diff, past, fetched);
        bad |= !ok || diff || past; free(src); free(dst);
    }
    return bad;
}
X
} > $B/t.c
grep -q '^bool dma_queue_push_wide' $B/t.c || { echo "the function was not found"; exit 3; }
gcc -O1 -w $B/t.c -o $B/t && $B/t

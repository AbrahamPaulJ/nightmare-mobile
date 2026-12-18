#if defined(__ARM_NEON) && defined(__aarch64__)
#include <arm_neon.h>
// nightmare (dit/147): the byte-by-byte repacks with NEON, one tile of 32 rows whose blocks are `stride` bytes apart. The same tiles.
static inline void nm_transpose_16x16_u8(const uint8x16_t in[16], uint8_t * dst, size_t dst_stride) {
    uint8x16_t a[16], b[16];
    for (int i = 0; i < 8; i++) { a[2 * i] = vzip1q_u8(in[i], in[i + 8]); a[2 * i + 1] = vzip2q_u8(in[i], in[i + 8]); }
    for (int i = 0; i < 8; i++) { b[2 * i] = vzip1q_u8(a[i], a[i + 8]); b[2 * i + 1] = vzip2q_u8(a[i], a[i + 8]); }
    for (int i = 0; i < 8; i++) { a[2 * i] = vzip1q_u8(b[i], b[i + 8]); a[2 * i + 1] = vzip2q_u8(b[i], b[i + 8]); }
    for (int i = 0; i < 8; i++) {
        vst1q_u8(dst + (size_t) (2 * i) * dst_stride, vzip1q_u8(a[i], a[i + 8]));
        vst1q_u8(dst + (size_t) (2 * i + 1) * dst_stride, vzip2q_u8(a[i], a[i + 8]));
    }
}

// 16 bytes of nibbles a row, low half = values 0 to 15, high half = 16 to 31 -> tile byte [pair of values][row]
static inline void nm_repack_tile_nibbles(const uint8_t * src, size_t stride, uint8_t * tile) {
    const uint8x16_t m = vdupq_n_u8(0x0f);
    for (int h = 0; h < 2; h++) {
        uint8x16_t in[16];
        for (int r = 0; r < 16; r++) {
            const uint8x16_t q  = vld1q_u8(src + (size_t) (h * 16 + r) * stride);
            const uint8x16_t lo = vandq_u8(q, m), hi = vshrq_n_u8(q, 4);
            const uint8x16_t e = vuzp1q_u8(lo, hi), o = vuzp2q_u8(lo, hi);
            in[r] = vsliq_n_u8(e, o, 4);
        }
        nm_transpose_16x16_u8(in, tile + h * 16, 32);
    }
}

// 32 int8 a row -> tile u16 [pair of values][row]
static inline void nm_repack_tile_q8(const uint8_t * src, size_t stride, uint8_t * tile) {
    for (int h = 0; h < 4; h++) {          // 8 rows at a time
        for (int c = 0; c < 2; c++) {      // 8 pairs at a time
            uint16x8_t a[8], b[8];
            for (int r = 0; r < 8; r++) a[r] = vreinterpretq_u16_u8(vld1q_u8(src + (size_t) (h * 8 + r) * stride + c * 16));
            for (int i = 0; i < 4; i++) { b[2 * i] = vzip1q_u16(a[i], a[i + 4]); b[2 * i + 1] = vzip2q_u16(a[i], a[i + 4]); }
            for (int i = 0; i < 4; i++) { a[2 * i] = vzip1q_u16(b[i], b[i + 4]); a[2 * i + 1] = vzip2q_u16(b[i], b[i + 4]); }
            for (int i = 0; i < 4; i++) {
                vst1q_u8(tile + (c * 8 + 2 * i) * 64 + h * 16, vreinterpretq_u8_u16(vzip1q_u16(a[i], a[i + 4])));
                vst1q_u8(tile + (c * 8 + 2 * i + 1) * 64 + h * 16, vreinterpretq_u8_u16(vzip2q_u16(a[i], a[i + 4])));
            }
        }
    }
}
#define NM_REPACK_NEON 1
#else
#define NM_REPACK_NEON 0
#endif

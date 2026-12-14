// Simulator check of dit/115's tile-layout fixes: our repacked Q4_0 / Q8_0 / F8_E4M3 tiles, after the HVX fix,
// must equal upstream llama.cpp's repacked tiles byte for byte (the layout upstream's requantizer reads).
#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <hexagon_types.h>
#include <hexagon_protos.h>
#include <hvx_hexagon_protos.h>

typedef HVX_Vector HV;

// --- the fixes, copied from htp/matmul-w8a8.c ---
static void fix_q4_0(uint8_t * tile) {
    const HV m0f = Q6_Vb_vsplat_R(0x0F);
    for (int v = 0; v < 4; ++v) {
        HV V = ((HV *) tile)[v];
        HV L = Q6_V_vand_VV(V, m0f);
        HV H = Q6_Vub_vlsr_VubR(V, 4);
        HVX_VectorPair W = Q6_W_vshuff_VVR(H, L, -1);
        HV A = Q6_Vh_vshuff_Vh(Q6_V_lo_W(W));
        HV B = Q6_Vh_vshuff_Vh(Q6_V_hi_W(W));
        ((HV *) tile)[v] = Q6_V_vor_VV(A, Q6_Vh_vasl_VhR(B, 4));
    }
}
static void fix_q8_0(uint8_t * tile) {
    for (int v = 0; v < 8; ++v) {
        ((HV *) tile)[v] = Q6_Vh_vshuff_Vh(((HV *) tile)[v]);
    }
}
static void fix_f8(uint8_t * tile) {
    const HV keep = Q6_V_vsplat_R(0xff0000ff);
    const HV b1   = Q6_V_vsplat_R(0x0000ff00);
    const HV b2   = Q6_V_vsplat_R(0x00ff0000);
    for (int v = 0; v < 8; ++v) {
        HV V = ((HV *) tile)[v];
        HV r = Q6_V_vand_VV(V, keep);
        r = Q6_V_vor_VV(r, Q6_V_vand_VV(Q6_Vuw_vlsr_VuwR(V, 8), b1));
        r = Q6_V_vor_VV(r, Q6_V_vand_VV(Q6_Vw_vasl_VwR(V, 8), b2));
        ((HV *) tile)[v] = r;
    }
}

static uint32_t seed = 1;
static uint8_t rnd8(void) { seed = seed * 1664525u + 1013904223u; return (uint8_t) (seed >> 24); }

static uint8_t ours[1152] __attribute__((aligned(128)));
static uint8_t ups[1152] __attribute__((aligned(128)));

int main(void) {
    int bad = 0;
    // one tile: 32 rows (output columns) x 32 k, values q[row][k]
    for (int trial = 0; trial < 4; ++trial) {
        uint8_t q[32][32];
        // Q4_0: nibbles 0..15. Ours: byte cp*32+row = q[row][2cp] | q[row][2cp+1] << 4 (ggml-hexagon.cpp repack_q4_0_tiled).
        // Upstream (htp-repack.cpp repack_4bit_wb_row) from block qs[i] = q[i] | q[i+16] << 4:
        //   tile[b*128 + row*4 + j] for b 0..3 = (q[8b'..]) as in the four statements below.
        for (int r = 0; r < 32; ++r) for (int k = 0; k < 32; ++k) q[r][k] = rnd8() & 15;
        memset(ours, 0, sizeof(ours)); memset(ups, 0, sizeof(ups));
        for (int cp = 0; cp < 16; ++cp) for (int r = 0; r < 32; ++r) ours[cp * 32 + r] = (uint8_t) (q[r][2 * cp + 1] << 4 | q[r][2 * cp]);
        for (int r = 0; r < 32; ++r) {
            uint8_t qs[16];
            for (int i = 0; i < 16; ++i) qs[i] = (uint8_t) (q[r][i] | q[r][i + 16] << 4);
            for (int j = 0; j < 4; ++j) {
                ups[0 * 128 + r * 4 + j] = (uint8_t) (((qs[4 + j] & 0x0F) << 4) | (qs[0 + j] & 0x0F));
                ups[1 * 128 + r * 4 + j] = (uint8_t) (((qs[12 + j] & 0x0F) << 4) | (qs[8 + j] & 0x0F));
                ups[2 * 128 + r * 4 + j] = (uint8_t) ((qs[4 + j] & 0xF0) | (qs[0 + j] >> 4));
                ups[3 * 128 + r * 4 + j] = (uint8_t) ((qs[12 + j] & 0xF0) | (qs[8 + j] >> 4));
            }
        }
        fix_q4_0(ours);
        if (memcmp(ours, ups, 512) != 0) { printf("Q4_0 trial %d MISMATCH\n", trial); bad++; }

        // Q8_0: ours byte cp*64 + 2*row + {0,1} = q[row][2cp + {0,1}]; upstream byte p*128 + row*4 + j = q[row][4p + j].
        for (int r = 0; r < 32; ++r) for (int k = 0; k < 32; ++k) q[r][k] = rnd8();
        for (int cp = 0; cp < 16; ++cp) for (int r = 0; r < 32; ++r) {
            ours[cp * 64 + 2 * r + 0] = q[r][2 * cp];
            ours[cp * 64 + 2 * r + 1] = q[r][2 * cp + 1];
        }
        for (int p = 0; p < 8; ++p) for (int r = 0; r < 32; ++r) for (int j = 0; j < 4; ++j) ups[p * 128 + r * 4 + j] = q[r][4 * p + j];
        fix_q8_0(ours);
        if (memcmp(ours, ups, 1024) != 0) { printf("Q8_0 trial %d MISMATCH\n", trial); bad++; }

        // F8: ours (f8_e4m3_tile_offset) tile_row = (col/4)*4 + row/8, tile_col = (row%8)*4 + {0,2,1,3}[col%4];
        // upstream byte p*128 + row*4 + j = q[row][4p + j].
        static const uint8_t lane[4] = { 0, 2, 1, 3 };
        for (int r = 0; r < 32; ++r) for (int k = 0; k < 32; ++k) q[r][k] = rnd8();
        for (int r = 0; r < 32; ++r) for (int c = 0; c < 32; ++c) {
            const int tr = (c / 4) * 4 + r / 8, tc = (r % 8) * 4 + lane[c % 4];
            ours[tr * 32 + tc] = q[r][c];
        }
        for (int p = 0; p < 8; ++p) for (int r = 0; r < 32; ++r) for (int j = 0; j < 4; ++j) ups[p * 128 + r * 4 + j] = q[r][4 * p + j];
        fix_f8(ours);
        if (memcmp(ours, ups, 1024) != 0) { printf("F8 trial %d MISMATCH\n", trial); bad++; }
    }
    printf("fixtest: %s (%d mismatches)\n", bad ? "FAIL" : "PASS", bad);
    return bad;
}

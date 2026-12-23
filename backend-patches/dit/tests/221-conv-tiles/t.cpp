// dit/221: args <hmx units> <arch> <INT8 only>. A session that refuses convolutions runs them as IM2COL + MUL_MAT over a plain view of the weight, so there
// the weight must be stored plain: element 1 of a [3, 3, 64, 32] weight is x = 1 of the first filter. As tiles it is another filter's.
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <vector>
#include "ggml.h"
struct ggml_hexagon_session { uint32_t n_hmx; };
static int opt_arch, opt_hmx_i8only;
#define HTP_CONV2D_TILE_BYTES 2048
static uint32_t hex_round_up(uint32_t n, uint32_t m) { return (n + m - 1) / m * m; }
extern "C" bool ggml_is_contiguous(const ggml_tensor *) { return true; }
#include "fns.inc"
#include "cond.inc"
#include "supp.inc"

int main(int argc, char ** argv) {
    ggml_hexagon_session sess = { (uint32_t) atoi(argv[1]) };
    opt_arch = atoi(argv[2]); opt_hmx_i8only = atoi(argv[3]);
    ggml_tensor w = {}, x = {}, op = {};
    w.type = GGML_TYPE_F16; w.ne[0] = w.ne[1] = 3; w.ne[2] = 64; w.ne[3] = 32;
    x.type = op.type = GGML_TYPE_F32; op.op = GGML_OP_CONV_2D; op.src[0] = &w; op.src[1] = &x;
    const bool runs = ggml_hexagon_supported_conv2d(&sess, &op), set = set_tiles(&w, &sess), get = get_tiles(&w, &sess);
    std::vector<ggml_fp16_t> src(3 * 3 * 64 * 32), dst(src.size());
    for (size_t i = 0; i < src.size(); i++) { src[i] = (ggml_fp16_t) i; }
    if (set) { repack_conv2d_f16_hmx_data(dst.data(), src.data(), 3, 3, 64, 32); } else { dst = src; }
    const bool ok = set == get && set == runs && (runs ? dst[2048] == 1 : dst[1] == 1);
    printf("hmx %s arch %s int8-only %s: convolutions %s, weight stored %s, read back %s, element 1 is %u: %s\n", argv[1], argv[2], argv[3], runs ? "run" : "refused",
           set ? "as tiles" : "plain", get ? "as tiles" : "plain", dst[1], ok ? "ok" : "WRONG");
    return ok ? 0 : 1;
}

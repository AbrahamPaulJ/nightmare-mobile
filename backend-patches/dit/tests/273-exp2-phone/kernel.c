// built twice: SWEEP=sweep_before and SWEEP=sweep_after, each against its own hvx-exp.h (the one before dit/273, the one after)
#include <stdint.h>
#include <string.h>
#include "hvx-utils.h"
#include "hvx-exp.h"
__attribute__((noinline)) void SWEEP(const uint8_t * in, uint8_t * out, int bytes) {
    for (int i = 0; i + 128 <= bytes; i += 128) hvx_vmemu(out + i) = hvx_vec_exp2_f16(hvx_vmemu(in + i));
}

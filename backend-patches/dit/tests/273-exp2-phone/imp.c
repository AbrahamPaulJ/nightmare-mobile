#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <hexagon_types.h>
#include <hexagon_protos.h>
#include <HAP_power.h>
#include <qurt.h>
#include <qurt_hvx.h>
#include "exp2t.h"
void sweep_before(const uint8_t *, uint8_t *, int);
void sweep_after(const uint8_t *, uint8_t *, int);
static int client;
int exp2t_open(const char * uri, remote_handle64 * h) { (void) uri; *h = (remote_handle64) (uintptr_t) &client; return 0; }
int exp2t_close(remote_handle64 h) { (void) h; return 0; }
AEEResult exp2t_sweep(remote_handle64 h, const unsigned char * x, int nx, unsigned char * a, int na, unsigned char * b, int nb, unsigned char * f, int nf) {
    (void) h;
    if (nx % 128 || na < nx || nb < nx || nf < 512) return 14;
    HAP_power_request_t r; memset(&r, 0, sizeof(r)); r.type = HAP_power_set_HVX; r.hvx.power_up = 1;
    int e = HAP_power_set(&client, &r); if (e) return 0x100 + (e & 0xff);
    if ((e = qurt_hvx_lock(QURT_HVX_MODE_128B))) return 0x200 + (e & 0xff);
    sweep_before(x, a, nx); sweep_after(x, b, nx);
    volatile int raw_bits = 0x5082, one_bits = 0x3c00;  // volatile: worked out by the vector unit, not by the compiler
    const HVX_Vector raw = Q6_Vh_vsplat_R(raw_bits), one = Q6_Vh_vsplat_R(one_bits), one_q = Q6_Vqf16_vadd_VhfVhf(one, Q6_V_vzero());
    HVX_Vector v[4] = { one_q, Q6_Vhf_equals_Vqf16(raw), Q6_Vhf_equals_Vqf16(Q6_Vqf16_vmpy_Vqf16Vqf16(raw, one_q)), Q6_Vhf_equals_Vqf16(Q6_Vqf16_vmpy_Vqf16Vhf(one_q, Q6_Vh_vsplat_R(0x090c))) };
    memcpy(f, v, 512);
    qurt_hvx_unlock();
    r.hvx.power_up = 0; HAP_power_set(&client, &r);
    return 0;
}

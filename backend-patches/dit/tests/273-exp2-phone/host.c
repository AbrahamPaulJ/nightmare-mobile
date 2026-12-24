// exp2run <v79>: every fp16 value from -0 to -24 through hvx_vec_exp2_f16 on the phone's own NPU, against libm. No model; one call.
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include "remote.h"
#include "exp2t.h"
int main(int c, char ** v) {
    const char * arch = c > 1 ? v[1] : "v79";
    struct remote_rpc_control_unsigned_module u = { .domain = CDSP_DOMAIN_ID, .enable = 1 };
    int e = remote_session_control(DSPRPC_CONTROL_UNSIGNED_MODULE, &u, sizeof(u));
    if (e) { printf("ERROR unsigned module 0x%x\n", e); return 1; }
    char uri[256]; snprintf(uri, sizeof(uri), "file:///libexp2t-%s.so?exp2t_skel_handle_invoke&_modver=1.0&_dom=cdsp", arch);
    remote_handle64 h = 0;
    if ((e = exp2t_open(uri, &h))) { printf("ERROR open 0x%x\n", e); return 1; }
    enum { LAST = 0xCE00, N = (LAST - 0x8000 + 64) / 64 * 64 };  // -24 = 0xCE00
    static uint16_t x[N], a[N], b[N], f[256];
    for (int i = 0; i < N; i++) x[i] = 0x8000 + (i <= LAST - 0x8000 ? i : 0);
    e = exp2t_sweep(h, (unsigned char *) x, sizeof(x), (unsigned char *) a, sizeof(a), (unsigned char *) b, sizeof(b), (unsigned char *) f, sizeof(f));
    if (e) { printf("ERROR sweep 0x%x\n", e); exp2t_close(h); return 1; }
#define H(z) ({ __fp16 q_; uint16_t w_ = (z); memcpy(&q_, &w_, 2); (float) q_; })
    printf("%s format: qf16 of 1.0 is 0x%04x; 0x5082 taken as qf16 is %g, times 1.0 %g; fp16 0x090c times 1.0 %g\n", arch, f[0], H(f[64]), H(f[128]), H(f[192]));
    for (int w = 0; w < 2; w++) {
        const uint16_t * o = w ? b : a; const char * nm = w ? "with dit/273" : "as shipped  ";
        for (int k = 0; k < 14; k++) {  // below -14 the result is subnormal: rounding alone is large there
            double worst = 0, at = 0, sum = 0; int n = 0;
            for (int i = 0; i <= LAST - 0x8000; i++) { const float t = H(x[i]); if (!(t <= -k && t > -k - 1)) continue; if (k == 0 && t > -0.0009765625f) continue;
                const double r = H(o[i]) / exp2(t) - 1; sum += r; n++; if (fabs(r) > fabs(worst)) { worst = r; at = t; } }
            printf("%s %s x %3d to %3d: worst %+.5f at %.5f, mean %+.5f (%d values)\n", arch, nm, -k, -k - 1, worst, at, sum / n, n);
        }
    }
    FILE * o = fopen("exp2.bin", "wb"); if (o) { fwrite(x, 2, N, o); fwrite(a, 2, N, o); fwrite(b, 2, N, o); fclose(o); }
    printf("DONE\n"); exp2t_close(h); return 0;
}

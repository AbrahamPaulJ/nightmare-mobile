// The norm, factor and rotation in one operation with a row of factors for each head, against plain C. One thread's cycles.
#include "simcommon.h"
#include "qknorm-rope-ops.c"
#include "qkr_ref.h"
int main(void) {
    SIM_ACQUIRE_HVX; sim_start(1);
    enum { HD = 128, NH = 12, L = 70 };
    float * x = memalign(128, HD * NH * L * 4), * g = memalign(128, HD * NH * 4), * th = memalign(128, 2 * HD * L * 4), * y = memalign(128, HD * NH * L * 4), * r = memalign(128, HD * NH * L * 4);
    int bad = 0;
    for (int rows = 1; rows <= NH; rows += NH - 1) for (int amp = 0; amp < 3; amp++) {
        const float a = amp == 0 ? 1.0f : amp == 1 ? 0.01f : 60.0f;
        for (int i = 0; i < HD * NH * L; i++) x[i] = a * gauss();
        for (int i = 0; i < HD * NH; i++) g[i] = 1.0f + 0.7f * frnd() + (i / HD) * 0.3f;
        for (int t = 0; t < L; t++) for (int j = 0; j < HD / 2; j++) {
            const float an = (j < 63 ? (float) (t * 5 % 16) / (1 + j % 21 * 7) : 0.0f);
            th[(t * HD / 2 + j) * 4] = cosf(an); th[(t * HD / 2 + j) * 4 + 1] = 7; th[(t * HD / 2 + j) * 4 + 2] = sinf(an); th[(t * HD / 2 + j) * 4 + 3] = 7;
        }
        struct htp_tensor sx = tens(x, HTP_TYPE_F32, 4, HD, NH, L, 1), sg = tens(g, HTP_TYPE_F32, 4, HD, rows, 1, 1), st = tens(th, HTP_TYPE_F32, 4, 2 * HD, L, 1, 1), sy = tens(y, HTP_TYPE_F32, 4, HD, L, NH, 1);
        octx.src[0] = &sx; octx.src[1] = &sg; octx.src[2] = &st; octx.dst = &sy; octx.op = HTP_OP_QKNORM_ROPE;
        const float eps = 1e-6f; memcpy(&octx.op_params[0], &eps, 4);
        memset(y, 0x7f, HD * NH * L * 4);
        const uint64_t c0 = hexagon_sim_read_pcycles();
        const int rc = op_qknorm_rope(&octx);
        const uint64_t c1 = hexagon_sim_read_pcycles();
        qkr_ref(r, x, g, rows, th, HD, NH, L, 0, L, eps);
        double e = 0, n = 0, worst = 0;
        for (int i = 0; i < HD * NH * L; i++) { const double f = y[i] - r[i]; e += f * f; n += (double) r[i] * r[i]; if (fabs(f) > worst) worst = fabs(f); }
        const double rel = sqrt(e / n);
        const int ok = rc == HTP_STATUS_OK && rel < 1e-4;
        bad += !ok;
        printf("qkrtest: rows of factors %d, size %.2f: rc %d rel-err %.2e worst %.2e, %u cycles a row %s\n", rows, a, rc, rel, worst, (unsigned) ((c1 - c0) / (NH * L)), ok ? "ok" : "WRONG");
    }
    printf("qkrtest: %s\n", bad ? "FAIL" : "PASS");
    return bad;
}

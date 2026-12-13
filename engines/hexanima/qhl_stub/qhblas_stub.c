/* See qhblas_hmx.h: no-op stand-ins for the four QHL HMX calls of HexAnima's probe/bench entry points. */
#include "qhblas_hmx.h"
int qhblas_hmx_transfer_row_ahf(const void *s, void *d, uint32_t k) { (void)s; (void)d; (void)k; return -1; }
int qhblas_hmx_transfer_column_ahf(const void *s, void *d, uint32_t k, uint32_t n) { (void)s; (void)d; (void)k; (void)n; return -1; }
int qhblas_hmx_matrix_matrix_mpy_ahf(const void *a, const void *b, void *o, void *c, uint32_t m, uint32_t k, uint32_t n) {
  (void)a; (void)b; (void)o; (void)c; (void)m; (void)k; (void)n; return -1;
}
int qhblas_hmx_matrix_matrix_mpy_hf_sm(const void *a, uint32_t ac, const void *b, uint32_t bc, void *o, uint32_t f, const void *x) {
  (void)a; (void)ac; (void)b; (void)bc; (void)o; (void)f; (void)x; return -1;
}

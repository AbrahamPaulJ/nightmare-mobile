/* Stand-in for Qualcomm's QHL HMX header (libs/qhl_hmx), which HexAnima does not ship (their THIRD_PARTY.md).
 * Only mega_probe / mega_bench call these (hexagon/mega/mega_imp.c, gemm.c), developer probes that nothing in
 * Nightmare's route reaches: the block path (blk.c, kern.c, gemm2.c, hmx8.S, hmxacc.S) is HexAnima's own code.
 * The stubs in qhblas_stub.c do nothing; a probe that called them would report a wrong error, never crash. */
#ifndef NM_QHBLAS_HMX_STUB_H
#define NM_QHBLAS_HMX_STUB_H
#include <stdint.h>
int qhblas_hmx_transfer_row_ahf(const void *src, void *dst, uint32_t k);
int qhblas_hmx_transfer_column_ahf(const void *src, void *dst, uint32_t k, uint32_t n);
int qhblas_hmx_matrix_matrix_mpy_ahf(const void *a, const void *b, void *o, void *c, uint32_t m, uint32_t k, uint32_t n);
int qhblas_hmx_matrix_matrix_mpy_hf_sm(const void *a, uint32_t ac, const void *b, uint32_t bc, void *o, uint32_t f, const void *x);
#endif

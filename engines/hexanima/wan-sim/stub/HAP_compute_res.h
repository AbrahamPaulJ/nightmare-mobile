/* Simulator stand-in: one 8 MB VTCM, always granted. */
#pragma once
#include <stdint.h>
typedef struct { int x; } compute_res_attr_t;
extern uint8_t *g_sim_vtcm;
static inline int HAP_compute_res_attr_init(compute_res_attr_t *a) { a->x = 0; return 0; }
static inline int HAP_compute_res_attr_set_vtcm_param(compute_res_attr_t *a, unsigned s, int p) { return 0; }
static inline int HAP_compute_res_attr_set_hmx_param(compute_res_attr_t *a, int e) { return 0; }
static inline unsigned HAP_compute_res_acquire(compute_res_attr_t *a, unsigned t) { return 1; }
static inline void *HAP_compute_res_attr_get_vtcm_ptr(compute_res_attr_t *a) { return g_sim_vtcm; }
static inline int HAP_compute_res_release(unsigned c) { return 0; }
static inline int HAP_compute_res_hmx_lock(unsigned c) { return 0; }
static inline int HAP_compute_res_hmx_unlock(unsigned c) { return 0; }

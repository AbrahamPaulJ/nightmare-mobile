#pragma once
#ifndef TRUE
#define TRUE 1
#endif
enum { HAP_power_set_HMX = 1 };
typedef struct { int type; struct { int power_up; } hmx; } HAP_power_request_t;
static inline int HAP_power_set(void *c, HAP_power_request_t *r) { return 0; }

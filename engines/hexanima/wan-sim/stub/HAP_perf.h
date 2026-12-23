#pragma once
#include <stdint.h>
extern uint64_t g_sim_us;
static inline uint64_t HAP_perf_get_time_us(void) { return g_sim_us += 1000; }

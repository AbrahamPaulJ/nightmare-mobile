#pragma once
#include <stdint.h>
typedef uint64_t remote_handle64;
typedef unsigned long long uint64;
int mega_block(remote_handle64, const int *meta, int nmeta, int wfd, int bfd, const uint8_t *mod, int modlen, int *times, int ntimes, int *rc);

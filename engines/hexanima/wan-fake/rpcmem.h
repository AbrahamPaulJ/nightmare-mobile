// Stand-ins for the FastRPC headers, only for the wanrun check on an ARM Linux host (fakemega.cpp).
#pragma once
#define RPCMEM_HEAP_ID_SYSTEM 25
#define RPCMEM_DEFAULT_FLAGS 1
void rpcmem_init(void); void* rpcmem_alloc(int heap, unsigned flags, int size); void rpcmem_free(void* p); int rpcmem_to_fd(void* p);

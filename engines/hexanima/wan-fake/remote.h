#pragma once
#include <stddef.h>
#include <stdint.h>
typedef uint64_t remote_handle64;
enum { FASTRPC_MAP_FD = 2, CDSP_DOMAIN_ID = 3, DSPRPC_CONTROL_UNSIGNED_MODULE = 2 };
#define CDSP_DOMAIN "&_dom=cdsp"
struct remote_rpc_control_unsigned_module { int domain; int enable; };
int remote_session_control(uint32_t req, void* data, uint32_t len);
int fastrpc_mmap(int domain, int fd, void* p, int off, size_t len, int flags); int fastrpc_munmap(int domain, int fd, void* p, size_t len);

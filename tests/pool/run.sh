#!/bin/bash
# run.sh <worker-pool.c> <worker-pool.h>: the NPU's thread pool on this machine, with a worker sometimes held up between reading how many jobs there are
# and taking one (what a preempted DSP thread does). Exit 0 when every part of every job ran once. 4: hung, 5: a part left undone.
set -e
H=$(cd "$(dirname "$0")" && pwd); B=$(mktemp -d); tr -d '\r' < "$1" > $B/worker-pool.c; tr -d '\r' < "$2" > $B/worker-pool.h; cd $B
sed -i -E 's/^( *unsigned int (n|c) = atomic_load\(&pool->(n_jobs|claim)\);)$/\1 { extern void test_gap(void); test_gap(); }/' worker-pool.c
[ "$(grep -c test_gap worker-pool.c)" = 1 ] || { echo "the place for the gap was not found"; exit 3; }
cat > qurt.h <<'X'
#pragma once
#include <limits.h>
#include <linux/futex.h>
#include <pthread.h>
#include <sys/syscall.h>
#include <unistd.h>
typedef pthread_t qurt_thread_t;
typedef struct { void * a; size_t n; } qurt_thread_attr_t;
#define qurt_thread_attr_init(a)              ((void) (a))
#define qurt_thread_attr_set_stack_addr(p, v) ((void) (v))
#define qurt_thread_attr_set_stack_size(p, v) ((void) (v))
#define qurt_thread_attr_set_name(p, v)       ((void) (v))
#define qurt_thread_attr_set_priority(p, v)   ((void) (v))
#define qurt_thread_get_id()                  0
#define qurt_thread_get_priority(t)           ((void) (t), 100)
#define qurt_thread_set_priority(t, p)        ((void) (t), 0)
static inline int qurt_thread_create(qurt_thread_t * t, qurt_thread_attr_t * a, void (*f)(void *), void * d) { (void) a; return pthread_create(t, 0, (void * (*) (void *)) f, d); }
static inline int qurt_thread_join(qurt_thread_t t, int * s) { *s = 0; return pthread_join(t, 0); }
static inline void qurt_futex_wait(void * p, int v) { syscall(SYS_futex, p, FUTEX_WAIT_PRIVATE, v, 0, 0, 0); }
static inline void qurt_futex_wake(void * p, int n) { syscall(SYS_futex, p, FUTEX_WAKE_PRIVATE, n, 0, 0, 0); }
X
printf '#pragma once\n#define FARF(...) ((void) 0)\n' > HAP_farf.h
printf '#pragma once\ntypedef int AEEResult;\n' > AEEStdDef.h
printf '#pragma once\nenum { AEE_SUCCESS, AEE_EBADPARM, AEE_ENOMEMORY, AEE_EQURTTHREADCREATE, AEE_ENOMORE, AEE_EBADSTATE };\n' > AEEStdErr.h
gcc -O2 -w -I. "$H/t.c" worker-pool.c -lpthread -o t
timeout 90 ./t

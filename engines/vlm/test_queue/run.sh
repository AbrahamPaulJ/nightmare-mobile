#!/bin/bash
# dit/200's host test (backend-patches/dit/tests/200-work-queue) for llama.cpp's newer queue, which hands each part its thread.
# run.sh <work-queue.c> <work-queue.h>: exit 0 when every part of every job ran once
set -e
H=$(cd "$(dirname "$0")" && pwd); B=$(mktemp -d); tr -d '\r' < "$1" > $B/work-queue.c; tr -d '\r' < "$2" > $B/work-queue.h; cd $B
sed -i 's/^        prev_seqn = seqn;$/        prev_seqn = seqn; { extern void test_gap(void); test_gap(); }/' work-queue.c
grep -q test_gap work-queue.c || { echo "the place for the gap was not found"; exit 3; }
cat > hex-utils.h <<'X'
#pragma once
#include <sched.h>
#include <stddef.h>
#include <stdint.h>
#define HEX_L2_LINE_SIZE 128
static inline void hex_pause(void) { sched_yield(); }
static inline uint32_t hex_ceil_pow2(uint32_t x) { uint32_t p = 1; while (p < x) p <<= 1; return p; }
static inline size_t hex_align_up(size_t v, size_t a) { return (v + a - 1) / a * a; }
X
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
static inline int qurt_thread_create(qurt_thread_t * t, qurt_thread_attr_t * a, void (*f)(void *), void * d) { (void) a; return pthread_create(t, 0, (void * (*) (void *)) f, d); }
static inline int qurt_thread_join(qurt_thread_t t, int * s) { *s = 0; return pthread_join(t, 0); }
static inline void qurt_futex_wait(void * p, int v) { syscall(SYS_futex, p, FUTEX_WAIT_PRIVATE, v, 0, 0, 0); }
static inline void qurt_futex_wake(void * p, int n) { syscall(SYS_futex, p, FUTEX_WAKE_PRIVATE, n, 0, 0, 0); }
X
printf '#pragma once\n#define qurt_hvx_unlock() ((void) 0)\n' > qurt_hvx.h
cat > htp-thread.h <<'X'
#pragma once
#define HTP_MAX_NTHREADS 10
typedef void * dma_queue_t;
struct htp_thread_trace { int x; };
typedef struct { unsigned int tid; } htp_thread_t;
#define htp_thread_init(t, d, r) ((void) (t), (void) (d), (void) (r))
X
 printf '#pragma once\n#define FARF(...) ((void) 0)\n' > HAP_farf.h
gcc -O2 -w -I. "$H/t.c" work-queue.c -lpthread -o t || exit 3
timeout 90 ./t

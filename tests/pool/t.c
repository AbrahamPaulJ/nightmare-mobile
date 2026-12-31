// Patch 012: every part of every job runs exactly once, and worker_pool_run_func returns only when all are done. run.sh builds it with worker-pool.c.
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <time.h>
#include <unistd.h>
#include <pthread.h>
#include "worker-pool.h"
#define JOBS 60000
#define NT 6
static atomic_uchar ran[JOBS][NT];
static atomic_int at;
static unsigned slow(unsigned x) { x ^= x << 13; x ^= x >> 17; return x ^ (x << 5); }
static void busy(int us) { struct timespec a, b; clock_gettime(CLOCK_MONOTONIC, &a); do clock_gettime(CLOCK_MONOTONIC, &b); while ((b.tv_sec - a.tv_sec) * 1000000 + (b.tv_nsec - a.tv_nsec) / 1000 < us); }
void test_gap(void) { static __thread unsigned r; if (!r) r = (unsigned) (size_t) &r | 1; r = slow(r); if (r % 64 == 0) busy(30); }
static void part(unsigned n, unsigned i, void * data) { int j = (int) (size_t) data; if (slow(j * 7 + i + 1) % 8 == 0) busy(15); if (i < NT) atomic_fetch_add(&ran[j][i], 1); (void) n; }
static int twice(void) { int t = 0; for (int j = 0; j < JOBS; j++) for (int i = 0; i < NT; i++) t += ran[j][i] > 1; return t; }
static void * watch(void * x) {
    for (int last = -1;;) {
        struct timespec s = { 2, 0 }; nanosleep(&s, 0);
        const int j = atomic_load(&at);
        if (j == last) { printf("HUNG in job %d, parts done:", j); for (int i = 0; i < NT; i++) printf(" %d", ran[j][i]); puts(""); fflush(stdout); _exit(4); }
        last = j;
    }
    return x;
}
int main(void) {
    pthread_t w; pthread_create(&w, 0, watch, 0);
    worker_pool_context_t q; if (worker_pool_init(&q, NT)) return 2;
    for (int j = 0; j < JOBS; j++) {
        atomic_store(&at, j);
        const unsigned n = 1 + slow(j + 1) % NT;
        if (j % 400 == 399) busy(100);
        if (worker_pool_run_func(q, part, (void *) (size_t) j, n)) { puts("job refused"); return 2; }
        for (unsigned i = 0; i < n; i++) if (!atomic_load(&ran[j][i])) { printf("UNFINISHED: job %d of %u parts was called finished, part %u was not done\n", j, n, i); fflush(stdout); _exit(5); }
        for (unsigned i = n; i < NT; i++) if (atomic_load(&ran[j][i])) { printf("job %d of %u parts ran a part %u\n", j, n, i); fflush(stdout); _exit(6); }
    }
    worker_pool_release(&q);
    const int t = twice();
    printf("ok: %d jobs, every part done before its job was called finished, %d parts done twice\n", JOBS, t);
    return t != 0;
}

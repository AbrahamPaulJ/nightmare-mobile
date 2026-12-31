// dit/200: every worker does its part of every job exactly once, and work_queue_run returns only when all parts are done.
// run.sh builds this with llama.cpp's htp/work-queue.c, on the host, with a worker sometimes held up between reading the job
// counter and reading the indices (what a preempted DSP thread does). The queue with the fault of before dit/200 (old_fault.py) fails it.
#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <time.h>
#include <unistd.h>
#include "work-queue.h"
#define JOBS 60000
#define NT 4
static atomic_uchar ran[JOBS][NT];
static atomic_int at;
static unsigned slow(unsigned x) { x ^= x << 13; x ^= x >> 17; return x ^ (x << 5); }
static void busy(int us) { struct timespec a, b; clock_gettime(CLOCK_MONOTONIC, &a); do clock_gettime(CLOCK_MONOTONIC, &b); while ((b.tv_sec - a.tv_sec) * 1000000 + (b.tv_nsec - a.tv_nsec) / 1000 < us); }
void test_gap(void) { static __thread unsigned r; if (!r) r = (unsigned) (size_t) &r | 1; r = slow(r); if (r % 64 == 0) busy(30); }
static void part(const htp_thread_t * th, unsigned n, unsigned i, void * data) { int j = (int) (size_t) data; if (slow(j * 7 + i + 1) % 8 == 0) busy(15); atomic_fetch_add(&ran[j][i], 1); (void) n; (void) th; }
static int twice(void) { int t = 0; for (int j = 0; j < JOBS; j++) for (int i = 0; i < NT; i++) t += ran[j][i] > 1; return t; }
// a part done twice can also take the barrier below zero: then work_queue_run never returns
static void * watch(void * x) {
    for (int last = -1;;) {
        struct timespec s = { 2, 0 }; nanosleep(&s, 0);
        const int j = atomic_load(&at);
        if (j == last) { printf("HUNG in job %d, %d parts done twice so far\n", j, twice()); fflush(stdout); _exit(4); }
        last = j;
    }
    return x;
}
int main(void) {
    pthread_t w; pthread_create(&w, 0, watch, 0);
    void * mem = aligned_alloc(4096, (work_queue_sizeof(NT, 262144) + 4095) & ~4095ul);
    work_queue_t q = work_queue_init(mem, NT, 262144, 0, 0);
    work_queue_wakeup(q);
    for (int j = 0; j < JOBS; j++) {
        atomic_store(&at, j);
        const unsigned n = 2 + slow(j + 1) % (NT - 1);
        if (j % 50 == 49) { work_queue_suspend(q); if (j % 400 == 399) busy(100); work_queue_wakeup(q); }  // as between two batches
        if (!work_queue_run(q, part, (void *) (size_t) j, n)) { puts("job refused"); return 2; }
        for (unsigned i = 0; i < n; i++) if (!atomic_load(&ran[j][i])) {
            printf("UNFINISHED: job %d of %u parts was called finished, part %u was not done; %d parts done twice so far\n", j, n, i, twice()); fflush(stdout); _exit(5);
        }
    }
    work_queue_free(q);
    const int t = twice();
    printf("ok: %d jobs, every part done before its job was called finished, %d parts done twice\n", JOBS, t);
    return t != 0;
}

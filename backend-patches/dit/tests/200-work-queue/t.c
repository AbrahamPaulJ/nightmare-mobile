// dit/200: every worker does its part of every job exactly once, and work_queue_run returns only when all parts are done.
// run.sh builds this with htp/work-queue.c as it is patched, on the host, with a worker sometimes held up between reading the job
// counter and reading the indices (what a preempted DSP thread does). The queue before dit/200 fails it.
#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <time.h>
#include "work-queue.h"
#define JOBS 60000
#define NT 4
static atomic_uchar ran[JOBS][NT];
static unsigned slow(unsigned x) { x ^= x << 13; x ^= x >> 17; return x ^ (x << 5); }
static void busy(int us) { struct timespec a, b; clock_gettime(CLOCK_MONOTONIC, &a); do clock_gettime(CLOCK_MONOTONIC, &b); while ((b.tv_sec - a.tv_sec) * 1000000 + (b.tv_nsec - a.tv_nsec) / 1000 < us); }
void test_gap(void) { static __thread unsigned r; if (!r) r = (unsigned) (size_t) &r | 1; r = slow(r); if (r % 64 == 0) busy(30); }
static void part(unsigned n, unsigned i, void * data) { int j = (int) (size_t) data; if (slow(j * 7 + i + 1) % 8 == 0) busy(15); atomic_fetch_add(&ran[j][i], 1); (void) n; }
int main(void) {
    void * mem = aligned_alloc(4096, (work_queue_sizeof(NT, 16, 262144) + 4095) & ~4095ul);
    work_queue_t q = work_queue_init(mem, NT, 16, 262144);
    int unfinished = 0, twice = 0;
    work_queue_wakeup(q);
    for (int j = 0; j < JOBS; j++) {
        const unsigned n = 2 + slow(j + 1) % (NT - 1);
        if (j % 50 == 49) { work_queue_suspend(q); if (j % 400 == 399) busy(100); work_queue_wakeup(q); }  // as between two batches
        if (!work_queue_run(q, part, (void *) (size_t) j, n)) { puts("job refused"); return 2; }
        for (unsigned i = 0; i < n; i++) if (!atomic_load(&ran[j][i])) unfinished++;
    }
    work_queue_free(q);
    for (int j = 0; j < JOBS; j++) for (int i = 0; i < NT; i++) if (ran[j][i] > 1) twice++;
    printf("%d jobs: %d parts not done when the job was called finished, %d parts done twice\n", JOBS, unfinished, twice);
    return unfinished || twice;
}

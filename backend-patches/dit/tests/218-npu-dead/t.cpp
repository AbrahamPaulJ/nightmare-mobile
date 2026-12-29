#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <thread>
#include <vector>

#include "status.inc"

typedef int AEEResult;
typedef struct dspqueue* dspqueue_t;
typedef void (*callback_t)(dspqueue_t, AEEResult, void*);
struct dspqueue_buffer { void* ptr; };
struct htp_opbatch_rsp { uint64_t seq; uint32_t status; uint64_t cycles_start; };
enum { AEE_EEXPIRED = 1, AEE_EWOULDBLOCK = 2, DSPQUEUE_TIMEOUT = 1000 };
static int opt_oppoll = 0;
static size_t opt_max_bufs = 16;
static int opt_silence_s = 0, opt_test_silent = -1;  // dit/303
static int64_t ggml_time_us() { return 0; }

#define GGML_LOG_ERROR(...) printf(__VA_ARGS__)
#define GGML_ASSERT(x) ((void)(x))
#define GGML_ABORT(...) do { char m[512]; snprintf(m, sizeof(m), __VA_ARGS__); ended(m); } while (0)
static void ended(const char* m) {
    const bool ok = strstr(m, "the NPU process stopped") != nullptr;
    printf("%s the run ended: %s", ok ? "ok  " : "FAIL", m);
    exit(ok ? 0 : 1);
}
static const char* status_to_str(uint32_t) { return "?"; }

static callback_t on_error = nullptr;
static void* on_error_ctx  = nullptr;
static int dspqueue_create(int, uint32_t, size_t, size_t, callback_t, callback_t error, void* ctx, dspqueue_t*) {
    on_error     = error;
    on_error_ctx = ctx;
    return 0;
}
// the process dies at the third wait: the real library calls the error callback from its own thread and every read goes on timing out
static int dspqueue_read(dspqueue_t q, uint32_t*, uint32_t, uint32_t*, dspqueue_buffer*, size_t, uint32_t*, uint8_t*, uint32_t) {
    static int reads = 0;
    if (++reads == 3 && on_error) {
        on_error(q, 0x4d, on_error_ctx);
    }
    if (reads == 1000) {
        printf("FAIL still waiting after %d time-outs: this run ends only with Cancel\n", reads);
        exit(1);
    }
    return AEE_EEXPIRED;
}

struct queue_stub { void pop(const htp_opbatch_rsp&, const dspqueue_buffer&) {} };
struct ggml_hexagon_session {
    struct { std::vector<ggml_hexagon_session*> sessions; } mdev;
    std::atomic<uint64_t> batch_req_seq{1}, batch_rsp_seq{0};
    std::atomic<uint32_t> last_error{HTP_STATUS_OK};
    std::atomic<int> queue_error{0};
    dspqueue_t queue   = nullptr;
    queue_stub* op_queue = nullptr;
    size_t max_vmem    = 0;
    int domain_id      = 3;
    const char* c_name() const { return "HTP0"; }
    void flush_pending(bool all);
    void open();
};
#include "callback.inc"
#include "flush.inc"
void ggml_hexagon_session::open() {
    int err;
    const size_t req_q_size = 0, rsp_q_size = 0;
#include "create.inc"
}

int main() {
    static ggml_hexagon_session s;
    s.open();
    s.flush_pending(true);
    printf("FAIL the wait ended without a reply\n");
    return 1;
}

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
#include "opts.inc"

typedef struct dspqueue* dspqueue_t;
struct dspqueue_buffer { void* ptr; };
struct htp_opbatch_rsp { uint64_t seq; uint32_t status; uint64_t cycles_start; };
enum { AEE_EEXPIRED = 1, AEE_EWOULDBLOCK = 2, DSPQUEUE_TIMEOUT = 1000000 };
static int opt_oppoll = 0;
static size_t opt_max_bufs = 16;

struct ended { std::string why; };
struct still_waiting {};
#define GGML_LOG_ERROR(...) printf(__VA_ARGS__)
#define GGML_ASSERT(x) do { if (!(x)) throw ended{"assert " #x}; } while (0)
#define GGML_ABORT(...) do { char m[512]; snprintf(m, sizeof(m), __VA_ARGS__); throw ended{m}; } while (0)
static const char* status_to_str(uint32_t) { return "?"; }

// the queue: batch n is answered `each` seconds after the one before it, never when each < 0
static int64_t now_us = 0, answered_us = 0, jump_us = 0, give_up_us = 0;
static double each_s = -1;
static uint64_t done = 0;
static int64_t ggml_time_us() { return now_us; }
static int dspqueue_read(dspqueue_t, uint32_t*, uint32_t, uint32_t* n, dspqueue_buffer*, size_t, uint32_t* size, uint8_t* out, uint32_t timeo) {
    if (jump_us) { now_us += jump_us; jump_us = 0; return AEE_EEXPIRED; }  // the app was stopped inside this wait
    const int64_t due = answered_us + (int64_t) (each_s * 1e6), wait = timeo ? timeo : 1000;
    if (each_s < 0 || due > now_us + wait) {
        now_us += wait;
        if (now_us > give_up_us) throw still_waiting{};
        return AEE_EEXPIRED;
    }
    now_us = answered_us = std::max(now_us, due);
    htp_opbatch_rsp r{++done, HTP_STATUS_OK, 0};
    memcpy(out, &r, sizeof(r)); *size = sizeof(r); *n = 1;
    return 0;
}

struct queue_stub { void pop(const htp_opbatch_rsp&, const dspqueue_buffer&) {} };
struct ggml_hexagon_session {
    struct { std::vector<ggml_hexagon_session*> sessions; } mdev;
    std::atomic<uint64_t> batch_req_seq{0}, batch_rsp_seq{0};
    std::atomic<uint32_t> last_error{HTP_STATUS_OK};
    std::atomic<int> queue_error{0};
    dspqueue_t queue = nullptr;
    queue_stub stub;
    queue_stub* op_queue = &stub;
    size_t max_vmem = 0;
    const char* c_name() const { return "HTP0"; }
    void flush_pending(bool all);
};
#include "flush.inc"

static int bad = 0;
// batches asked, seconds each (-1 never), a stop of the app in seconds, polling, and what must come out: 0 finished, 1 ended as silent, 2 waits on
static void look(const char* what, int batches, double each, double stopped, int poll, int want) {
    now_us = answered_us = 0; done = 0; each_s = each; jump_us = (int64_t) (stopped * 1e6); opt_oppoll = poll; give_up_us = (int64_t) 14400e6;
    ggml_hexagon_session s; s.batch_req_seq = batches;
    int got = 0; std::string why;
    try { s.flush_pending(true); } catch (const ended& e) { why = e.why; got = why.find("the NPU has not answered for") != std::string::npos ? 1 : 3; } catch (const still_waiting&) { got = 2; }
    const double at = now_us / 1e6;
    const bool ok = got == want && (want != 1 || std::abs(at - opt_silence_s) < 5);
    printf("%s %s: %s at %.0f s %s\n", ok ? "ok  " : "FAIL", what, got == 0 ? "finished" : got == 1 ? "ended" : got == 2 ? "still waiting" : "ended otherwise", at, why.c_str());
    if (!ok) bad = 1;
}

int main() {
    const int limit = opt_silence_s;
    look("a silent NPU", 1, -1, 0, 0, 1);
    look("a silent NPU, polled", 1, -1, 0, 1, 1);
    look("50 batches of 226 s", 50, 226, 0, 0, 0);
    look("1,400 batches of 5 s", 1400, 5, 0, 0, 0);
    look("the app stopped for 30 minutes in a wait", 1, 1830, 1800, 0, 0);
    opt_silence_s = 0;   look("the limit switched off", 1, -1, 0, 0, 2);
    opt_silence_s = 3; opt_test_silent = 0; {  // the hook on a phone: nothing is read, whatever the NPU answers. Its own clock is real, so the time moves here
        ggml_hexagon_session s; s.batch_req_seq = 1; s.queue_error = 77; std::string why;
        try { s.flush_pending(true); } catch (const ended& e) { why = e.why; } catch (const still_waiting&) { why = "still waiting"; }
        const bool ok = why.find("the NPU process stopped") != std::string::npos;
        printf("%s the hook reads no reply, and a dead process still ends it first\n", ok ? "ok  " : "FAIL"); if (!ok) bad = 1;
    }
    if (limit < 240) { printf("FAIL the limit is %d s: a large clip's batch may take that long\n", limit); bad = 1; }
    return bad;
}

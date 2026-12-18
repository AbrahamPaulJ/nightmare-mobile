// dit/151 unit test: while a streamed segment runs, the loader may READ the next segment's weights and nothing else.
//
// dit/050 loaded them on the main thread while the segment ran on a worker, and made room for them there too: the
// eviction freed Hexagon buffers, an RPC that edits the DSP's buffer table as the running batch walks it (no lock
// before dit/152). A hole closed on reading the code, not a fix for a seen fault: on the S25 (2026-12-19) 300 unmaps of the
// old loader never met a mapping batch, and the one garbage picture that started the search did not come back.
//
// Build and run (WSL), from an engine tree with dit/151 applied:
//   T=<sdcpp>; g++ -std=c++17 -O1 -I$T/src -I$T/ggml/include backend-patches/dit/tests/151-stream-evict-test.cpp \
//     $T/src/core/segment_weight_pipeline.cpp -o /tmp/evict && /tmp/evict
// Control: the same on a tree WITHOUT dit/151, with -DOLD_PRELOAD added, must FAIL ("eviction while a segment runs").
#include <cstdarg>
#include <cstdio>
#include <cstdlib>
#include <memory>
#include <set>
#include <vector>

#include "core/ggml_graph_cut.h"
#include "core/segment_weight_pipeline.h"
#include "device_residency_manager.h"
#include "ggml.h"

extern "C" void ggml_abort(const char* file, int line, const char* fmt, ...) {
    std::printf("ABORT %s:%d\n", file, line);
    std::exit(2);
}

static constexpr int SEGMENTS = 12, TENSORS = 4;
static ggml_tensor g_tensors[SEGMENTS][TENSORS];

// The pipeline only asks the planner which weights a segment reads.
namespace sd::ggml_graph_cut {
    std::vector<ggml_tensor*> param_tensors(ggml_cgraph*, const Segment& segment) {
        std::vector<ggml_tensor*> out;
        for (auto& t : g_tensors[std::atoi(segment.group_name.c_str())]) out.push_back(&t);
        return out;
    }
}

struct FakeManager : DeviceResidencyManager {
    size_t capacity = 0;  // weights that fit
    bool running    = false;
    int evictions = 0, evictions_running = 0, loads = 0, loads_running = 0, loads_idle = 0;
    std::set<const ggml_tensor*> resident;
    std::multiset<const ggml_tensor*> pinned;

    size_t missing(const std::vector<ggml_tensor*>& ts) const {
        size_t n = 0;
        for (auto* t : ts) n += resident.count(t) == 0;
        return n;
    }
    bool segmented_compute_enabled() const override { return true; }
    bool prefetch_enabled() const override { return true; }
    void set_workspace_reclaimer(uintptr_t, std::function<bool()>) override {}
    void remove_runtime_owner(uintptr_t) override {}
    bool fits_compute_backend_capacity(const DeviceMemoryRequest&, const std::vector<ggml_tensor*>& ts) const override {
        return resident.size() + missing(ts) <= capacity;
    }
    bool assign_compute_backend(const std::vector<ggml_tensor*>&, ggml_backend_t) override { return true; }
    bool prepare_params(const std::vector<ggml_tensor*>& ts) override {
        const size_t n = missing(ts);
        loads += (int)n;
        (running ? loads_running : loads_idle) += (int)n;
        for (auto* t : ts) {
            resident.insert(t);
            pinned.insert(t);
        }
        return true;
    }
    void release_compute_backend_params(const std::vector<ggml_tensor*>& ts) override {
        for (auto* t : ts) {
            auto it = pinned.find(t);
            if (it != pinned.end()) pinned.erase(it);
        }
    }
    void evict_compute_backend_params(const std::vector<ggml_tensor*>&) override {}
    WeightResidencyInfo inspect_compute_backend_params(const std::vector<ggml_tensor*>& ts) const override {
        return {false, missing(ts)};
    }
    void update_runtime_residency(uintptr_t, ggml_backend_t, size_t) override {}
    bool ensure_compute_backend_capacity(const DeviceMemoryRequest&, const std::vector<ggml_tensor*>& required,
                                         const std::vector<std::vector<ggml_tensor*>>& order,
                                         const std::vector<ggml_tensor*>& keep) override {
        const std::set<const ggml_tensor*> protect(keep.begin(), keep.end());
        for (const auto& segment : order) {
            for (auto* t : segment) {
                if (resident.size() + missing(required) <= capacity) return true;
                if (!protect.count(t) && !pinned.count(t) && resident.erase(t)) {
                    ++evictions;
                    evictions_running += running;
                }
            }
        }
        return resident.size() + missing(required) <= capacity;
    }
    WeightPrefetchResult prefetch_params(uintptr_t, const std::vector<ggml_tensor*>&) override { return WeightPrefetchResult::Unsupported; }
    bool activate_prefetched_params(uintptr_t, const std::vector<ggml_tensor*>&) override { return false; }
    void clear_prefetched_params(uintptr_t) override {}
};

static int g_fail = 0;
static void check(bool ok, const char* what) {
    std::printf("%s %s\n", ok ? "ok  " : "FAIL", what);
    g_fail += !ok;
}

int main() {
    auto manager      = std::make_shared<FakeManager>();
    manager->capacity = 5 * TENSORS;  // 5 of 12 segments fit
    sd::ggml_graph_cut::Plan plan;
    std::unordered_set<const ggml_tensor*> params;
    for (int s = 0; s < SEGMENTS; ++s) {
        sd::ggml_graph_cut::Segment segment;
        segment.group_name = std::to_string(s);
        plan.segments.push_back(segment);
        for (auto& t : g_tensors[s]) params.insert(&t);
    }
    bool ready = true;
    for (int step = 0; step < 4; ++step) {
        sd::SegmentWeightPipeline weights(manager, nullptr, 1, nullptr, plan, params, true);
        for (size_t i = 0; i < plan.segments.size(); ++i) {  // GGMLRunner::execute_graph's order
            const std::vector<DeviceMemoryRequest> requests(1);
            ready = ready && weights.segment_start(i, [&] { return weights.ensure_segment_capacity(i, requests); });
#ifdef OLD_PRELOAD
            const bool preload = weights.can_preload_next(i);
            manager->running   = true;
            if (preload) weights.preload_next(i, requests.front());
#else
            const bool preload = weights.can_preload_next(i) && weights.reserve_next(i, requests.front());
            manager->running   = true;
            if (preload) weights.preload_next(i);
#endif
            ready = ready && manager->missing(weights.params(i)) == 0;  // the running segment keeps its weights
            manager->running = false;
            weights.segment_end();
        }
    }
    check(ready, "every segment had its weights, and kept them while it ran");
    check(manager->evictions > 0, "the budget forced evictions");
    check(manager->evictions_running == 0, "no eviction while a segment runs");
    check(manager->loads_running > 10 * manager->loads_idle, "the loads still overlap the running segment");
    check(manager->pinned.empty(), "nothing stays pinned");
    std::printf("%d evictions (%d while running), %d loads (%d while running)\n", manager->evictions, manager->evictions_running,
                manager->loads, manager->loads_running);
    return g_fail != 0;
}

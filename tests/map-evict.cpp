// The rule that picks which weight slice leaves the NPU's address space, on a model that does not fit: 18 slices of which
// 11 fit beside the compute buffer, read in order, pass after pass (XL on a v75), with two slices taking turns at each seam.
// Built with -DOLD_LRU it picks the least recently used one instead, and must FAIL: that is the control.
#include "nm-map-evict.h"
#include <cstdio>
#include <vector>

struct Sim {
    std::vector<nm_map_entry> e; std::vector<int> id; size_t cap; uint64_t op = 0, graph = 0; int maps = 0; bool lost_compute = false;
    int pick() {
#ifdef OLD_LRU
        int b = -1; for (int i = 0; i < (int) e.size(); i++) if (!e[i].keep && e[i].weights && (b < 0 || e[i].last_op < e[b].last_op)) b = i; return b;
#else
        return nm_map_victim(e, graph);
#endif
    }
    bool use(int slice, bool weights) {
        for (size_t i = 0; i < id.size(); i++) if (id[i] == slice) { e[i].last_op = op; e[i].last_graph = graph; return true; }
        while (id.size() >= cap) {
            for (auto & x : e) x.keep = x.last_op == op;
            int i = pick(); if (i < 0) return false;
            if (!e[i].weights) lost_compute = true;
            e.erase(e.begin() + i); id.erase(id.begin() + i);
        }
        id.push_back(slice); e.push_back({ op, graph, weights, false }); maps++; return true;
    }
};
static int bad = 0;
#define CHECK(c, ...) do { if (!(c)) { bad++; printf("FAIL " __VA_ARGS__); printf("\n"); } else { printf("ok   " __VA_ARGS__); printf("\n"); } } while (0)

int main() {
    const int N = 18, CAP = 12, PASSES = 20;
    Sim s; s.cap = CAP; bool ran = true;
    auto op = [&](int w) { s.op++; ran = ran && s.use(1000, false) && s.use(w, true); };
    int first = 0;
    for (int p = 0; p < PASSES; p++) {
        s.graph++;
        for (int w = 0; w < N; w++) { for (int k = 0; k < 8; k++) op(w); if (w + 1 < N) { op(w + 1); op(w); op(w + 1); op(w); } }
        if (p == 0) first = s.maps;
    }
    const double per = double(s.maps - first) / (PASSES - 1);
    CHECK(ran, "every op found its slices");
    CHECK(!s.lost_compute, "the compute buffer stayed");
    CHECK(per <= 11.0, "%.1f maps a pass (7 is the least there can be, 18 is every slice)", per);

    // a second model takes over: the first one's slices go, its own stay
    Sim t; t.cap = 10; bool ok = true;
    t.graph = 1; for (int w = 0; w < 8; w++) { t.op++; ok = ok && t.use(w, true); }
    for (int p = 0; p < 200; p++) { t.graph++; if (p == 100) t.maps = 0; for (int w = 100; w < 108; w++) { t.op++; ok = ok && t.use(w, true); } }
    CHECK(ok && t.maps == 0, "%d maps in the second model's last 100 passes, which fits by itself", t.maps);

    std::vector<nm_map_entry> none = { { 5, 1, true, true }, { 5, 1, false, true } };
    CHECK(nm_map_victim(none, 1) == -1, "nothing goes while the op needs all of it");
    return bad != 0;
}

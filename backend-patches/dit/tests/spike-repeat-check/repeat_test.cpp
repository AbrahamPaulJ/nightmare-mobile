#include "pipeline/repeat_check.hpp"
#include <cassert>
#include <iostream>
int main() {
    const int W = 64, H = 48; const size_t n = W * H * 3;
    std::vector<float> a(n); for (size_t i = 0; i < n; ++i) a[i] = i * 0.001f;
    std::vector<std::string> log; auto say = [&](const std::string& l) { log.push_back(l); std::cout << l << "\n"; };
    auto same = [&](std::vector<float>& o) { o = a; return true; };
    auto has = [&](const char* s) { for (auto& l : log) if (l.find(s) != std::string::npos) return true; return false; };
    assert(nm_repeat_check("steady", a.data(), n, W, H, 12, 5, 0, same, say) == 0 && has("RESULT 0 of 13 runs differ"));
    log.clear(); assert(nm_repeat_check("spoilt", a.data(), n, W, H, 12, 5, 7, same, say) == 1 && has("DIFFERENT in run 7: 1 of 9216"));
    // the picture's own run is the odd one, in a band of rows 8 to 11 of the second plane, one value not a number
    auto b = a; for (int y = 8; y < 12; ++y) for (int x = 10; x < 20; ++x) b[W * H + y * W + x] += 0.5f; b[W * H + 8 * W + 10] = NAN;
    log.clear(); assert(nm_repeat_check("first odd", b.data(), n, W, H, 6, 5, 0, same, say) == 1 && has("DIFFERENT in run 0: 40 of 9216 values, x 10 to 19, y 8 to 11") && has("not a number 1"));
    int k = 0; auto wild = [&](std::vector<float>& o) { o = a; ++k; o[k] += (float)k; return true; };
    log.clear(); assert(nm_repeat_check("all differ", a.data(), n, W, H, 9, 5, 0, wild, say) == 9);
    k = 0; auto stops = [&](std::vector<float>& o) { o = a; return ++k < 4; };
    log.clear(); assert(nm_repeat_check("cancelled", a.data(), n, W, H, 9, 5, 0, stops, say) == 0 && has("RESULT 0 of 4 runs differ, stopped: a repeat failed"));
    log.clear(); assert(nm_repeat_check("time", a.data(), n, W, H, 9, -1, 0, same, say) == 0 && has("RESULT 0 of 1 runs differ, stopped by the time limit"));
    log.clear(); assert(nm_repeat_check("off", a.data(), n, W, H, 0, 5, 0, same, say) == 0 && log.empty());
    std::cout << "PASS\n";
}

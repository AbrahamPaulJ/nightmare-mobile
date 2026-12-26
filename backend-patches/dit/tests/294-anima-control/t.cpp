// dit/294's rules without a model: which steps the branch runs in, and beside which blocks.
#include <cstdio>
#include "model/diffusion/anima_control.hpp"
int main() {
    int bad = 0;
    auto is = [&](const char* what, long long got, long long want) {
        if (got != want) { printf("BAD %s: %lld, wanted %lld\n", what, got, want); bad++; }
    };
    auto count = [](int steps, double end) { int n = 0; for (int i = 1; i <= steps; i++) n += AnimaControl::active(i, steps, end); return n; };
    is("10 steps, half", count(10, 0.5), 5);
    is("9 steps, half", count(9, 0.5), 5);
    is("10 steps, all", count(10, 1.0), 10);
    is("10 steps, none", count(10, 0.0), 0);
    is("10 steps, 0.3", count(10, 0.3), 3);
    is("the first step is in", AnimaControl::active(1, 10, 0.5), 1);
    is("the sixth is not", AnimaControl::active(6, 10, 0.5), 0);
    is("between two steps, as its step", AnimaControl::active(-5, 10, 0.5), 1);
    is("4 beside 28", AnimaControl::every(28, 4), 7);
    is("14 beside 28", AnimaControl::every(28, 14), 2);
    is("no branch", AnimaControl::every(28, 0), 0);
    is("a count that does not fit", AnimaControl::every(28, 5), 0);
    is("the 40-block model is refused", AnimaControl::every(40, 4), 0);
    setenv("NM_ANIMA_CONTROL_END", "7", 1);
    is("an end above 1", (long long)(AnimaControl::end() * 10), 10);
    setenv("NM_ANIMA_CONTROL_END", "", 1);
    is("an empty end is all", (long long)(AnimaControl::end() * 10), 10);
    // dit/296: the request's own word first, the environment's for a request that does not say
    auto pct = [](double v) { return (long long)(v * 100 + 0.5); };
    setenv("NM_ANIMA_CONTROL_END", "0.3", 1); unsetenv("NM_MASK_END");
    is("no args, the environment", pct(AnimaControl::end(nullptr)), 30);
    is("the request over it", pct(AnimaControl::end("nm_control_end=0.500000,nm_mask_end=0.800000")), 50);
    is("the mask's end in the same args", pct(AnimaControl::mask_end("nm_control_end=0.5,nm_mask_end=0.8")), 80);
    is("one names the other's end only", pct(AnimaControl::mask_end("nm_control_end=0.5")), 100);
    is("a key that only ends the same", pct(AnimaControl::mask_end("xnm_mask_end=0.1")), 100);
    is("after another reader's key", pct(AnimaControl::mask_end("nm_h3_spectral=1,nm_mask_end=0.8")), 80);
    int held = 0; for (int i = 1; i <= 10; i++) held += AnimaControl::active(i, 10, 0.8);
    is("10 steps, the mask held for 8", held, 8);
    printf(bad ? "FAILED\n" : "294: steps and places OK\n");
    return bad != 0;
}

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
    printf(bad ? "FAILED\n" : "294: steps and places OK\n");
    return bad != 0;
}

// dit/193: the adapter's style branch is a stream of its own, style mode picks its row, and the strength is a log bias.
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <string>

#include "model/diffusion/anima_snapref.hpp"
#include "name_conversion.h"

int main() {
    int bad    = 0;
    auto check = [&](bool ok, const std::string& what) { printf("%s %s\n", ok ? "ok  " : "FAIL", what.c_str()); bad += !ok; };
    const std::string net = ".model.diffusion_model.net.blocks.3.mlp.layer1.weight.";
    const char* leaves[][2] = {{"down", "lora_down"}, {"up", "lora_up"}, {"alpha", "alpha"}};
    for (const auto& l : leaves) {
        const std::string got = convert_tensor_name(std::string("lora.anima_ref_kv.branch.style.blocks.3.mlp.layer1.") + l[0], VERSION_ANIMA);
        check(got == "lora.snapref_style" + net + l[1], std::string("branch.style ") + l[0] + " -> " + got);
    }
    // a name of its own: under "snapref_ref" it would be added to every character too
    const std::string ref = convert_tensor_name("lora.anima_ref_kv.ref.blocks.3.mlp.layer1.lora_down", VERSION_ANIMA);
    check(ref == "lora.snapref_ref" + net + "lora_down", "ref keeps its name -> " + ref);
    const struct { const char* mode; int row; } rows[] = {{"cs", 0}, {"char", 1}, {"style", 2}, {"duo", 3}, {"char_duo", 1}};
    for (const auto& r : rows) {
        setenv("NM_SNAPREF_MODE", r.mode, 1);
        check(AnimaSnapRef::mode_row() == r.row, std::string("mode_embed row of ") + r.mode);
    }
#ifdef AFTER
    setenv("NM_SNAPREF_MODE", "style", 1);
    check(AnimaSnapRef::style() && !AnimaSnapRef::duo() && AnimaSnapRef::first_reference(2) == 1, "a style reads one picture, the last");
    unsetenv("NM_SNAPREF_MODE");
    check(!AnimaSnapRef::style(), "no mode is no style");
    auto bias = [](const char* s) { s ? setenv("NM_SNAPREF_STRENGTH", s, 1) : unsetenv("NM_SNAPREF_STRENGTH"); return AnimaSnapRef::key_bias(); };
    check(bias(nullptr) == 0 && bias("1") == 0 && bias("1.0") == 0, "the trained strength adds nothing");
    check(bias("") == 0 && bias("x") == 0 && bias("0") == 0 && bias("-1") == 0 && bias("nan") == 0, "nonsense is the trained strength");
    check(std::fabs(bias("2") - std::log(2.f)) < 1e-6 && std::fabs(bias("0.5") + std::log(2.f)) < 1e-6, "2 and 0.5 are +-log 2");
    check(bias("9") == bias("2") && bias("0.001") == bias("0.05"), "held to 0.05 .. 2");
#endif
    return bad != 0;
}

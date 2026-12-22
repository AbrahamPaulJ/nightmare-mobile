// dit/192: the adapter's 2-character branches reach the engine as streams of their own, and the two modes pick their rows.
#include <cstdio>
#include <cstdlib>
#include <string>

#include "model/diffusion/anima_snapref.hpp"
#include "name_conversion.h"

int main() {
    int bad    = 0;
    auto check = [&](bool ok, const std::string& what) { printf("%s %s\n", ok ? "ok  " : "FAIL", what.c_str()); bad += !ok; };
    const std::string net = ".model.diffusion_model.net.blocks.3.self_attn.q_proj.weight.";
    const char* names[][3] = {
        {"ref.blocks.3.self_attn.q_proj.lora_down", "lora.snapref_ref", "lora_down"},
        {"tgt.blocks.3.self_attn.q_proj.lora_up", "lora.snapref_tgt", "lora_up"},
        {"branch.duo_ref.blocks.3.self_attn.q_proj.down", "lora.snapref_duo_ref", "lora_down"},
        {"branch.duo_ref.blocks.3.self_attn.q_proj.alpha", "lora.snapref_duo_ref", "alpha"},
        {"branch.duo_tgt.blocks.3.self_attn.q_proj.up", "lora.snapref_duo_tgt", "lora_up"}};
    for (const auto& n : names) {
        const std::string got = convert_tensor_name(std::string("lora.anima_ref_kv.") + n[0], VERSION_ANIMA);
        check(got == n[1] + net + n[2], std::string(n[0]) + " -> " + got);
    }
    // the style branch stays out: under a stream's name it would be added to every render
    const std::string style = convert_tensor_name("lora.anima_ref_kv.branch.style.blocks.3.self_attn.q_proj.down", VERSION_ANIMA);
    check(style.find("snapref_") == std::string::npos, "branch.style is no stream -> " + style);
    const struct { const char* mode; int row; } rows[] = {{"cs", 0}, {"char", 1}, {"char_duo", 1}, {"duo", 3}};
    for (const auto& r : rows) {
        setenv("NM_SNAPREF_MODE", r.mode, 1);
        check(AnimaSnapRef::mode_row() == r.row, std::string("mode_embed row of ") + r.mode);
    }
    return bad != 0;
}

// dit/297: pictures through the engine's call, all in one process and one context, as an app draws them.
//   call MODEL LLM VAE < jobs        a job a line: OUT W H STEPS SEED PROMPTFILE [init=P6 mask=P5 control=P6 strength=F cend=F mend=F fails=TEXT]
//   for an interface of 114 also: cstart=F scene=F sstart=F send=F
// OUT is written as P6. "fails": the call has to refuse, with TEXT in its reason.
#include <cstdio>
#include <cstring>
#include <fstream>
#include <iostream>
#include <map>
#include <sstream>
#include <string>
#include <vector>
#include "DitEngine.h"
extern "C" const dit_engine_api *dit_engine_get_api(int);
struct Pic { int w = 0, h = 0; std::vector<uint8_t> d; };
static Pic read(const std::string &p) {
  Pic r; std::ifstream f(p, std::ios::binary); std::string m; int top = 0;
  if (!(f >> m >> r.w >> r.h >> top) || top != 255 || (m != "P6" && m != "P5")) { printf("cannot read %s\n", p.c_str()); exit(2); }
  f.get(); r.d.resize(size_t(r.w) * r.h * (m == "P6" ? 3 : 1)); f.read((char *)r.d.data(), r.d.size()); return r;
}
int main(int c, char **v) {
  if (c < 4) return 2;
  setvbuf(stdout, nullptr, _IOLBF, 0);
  const dit_engine_api *api = dit_engine_get_api(DIT_ENGINE_ABI_VERSION);
#ifdef DIT_ENGINE_ABI_OLDEST
  const int refused = DIT_ENGINE_ABI_OLDEST - 1;
#else
  const int refused = DIT_ENGINE_ABI_VERSION - 1;
#endif
  if (!api || dit_engine_get_api(refused)) { printf("the interface number is wrong\n"); return 1; }
  printf("interface %d\n", api->abi_version);
  api->set_log_callback([](int, const char *t, void *) { fputs(t, stderr); }, nullptr);
  dit_ctx_params cp{};
  cp.diffusion_model_path = v[1]; cp.llm_path = v[2]; cp.vae_path = v[3]; cp.n_threads = 4; cp.diffusion_flash_attn = true;
  dit_ctx *ctx = api->create(&cp);
  if (!ctx) { printf("no context: %s\n", api->last_error(nullptr)); return 1; }
  int bad = 0; std::string line;
  while (std::getline(std::cin, line)) {
    std::istringstream in(line); std::string out, pf, kv; dit_gen_params p{}; long long seed = 0; std::map<std::string, std::string> o;
    if (!(in >> out >> p.width >> p.height >> p.steps >> seed >> pf)) continue;
    while (in >> kv) o[kv.substr(0, kv.find('='))] = kv.substr(kv.find('=') + 1);
    std::ifstream f(pf); std::string prompt((std::istreambuf_iterator<char>(f)), {}); while (!prompt.empty() && prompt.back() == '\n') prompt.pop_back();
    p.prompt = prompt.c_str(); p.seed = seed; p.cfg_scale = 1; p.guidance = 3.5f; p.sample_method = "euler"; p.scheduler = "simple"; p.denoise_strength = 1;
    Pic init, mask, control;
    if (o.count("init")) { init = read(o["init"]); p.init_image_rgb = init.d.data(); p.init_width = init.w; p.init_height = init.h; }
    if (o.count("mask")) { mask = read(o["mask"]); p.mask_image = mask.d.data(); p.mask_width = mask.w; p.mask_height = mask.h; }
#if DIT_ENGINE_ABI_VERSION >= 112
    if (o.count("control")) { control = read(o["control"]); p.control_image_rgb = control.d.data(); p.control_width = control.w; p.control_height = control.h; }
    if (o.count("strength")) p.control_strength = std::stof(o["strength"]);
    if (o.count("cend")) p.control_end = std::stof(o["cend"]);
    if (o.count("mend")) p.mask_end = std::stof(o["mend"]);
#endif
#if DIT_ENGINE_ABI_VERSION >= 114
    if (o.count("cstart")) p.control_start = std::stof(o["cstart"]);
    if (o.count("scene")) p.scene_strength = std::stof(o["scene"]);
    if (o.count("sstart")) p.scene_start = std::stof(o["sstart"]);
    if (o.count("send")) p.scene_end = std::stof(o["send"]);
#endif
    uint8_t *px = nullptr; int w = 0, h = 0, ch = 0;
    const bool ok = api->generate(ctx, &p, nullptr, nullptr, nullptr, &px, &w, &h, &ch);
    const std::string why = ok ? "" : api->last_error(ctx);
    const bool good = o.count("fails") ? !ok && why.find(o["fails"]) != std::string::npos : ok && ch == 3;
    printf("%s: %s%s\n", out.c_str(), ok ? "drawn" : ("refused, " + why).c_str(), good ? "" : "  WRONG");
    bad += !good;
    if (ok && ch == 3) { std::ofstream g(out, std::ios::binary); g << "P6\n" << w << " " << h << "\n255\n"; g.write((char *)px, size_t(w) * h * 3); }
    if (px) api->free_image(px);
  }
  api->destroy(ctx);
  return bad != 0;
}

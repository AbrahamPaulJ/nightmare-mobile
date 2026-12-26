// dit/298: a series of pictures in one process and one context, through stable-diffusion.h alone, as a host process draws them.
//   story DIT LLM VAE TYPE BACKEND PARAMS_BACKEND < jobs      TYPE sets the reference preset: klein, or anything else for the model's own; "-" = unset
//   a job a line: OUT W H STEPS SEED PROMPTFILE [init=P6 mask=P5 ref=P6,P6,.. control=P6 strength=F cend=F mend=F tile=LATENT_PX resize=0]
// resize=0 encodes every reference at the size it has. The environment is the engine's own: DIT_MAX_VRAM is read here, as a host does.
// OUT is written as P6, under another name first. A line for each picture: its seconds, the lowest free memory, and what the log said about the stages.
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iostream>
#include <iterator>
#include <map>
#include <sstream>
#include <string>
#include <thread>
#include <vector>
#include "stable-diffusion.h"
struct Pic { sd_image_t i{}; std::vector<uint8_t> d; };
static Pic read(const std::string &p) {
  Pic r; std::ifstream f(p, std::ios::binary); std::string m; int w = 0, h = 0, top = 0;
  if (!(f >> m >> w >> h >> top) || top != 255 || (m != "P6" && m != "P5")) { printf("cannot read %s\n", p.c_str()); exit(2); }
  const int n = m == "P6" ? 3 : 1; f.get(); r.d.resize(size_t(w) * h * n); f.read((char *)r.d.data(), r.d.size());
  if ((size_t)f.gcount() != r.d.size()) { printf("%s is cut short\n", p.c_str()); exit(2); }
  r.i.width = w; r.i.height = h; r.i.channel = n; return r;
}
static long free_mb() {
  std::ifstream f("/proc/meminfo"); std::string l;
  while (std::getline(f, l)) if (l.rfind("MemAvailable:", 0) == 0) return atol(l.c_str() + 13) / 1024;
  return -1;
}
static std::atomic<int> kept{0}, encoded{0};
static void on_log(sd_log_level_t, const char *t, void *) {
  if (strstr(t, "encoded picture") && strstr(t, "encoder skipped")) kept++;      // the text encoder has a line like it
  if (strstr(t, "computing vae encode graph completed")) encoded++;
  fputs(t, stderr);
}
int main(int c, char **v) {
  if (c < 7) { puts("story DIT LLM VAE TYPE BACKEND PARAMS_BACKEND < jobs"); return 2; }
  setvbuf(stdout, nullptr, _IOLBF, 0);
  auto now = [] { return std::chrono::steady_clock::now(); };
  auto since = [&](std::chrono::steady_clock::time_point t) { return std::chrono::duration<double>(now() - t).count(); };
  sd_set_log_callback(on_log, nullptr);
  const std::string type = v[4]; const bool own = strcmp(v[5], "-") != 0; const auto begin = now();
  sd_ctx_params_t cp; sd_ctx_params_init(&cp);
  cp.diffusion_model_path = v[1]; cp.llm_path = v[2]; cp.vae_path = v[3]; cp.n_threads = 4; cp.diffusion_flash_attn = true;
  if (own) { cp.backend = v[5]; cp.flash_attn = cp.vae_conv_direct = true; }
  if (strcmp(v[6], "-")) cp.params_backend = v[6];
  if (const char *m = getenv("DIT_MAX_VRAM"); m && *m) cp.max_vram = m;
  sd_ctx_t *ctx = new_sd_ctx(&cp);
  if (!ctx) { puts("no context"); return 1; }
  printf("ready in %.1f s\n", since(begin));
  int bad = 0; std::string line;
  while (std::getline(std::cin, line)) {
    std::istringstream in(line); std::string out, pf, kv; std::map<std::string, std::string> o; int steps = 0; long long seed = 0;
    sd_img_gen_params_t g; sd_img_gen_params_init(&g);
    if (!(in >> out >> g.width >> g.height >> steps >> seed >> pf)) continue;
    while (in >> kv) o[kv.substr(0, kv.find('='))] = kv.substr(kv.find('=') + 1);
    std::ifstream f(pf); std::string prompt((std::istreambuf_iterator<char>(f)), {}); while (!prompt.empty() && (prompt.back() == '\n' || prompt.back() == '\r')) prompt.pop_back();
    if (prompt.empty()) { printf("%s: no words in %s\n", out.c_str(), pf.c_str()); bad++; continue; }
    g.prompt = prompt.c_str(); g.negative_prompt = ""; g.seed = seed; g.strength = 1;
    g.sample_params.sample_steps = steps; g.sample_params.guidance.txt_cfg = 1; g.sample_params.guidance.distilled_guidance = 3.5f; g.sample_params.sample_method = EULER_SAMPLE_METHOD;
    Pic init, mask, control; std::vector<Pic> refs; std::vector<sd_image_t> ri;
    if (o.count("init")) { init = read(o["init"]); init.i.data = init.d.data(); g.init_image = init.i; }
    if (o.count("mask")) { mask = read(o["mask"]); mask.i.data = mask.d.data(); g.mask_image = mask.i; }
    if (o.count("control")) { control = read(o["control"]); control.i.data = control.d.data(); g.control_image = control.i; g.control_strength = o.count("strength") ? std::stof(o["strength"]) : 1; }
    if (o.count("ref")) { std::istringstream l(o["ref"]); std::string one; while (std::getline(l, one, ',')) refs.push_back(read(one)); }
    for (auto &r : refs) { r.i.data = r.d.data(); ri.push_back(r.i); }
    std::string args = type == "klein" ? "preset=flux2" : "preset=default", more;
    if (o.count("resize") && o["resize"] == "0") args += ",resize_before_vae=false";
    if (!ri.empty()) { g.ref_images = ri.data(); g.ref_images_count = (int)ri.size(); g.ref_image_args = args.c_str(); }
    if (o.count("cend")) more = "nm_control_end=" + o["cend"];
    if (o.count("mend")) more += (more.empty() ? "" : ",") + ("nm_mask_end=" + o["mend"]);
    if (!more.empty()) g.sample_params.extra_sample_args = more.c_str();
    if (o.count("tile")) { g.vae_tiling_params.enabled = true; g.vae_tiling_params.tile_size_x = g.vae_tiling_params.tile_size_y = std::stoi(o["tile"]); g.vae_tiling_params.target_overlap = 0.25f; }
    fprintf(stderr, "JOB %s\n", out.c_str()); kept = encoded = 0;
    std::atomic<bool> over{false}; const long start = free_mb(); std::atomic<long> low{start};
    std::thread look([&] { while (!over) { low = std::min(low.load(), free_mb()); std::this_thread::sleep_for(std::chrono::milliseconds(200)); } });
    const auto t0 = now(); sd_image_t *px = nullptr; int n = 0;
    const bool ok = generate_image(ctx, &g, &px, &n) && n > 0 && px && px[0].data && px[0].channel == 3;
    over = true; look.join();
    if (ok) {
      { std::ofstream w(out + ".part", std::ios::binary); w << "P6\n" << px[0].width << " " << px[0].height << "\n255\n"; w.write((char *)px[0].data, size_t(px[0].width) * px[0].height * 3); }
      rename((out + ".part").c_str(), out.c_str());
    } else bad++;
    printf("%s: %s in %.1f s, %d encoded, %d kept from before, lowest free memory %ld MB of %ld\n", out.c_str(), ok ? "drawn" : "FAILED", since(t0), encoded.load(), kept.load(), low.load(), start);
    if (px) free_sd_images(px, n);
  }
  free_sd_ctx(ctx);
  printf("%s in %.1f s\n", bad ? "FINISHED WITH FAILURES" : "all drawn", since(begin));
  return bad != 0;
}

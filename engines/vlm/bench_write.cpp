// How fast the engine writes, setting by setting. For a phone's shell; not part of the engine.
//   bench_write <model.gguf> <prompt file> <setting> [<setting> ...]
// A setting is key=value pairs with commas, or "today" (what nmvlm.cpp does):
//   t=6 threads to write   tb=6 threads to read   kv=q8|f16   ctx=16384   ub=512   n=100 tokens to write
//   fa=0  without flash attention
//   out=0  room for the words of a whole block, as engine 6 (left out: 1, for the last token's alone, as nmvlm.cpp)
//   pool=0..100  one CPU thread pool kept for the whole answer, with this polling (left out: none, as the engine: ggml makes a new one for each graph)
//   prio=0..3    its priority     app=1  also times the app's own sampler, beside the greedy choice
// What the backend reads once per process (GGML_HEXAGON_*) comes from the environment: another process for each.
// NOPIPE=1: one copy of the working buffers, not four. WORDS=<device>, e.g. HTP0:1: the table of words there, once, not a second time on the CPU's side
// (this also takes NOPIPE's way).
// "bits": a sum over every value the model gave, after the prompt and after each written token: two settings with the same one calculated the same.
// The answer is greedy and does not stop at its end, so every setting writes equally many tokens. A setting's writing ends after 40 s.
// LOG=<file>: every line of the log with its time in us, and where each written token begins and ends (for one short profile).
#include <time.h>

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iterator>
#include <map>
#include <sstream>
#include <string>
#include <vector>

#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "llama.h"

static FILE* g_log = nullptr;

static double ms() { return llama_time_us() / 1000.0; }
static double cpuMs() {
  timespec t;
  clock_gettime(CLOCK_PROCESS_CPUTIME_ID, &t);
  return t.tv_sec * 1000.0 + t.tv_nsec / 1e6;
}
static long fromProc(const char* file, const char* key) {  // MB
  std::ifstream f(file);
  std::string l;
  while (std::getline(f, l)) if (l.rfind(key, 0) == 0) return std::atol(l.c_str() + std::strlen(key)) / 1024;
  return -1;
}
static double at(std::vector<double> v, double part) {
  if (v.empty()) return 0;
  std::sort(v.begin(), v.end());
  return v[std::min(v.size() - 1, static_cast<size_t>(part * v.size()))];
}

int main(int argc, char** argv) {
  if (argc < 4) return 2;
  setvbuf(stdout, nullptr, _IOLBF, 0);
  if (const char* f = std::getenv("LOG")) g_log = std::fopen(f, "w");
  llama_log_set([](ggml_log_level l, const char* t, void*) {
    if (g_log) std::fprintf(g_log, "%lld %s", (long long)llama_time_us(), t);
    if (l == GGML_LOG_LEVEL_WARN || l == GGML_LOG_LEVEL_ERROR || std::strstr(t, "buffer size") || std::strstr(t, "splits") || std::strstr(t, "session")) std::fputs(t, stdout);
  }, nullptr);
  const double began = ms();
  ggml_backend_load_all();
  llama_model_params mp = llama_model_default_params();
  mp.n_gpu_layers = std::getenv("NGL") ? std::atoi(std::getenv("NGL")) : 0;
  std::vector<llama_model_tensor_buft_override> put;
  if (const char* d = std::getenv("WORDS")) {
    ggml_backend_dev_t dev = ggml_backend_dev_by_name(d);
    if (!dev) { printf("no device %s\n", d); return 2; }
    put.push_back({"^token_embd\\.weight$", ggml_backend_dev_buffer_type(dev)});
  } else if (std::getenv("NOPIPE")) put.push_back({"^nothing$", ggml_backend_cpu_buffer_type()});
  if (!put.empty()) {
    put.push_back({nullptr, nullptr});
    mp.tensor_buft_overrides = put.data();
  }
  printf("available before the load %ld MB\n", fromProc("/proc/meminfo", "MemAvailable:"));
  llama_model* model = llama_model_load_from_file(argv[1], mp);
  if (!model) return 2;
  const llama_vocab* vocab = llama_model_get_vocab(model);
  const int nv = llama_vocab_n_tokens(vocab);
  printf("loaded in %.1f s\n", (ms() - began) / 1000);

  std::ifstream f(argv[2], std::ios::binary);
  std::string text((std::istreambuf_iterator<char>(f)), {});
  std::vector<llama_token> prompt(text.size() + 16);
  prompt.resize(std::max(0, llama_tokenize(vocab, text.c_str(), (int)text.size(), prompt.data(), (int)prompt.size(), true, true)));
  if (prompt.empty()) return 2;

  std::vector<llama_token> first;
  std::vector<float> ahead;
  for (int a = 3; a < argc; ++a) {
    std::map<std::string, std::string> s;
    std::stringstream in(argv[a]);
    for (std::string kv; std::getline(in, kv, ',');) if (kv.find('=') != std::string::npos) s[kv.substr(0, kv.find('='))] = kv.substr(kv.find('=') + 1);
    auto num = [&](const char* k, int d) { return s.count(k) ? std::atoi(s[k].c_str()) : d; };
    const int t = num("t", 6), tb = num("tb", 6), n = num("n", 100);
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = num("ctx", 16384);
    cp.n_batch = 2048;
    cp.n_outputs_max = num("out", 1);
    if (s.count("ub")) cp.n_ubatch = num("ub", 512);
    cp.n_threads = t;
    cp.n_threads_batch = tb;
    cp.type_k = cp.type_v = s["kv"] == "f16" ? GGML_TYPE_F16 : GGML_TYPE_Q8_0;
    cp.flash_attn_type = num("fa", 1) ? LLAMA_FLASH_ATTN_TYPE_AUTO : LLAMA_FLASH_ATTN_TYPE_DISABLED;
    llama_context* ctx = llama_init_from_model(model, cp);
    if (!ctx) { printf("== %s: no context\n", argv[a]); continue; }
    ggml_threadpool_t pool = nullptr, poolb = nullptr;
    if (s.count("pool")) {
      auto make = [&](int threads) {
        ggml_threadpool_params p = ggml_threadpool_params_default(threads);
        p.poll = num("pool", 50);
        p.prio = static_cast<ggml_sched_priority>(num("prio", 0));
        return ggml_threadpool_new(&p);
      };
      pool = make(t);
      if (tb != t) poolb = make(tb);
      llama_attach_threadpool(ctx, pool, poolb ? poolb : pool);
    }

    const double r0 = ms();
    bool ok = true;
    for (size_t i = 0; ok && i < prompt.size(); i += 2048)
      ok = llama_decode(ctx, llama_batch_get_one(prompt.data() + i, (int32_t)std::min<size_t>(2048, prompt.size() - i))) == 0;
    llama_synchronize(ctx);
    const double read = ms() - r0;

    llama_sampler* app = nullptr;
    if (num("app", 0)) {  // nmvlm.cpp's chain, with the Chat's kind of numbers
      app = llama_sampler_chain_init(llama_sampler_chain_default_params());
      llama_sampler_chain_add(app, llama_sampler_init_top_k(40));
      llama_sampler_chain_add(app, llama_sampler_init_penalties(nv, 64, 1.05f, 0.0f, 0.0f));
      llama_sampler_chain_add(app, llama_sampler_init_top_p(0.9f, 1));
      llama_sampler_chain_add(app, llama_sampler_init_temp(0.7f));
      llama_sampler_chain_add(app, llama_sampler_init_dist(1));
    }
    std::vector<llama_token> said;
    std::vector<float> gaps;
    unsigned long long bits = 1469598103934665603ull;
    std::vector<double> step, handed, cpu, pick, sample;
    const double w0 = ms();
    for (int i = 0; ok && i < n && ms() - w0 < 40000; ++i) {
      if (app) {
        const double p0 = ms();
        llama_sampler_sample(app, ctx, -1);
        sample.push_back(ms() - p0);
      }
      const double p0 = ms();
      const float* l = llama_get_logits_ith(ctx, -1);
      for (int j = 0; j < nv; ++j) {
        unsigned u;
        std::memcpy(&u, l + j, 4);
        bits = (bits ^ u) * 1099511628211ull;
      }
      int best = 0;
      for (int j = 1; j < nv; ++j) if (l[j] > l[best]) best = j;
      float second = -1e30f;
      for (int j = 0; j < nv; ++j) if (j != best) second = std::max(second, l[j]);
      gaps.push_back(l[best] - second);
      said.push_back(best);
      pick.push_back(ms() - p0);
      llama_token tok = best;
      const double c0 = cpuMs(), d0 = ms();
      if (g_log) std::fprintf(g_log, "%lld TOKEN %d begins\n", (long long)llama_time_us(), i);
      ok = llama_decode(ctx, llama_batch_get_one(&tok, 1)) == 0;
      const double d1 = ms();
      llama_synchronize(ctx);
      const double d2 = ms();
      if (g_log) std::fprintf(g_log, "%lld TOKEN %d ends\n", (long long)llama_time_us(), i);
      step.push_back(d2 - d0);
      handed.push_back(d1 - d0);
      cpu.push_back(cpuMs() - c0);
    }
    if (g_log) std::fflush(g_log);
    double sum = 0;
    for (double x : step) sum += x;
    printf("== %s: %s; read %zu tokens at %.0f/s; wrote %zu at %.2f/s; a token in ms: middle %.1f, quickest tenth %.1f, slowest tenth %.1f, CPU time %.1f, handed over after %.1f, choosing %.1f",
           argv[a], ok ? "ok" : "FAILED", prompt.size(), prompt.size() * 1000.0 / read, step.size(), step.size() * 1000.0 / std::max(1.0, sum), at(step, 0.5), at(step, 0.1), at(step, 0.9), at(cpu, 0.5), at(handed, 0.5), at(pick, 0.5));
    if (app) printf(", the app's sampler %.1f", at(sample, 0.5));
    printf("; free %ld MB, own %ld MB; ", fromProc("/proc/meminfo", "MemAvailable:"), fromProc("/proc/self/status", "VmRSS:"));
    if (first.empty()) {
      first = said;
      ahead = gaps;
      printf("the first text\n");
    } else {
      size_t k = 0;
      while (k < said.size() && k < first.size() && said[k] == first[k]) ++k;
      if (k == std::min(said.size(), first.size())) printf("the same text (%zu)\n", k);
      else printf("the same for %zu tokens, then the best was %.3f ahead (first text) and %.3f (this one)\n", k, ahead[k], gaps[k]);
    }
    printf("bits %016llx\nsaid", bits);
    for (llama_token x : said) printf(" %d", x);
    printf("\n");
    if (app) llama_sampler_free(app);
    llama_free(ctx);
    if (pool) ggml_threadpool_free(pool);
    if (poolb) ggml_threadpool_free(poolb);
  }
  llama_model_free(model);
  if (g_log) std::fclose(g_log);
  return 0;
}

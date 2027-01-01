// Speed and correctness of one Anima-shaped transformer on the phone's GPU, through ML Drift's OpenCL backend.
// The weights are made up here, so this measures time and memory and never a picture.
//
//   gpu_check speed tokens=1024|4096 type=int8|fp16 [blocks=28] [sets=N] [passes=5] [piece=16] [prio=low] [i8conv=1] [profile=1]
//   gpu_check check tokens=256 type=int8|fp16|fp32|int8f32 [blocks=2]
//   gpu_check real model=<anima .safetensors> in=<folder> type=.. [gelu=tanh] [watch=1] [sum=0.0625] [save=<file>]
//     one whole step of the real model: <folder> holds latent, timestep, text and output of the ggml engine as .f32
//   gpu_check picture model=<neutral .safetensors> words=<prepared words> decoder=<taew2_1 .safetensors> png=<file> type=.. [parts=2 store=<file> kernels=<file>]
//     a whole picture with nothing of the ggml engine beside it
#include "ml_drift/samples/check/anima.h"
#include "ml_drift/samples/check/picture.h"

namespace {

// Signal to noise of what the blocks ADDED, so an untouched input cannot pass.
double SnrDb(const Vec& want, const Vec& got, const Vec& in) {
  double s = 0, e = 0;
  for (size_t i = 0; i < want.size(); ++i) {
    const double w = want[i] - in[i], d = static_cast<double>(got[i]) - want[i];
    s += w * w;
    e += d * d;
  }
  return 10 * std::log10(s / std::max(e, 1e-30));
}

void Looks(const Vec& v) {
  size_t bad = 0, zero = 0;
  double s = 0;
  for (float x : v) {
    if (!std::isfinite(x)) {
      ++bad;
      continue;
    }
    zero += x == 0;
    s += static_cast<double>(x) * x;
  }
  Say("output: %zu values, %zu not finite, %zu zero, size %.3f: %s", v.size(), bad, zero, std::sqrt(s / v.size()),
      bad == 0 && zero < v.size() / 2 ? "ok" : "BAD");
}

std::string Prop(const char* k) {
#ifdef __ANDROID__
  char v[PROP_VALUE_MAX] = {0};
  __system_property_get(k, v);
  return v;
#else
  return std::string("no ") + k;
#endif
}

}  // namespace

int main(int argc, char** argv) {
  // Started from adb, a program inherits a shield against Android's memory killer, and the phone would go down in its place.
  if (FILE* f = fopen("/proc/self/oom_score_adj", "w")) {
    fputs("1000", f);
    fclose(f);
  }
  Options o;
  if (argc < 2) {
    Say("gpu_check speed|check|scales [tokens=] [type=int8|fp16|fp32|int8f32] [blocks=] [sets=] [passes=] [piece=] [prio=low|normal] [i8conv=] [profile=]");
    return 1;
  }
  o.check = std::string(argv[1]) == "check";
  const bool proof = std::string(argv[1]) == "scales";
  const bool alone = std::string(argv[1]) == "picture";
  o.real = alone || std::string(argv[1]) == "real";
  if (alone) o.steps = 10, o.tanh = o.lift = true, o.sum = 0.0625f;
  if (o.real) o.passes = 0, o.profile = false;
  if (o.check) o.tokens = 256, o.blocks = 2, o.passes = 1, o.profile = false;
  for (int i = 2; i < argc; ++i) {
    const std::string a = argv[i];
    const size_t eq = a.find('=');
    const std::string k = a.substr(0, eq), v = eq == std::string::npos ? "" : a.substr(eq + 1);
    if (k == "tokens") o.tokens = atoi(v.c_str());
    else if (k == "type" && (v == "int8" || v == "fp16" || v == "fp32" || v == "int8f32")) o.type = v;
    else if (k == "blocks") o.blocks = atoi(v.c_str());
    else if (k == "model") o.model = v;
    else if (k == "in") o.in = v;
    else if (k == "save") o.save = v;
    else if (k == "words") o.words = v;
    else if (k == "kernels") o.kernels = v;
    else if (k == "decoder") o.decoder = v;
    else if (k == "png") o.png = v;
    else if (k == "gelu") o.tanh = v == "tanh";
    else if (k == "steps") o.steps = atoi(v.c_str());
    else if (k == "sum") o.sum = atof(v.c_str());
    else if (k == "watch") o.watch = v != "0";
    else if (k == "top") o.top = atoi(v.c_str());
    else if (k == "head") o.head = v != "0";
    else if (k == "chunk") o.chunk = atoi(v.c_str());
    else if (k == "job") o.job_ms = atof(v.c_str());
    else if (k == "att") o.att_ms = atof(v.c_str());
    else if (k == "seconds") g_max_seconds = atof(v.c_str());
    else if (k == "sets") o.sets = atoi(v.c_str());
    else if (k == "round") o.round = v;
    else if (k == "sum32") o.sum32 = v != "0";
    else if (k == "lift") o.lift = v != "0";
    else if (k == "parts") o.parts = atoi(v.c_str());
    else if (k == "swap") o.swap = v;
    else if (k == "store") o.swap = v, o.store = true;
    else if (k == "stop") o.stop = atoi(v.c_str());
    else if (k == "floor") g_floor_mb = std::max(900L, atol(v.c_str()));
    else if (k == "passes") o.passes = atoi(v.c_str());
    else if (k == "piece") o.piece = atoi(v.c_str());
    else if (k == "prio") o.low = v != "normal";
    else if (k == "i8conv") o.i8conv = v != "0";
    else if (k == "profile") o.profile = v != "0";
    else {
      Say("unknown argument %s", a.c_str());
      return 1;
    }
  }
  if (alone != !o.words.empty() || alone != !o.png.empty() || alone != !o.decoder.empty() || (alone && o.steps < 2)) {
    Say("picture needs words=, decoder= and png=, and nothing else takes them");
    return 1;
  }
  const int side = static_cast<int>(std::lround(std::sqrt(static_cast<double>(o.tokens))));
  if (o.tokens < 16 || side * side != o.tokens || o.blocks < 1) {
    Say("tokens must be a square number, blocks at least 1");
    return 1;
  }
  // Weights are twice the size in 16 bit: 6 separate sets shared by the 28 blocks keep the peak under 3 GB. With less memory
  // free, sets are shared in int8 too. That changes the memory and hardly the time, and the text says how many there were.
  const bool asked = o.sets > 0;
  if (!asked) o.sets = o.Int8() ? o.blocks : std::min(o.blocks, 6);
  if (o.real) o.blocks = 28;
  o.sets = o.check || o.real ? o.blocks : std::min(o.sets, o.blocks);
  const long free0 = ProcMb("/proc/meminfo", "MemAvailable:");
  const int set_mb = o.F32() && !o.Int8() ? 270 : o.Int8() ? 68 : 135;
  // Everything but the weights: 480 MB at most on the S25 with one head a job, and room for the scores where a job has more.
  const long rest = 700 + (o.tokens > 1024 ? 500 : 0);
  const long room = (free0 - g_floor_mb - rest) / set_mb;
  if (!o.swap.empty() && (o.parts < 2 || o.blocks % o.parts || !o.Int8())) {
    Say("swap= and store= need parts= of the same size and 8-bit weights");
    return 1;
  }
  if (o.parts < 1 || o.parts > o.blocks || (o.parts > 1 && (!o.real || o.steps < 1 || o.watch))) {
    Say("parts= is for a whole picture with the real model");
    return 1;
  }
  const int at_once = (o.sets + o.parts - 1) / o.parts;
  if (room < (o.check || o.real ? at_once : asked ? o.sets : 2)) {
    Say("NOT RUN: %ld MB of memory are free, this part needs about %ld MB", free0, g_floor_mb + rest + set_mb * (o.check || o.real || asked ? static_cast<long>(at_once) : 2L));
    return 5;
  }
  if (!o.round.empty() && !o.F32()) {
    Say("round= is for the 32-bit types");
    return 1;
  }
  if (o.parts == 1 && o.sets > room) o.sets = static_cast<int>(room);
  // From a measured job to runs of tokens that stay under about 50 ms.
  if (o.job_ms > 50 && o.chunk == 0) o.chunk = std::max(256, static_cast<int>(o.tokens * 45 / o.job_ms) / 256 * 256);

  Guard();
  MUST(md::cl::LoadOpenCL());
  md::cl::Environment env;
  md::cl::EnvironmentOptions eo;
  eo.priority = o.low ? md::cl::PriorityHint::kLow : md::cl::PriorityHint::kNormal;
  MUST(md::cl::CreateEnvironment(&env, eo));
  const md::GpuInfo& info = env.GetDevicePtr()->GetInfo();
  if (o.att_ms > 0) {  // from a measured rate to attention jobs under about 50 ms
    const double allowed = 45 / o.att_ms;
    if (MillionScores(info, o) > allowed) {
      const int k = std::max(o.tokens, kTextTokens);
      for (o.att_heads = 8; o.att_heads > 1 && 1e-6 * o.att_heads * o.tokens * k > allowed;) o.att_heads /= 2;
      if (1e-6 * o.tokens * k > allowed) o.att_q = std::max(256, static_cast<int>(allowed * 1e6 / k) / 256 * 256);
    }
  }
  if (o.head) {
    Say("chip %s, memory %ld MB, %ld MB free", Prop("ro.soc.model").c_str(), ProcMb("/proc/meminfo", "MemTotal:"), free0);
    Say("GPU %s | %s | driver %s", info.opencl_info.device_name.c_str(), info.opencl_info.platform_version.c_str(),
        info.opencl_info.driver_version.c_str());
  }
  if (o.att_heads) Say("attention cut to %d heads and %d tokens a job", o.att_heads, o.att_q ? o.att_q : o.tokens);
  Say("%s: %d tokens (%dx%d picture), %s, %d blocks with %d separate weight sets, %s, %s priority%s", argv[1], o.tokens,
      side * 16, side * 16, o.type.c_str(), o.blocks, o.sets, (o.chunk ? "layers cut at " + std::to_string(o.chunk) + " tokens" : std::string("layers whole")).c_str(), o.low ? "low" : "normal", (std::string(o.i8conv ? "" : ", no int8 kernels") + (o.sum32 ? ", sums in 32 bit" : "") + (o.lift ? ", tiny scales lifted" : "")).c_str());

  if (proof) {
    for (int n : {o.tokens, 1}) {  // the time's layers see one token, and one token takes another kernel
      Say("a layer over %d tokens", n);
      Gpu gpu(&env, o);
      gpu.Proof(n);
    }
    Say("DONE");
    fflush(stdout);
    _exit(0);
  }
  WeightsFile file, words, decoder;
  Vec after1, last;
  Inputs in;
  std::vector<float> latent, wanted;
  if (o.real) {
    const std::string bad = file.Open(o.model);
    if (!bad.empty()) Stop("weights", bad);
    g_file = &file, g_name = AnimaName;
    const size_t points = static_cast<size_t>(o.tokens) * 64;
    float time = 1;
    if (alone) {
      const std::vector<long> picture = {16, 2 * side, 2 * side};
      std::string wrong = decoder.Open(o.decoder);
      if (wrong.empty()) wrong = words.Open(o.words);
      if (wrong.empty()) wrong = words.Read("noise", picture, &latent);
      if (wrong.empty()) wrong = words.Read("text", {kTextTokens, kText}, &in.text);
      if (wrong.empty() && words.Has("after1")) wrong = words.Read("after1", picture, &after1);
      if (wrong.empty() && words.Has("final")) wrong = words.Read("final", picture, &last);
      if (!wrong.empty()) Stop("words", wrong);
    } else {
      latent = ReadFloats(o.in + "/latent.f32", points);
      time = ReadFloats(o.in + "/timestep.f32", 1)[0];
      wanted = ReadFloats(o.in + "/output.f32", points);
      in.text = ReadFloats(o.in + "/text.f32", static_cast<size_t>(kTextTokens) * kText);
    }
    in.x = Patches(latent, side);
    in.t = TimeWave(time);
    Say("the real model, %zu tensors; time %.4f", file.Count(), time);
  } else {
    in = MakeInputs(o.tokens);
  }
  const Rope rope = MakeRope(o.tokens, o.real ? std::pow(4.0, 42.0 / 40) : 1);
  if (o.real && !alone) {  // the engine's own table: [cos, -sin, sin, cos] for every pair
    const std::vector<float> r = ReadFloats(o.in + "/rope.f32", static_cast<size_t>(o.tokens) * 256);
    float off = 0;
    for (size_t i = 0; i < rope.c.size(); ++i) off = std::max({off, std::fabs(rope.c[i] - r[4 * i]), std::fabs(rope.s[i] - r[4 * i + 2])});
    Say("positions: at most %.1e away from the engine's", off);
    if (off > 1e-3f) Stop("positions", "not the engine's");
  }
  std::unique_ptr<AnimaGpu> whole;  // the model on the GPU, or none when it is loaded in parts
  Vec in_parts;
  std::unique_ptr<Swap> swap;  // before the parts that point into it
  std::vector<std::unique_ptr<AnimaGpu>> kept;
  if (!o.swap.empty()) {
    std::string key;
    if (o.store) {
      const auto& cl = env.GetDevicePtr()->GetInfo().opencl_info;
      const std::string mark = file.Mark();
      if (mark.empty()) Stop("weights", "the model cannot be read");
      // `1` is this program's own way of laying the weights out: count it up when that changes, or ML Drift's pinned commit.
      key = "1; ML Drift 0a90993b; model " + mark + "; " + cl.device_name + "; " + cl.opencl_c_version + "; " + cl.platform_version + "; " + cl.driver_version + "; parts " + std::to_string(o.parts) + ", " + o.type +
            ", 8-bit kernels " + std::to_string(o.i8conv) + ", sum32 " + std::to_string(o.sum32) + ", lift " + std::to_string(o.lift) + ", round " + o.round;
      for (char& c : key)
        if (c == '\n') c = ' ';
    }
    swap = std::make_unique<Swap>(&env, o.swap, o.parts, key, file.RowBytes());
  }
  std::unique_ptr<Kernels> kernels;
  if (o.real && !o.kernels.empty()) {
    const auto k0 = Clock::now();
    const auto& cl = env.GetDevicePtr()->GetInfo().opencl_info;
    // `1` counts this file's own form. Change the commit with ML Drift's.
    std::string key = "1; ML Drift 0a90993b; " + cl.device_name + "; " + cl.opencl_c_version + "; " + cl.platform_version + "; " + cl.driver_version;
    for (char& c : key)
      if (c == '\n') c = ' ';
    kernels = std::make_unique<Kernels>(&env, o.kernels, key);
    Say("kernels: looked at in %.1f s", Ms(k0) / 1000);
  }
  // One step with the blocks in parts: each part is loaded, run and taken off the GPU before the next one.
  auto Step = [&](const Vec& patches, const Vec& wave) {
    double ms = 0;
    Inputs now;
    now.x = patches, now.text = in.text, now.t = wave;
    for (int k = 0; swap && k < o.parts; ++k) {
      if (static_cast<int>(kept.size()) == k) {
        kept.push_back(std::make_unique<AnimaGpu>(&env, o, swap.get(), k));
        kept[k]->Load(now, rope, o.blocks * k / o.parts, o.blocks * (k + 1) / o.parts);
        if (swap->Ready()) swap->In(k);
        else if (k + 1 == o.parts) swap->Finish();
        Say("swap: one set of weights on the GPU, %.0f MB", swap->Mb());
      } else {
        swap->In(k);
        kept[k]->Next(now.x, now.t);
      }
      ms += kept[k]->Pass();
      now.x = kept[k]->Output();
      Looks(now.x);
    }
    for (int k = 0; !swap && k < o.parts; ++k) {
      AnimaGpu part(&env, o);
      part.Load(now, rope, o.blocks * k / o.parts, o.blocks * (k + 1) / o.parts);
      ms += part.Pass();
      now.x = part.Output();
      Looks(now.x);
    }
    in_parts = std::move(now.x);
    return ms;
  };
  if (o.parts == 1) {
    whole = std::make_unique<AnimaGpu>(&env, o);
    whole->Load(in, rope, 0, o.blocks);
  }
  g_working = true;
  const double first = whole ? whole->Pass() : Step(in.x, in.t);
  Say("first pass: %.0f ms", first);
  if (kernels) kernels->Finish();
  if (o.real) Say("read from the model's file: %lld MB; the first answer after %.1f s", file.BytesRead() / 1000000, Ms(g_start) / 1000);
  std::vector<double> t;
  const auto t0 = Clock::now();
  for (int i = 0; whole && i < o.passes && (i == 0 || (Ms(t0) < 80000 && LeftMs() > 2.5 * first)); ++i) t.push_back(whole->Pass());
  if (!t.empty()) {
    std::string all;
    for (double x : t) all += " " + std::to_string(static_cast<long>(x));
    std::sort(t.begin(), t.end());
    Say("one pass: %.0f ms (median of %zu:%s)", t[t.size() / 2], t.size(), all.c_str());
  }
  Vec got = whole ? whole->Output() : in_parts;
  if (o.steps > 0) {
    // Euler steps on the engine's own schedule for a flow model, shift 3, from full noise to nothing.
    std::vector<float> at;
    for (int i = 0; i < o.steps; ++i) {
      const float u = ((o.steps > 1 ? 999.0f - 999.0f / (o.steps - 1) * i : 999.0f) + 1) / 1000;
      at.push_back(3 * u / (1 + 2 * u));
    }
    at.push_back(0);
    const Vec none(latent.size(), 0.0f);
    const auto p0 = Clock::now();
    std::string ms;
    for (int i = 0; i < (o.stop ? std::min(o.stop, o.steps) : o.steps); ++i) {
      const std::string n = i ? "." + std::to_string(i) : "";
      if (!alone) {
        const float want_at = ReadFloats(o.in + "/timestep" + n + ".f32", 1)[0];
        if (std::fabs(want_at - at[i]) > 1e-4f) Stop("schedule", "step " + std::to_string(i) + " is at " + std::to_string(at[i]) + ", the engine's at " + std::to_string(want_at));
      }
      if (i > 0) {
        if (whole) whole->Next(Patches(latent, side), TimeWave(at[i]));
        ms += " " + std::to_string(static_cast<long>(whole ? whole->Pass() : Step(Patches(latent, side), TimeWave(at[i]))));
        got = whole ? whole->Output() : in_parts;
      }
      Looks(got);
      const Vec v = Unpatch(got, side);
      for (size_t j = 0; j < latent.size(); ++j) latent[j] += (at[i + 1] - at[i]) * v[j];
      for (float x : latent)
        if (!std::isfinite(x)) Stop("the picture", "step " + std::to_string(i + 1) + " gave numbers that are not finite");
      if (alone) {
        const Vec& there = i == 0 ? after1 : i + 1 == o.steps && o.steps == 10 ? last : none;
        if (&there != &none && !there.empty()) Say("step %d of %d, against the prepared numbers: %.1f dB", i + 1, o.steps, SnrDb(there, latent, none));
        else Say("step %d of %d", i + 1, o.steps);
        continue;
      }
      const Vec there = ReadFloats(o.in + (i + 1 < o.steps ? "/latent." + std::to_string(i + 1) : std::string("/final")) + ".f32", latent.size());
      Say("after step %d of %d, against the ggml engine: %.1f dB", i + 1, o.steps, SnrDb(there, latent, none));
    }
    Say("steps after the first:%s ms; all of them %.0f s", ms.c_str(), (Ms(p0) + first) / 1000);
    FILE* f = o.save.empty() ? nullptr : fopen(o.save.c_str(), "wb");
    if (!o.save.empty() && (!f || fwrite(latent.data(), 4, latent.size(), f) != latent.size() || fclose(f) != 0)) Stop("save", "cannot write " + o.save);
    if (alone && !o.stop) {
      kept.clear(), whole.reset(), swap.reset();  // the GPU gives everything back before the picture is made
      const auto d0 = Clock::now();
      Vec rgb;
      std::string wrong = SmallDecoder().Decode(decoder, latent, 2 * side, &rgb);
      if (wrong.empty()) wrong = WritePng(o.png, rgb, 16 * side, 16 * side);
      if (!wrong.empty()) Stop("the picture", wrong);
      Say("picture: %d x %d, made of the numbers in %.1f s; the whole %.1f s", 16 * side, 16 * side, Ms(d0) / 1000, Ms(g_start) / 1000);
    }
    Say("memory: %ld MB less free at the lowest point, %ld MB peak in the program itself", free0 - g_min_free.load(), ProcMb("/proc/self/status", "VmHWM:"));
    Say("DONE");
    fflush(stdout);
    _exit(0);
  }
  Looks(got);
  if (o.real) {
    got = Unpatch(got, side);
    const Vec none(got.size(), 0.0f);
    Vec turned = got;  // a control: one point to the side must score badly
    std::rotate(turned.begin(), turned.begin() + 1, turned.end());
    Say("the whole step against the ggml engine: %.1f dB; control, one point to the side: %.1f dB", SnrDb(wanted, got, none), SnrDb(wanted, turned, none));
    if (o.watch) whole->Ranges();
    if (!o.save.empty()) {
      FILE* f = fopen(o.save.c_str(), "wb");
      if (!f || fwrite(got.data(), 4, got.size(), f) != got.size() || fclose(f) != 0) Stop("save", "cannot write " + o.save);
    }
  }
  if (o.profile && LeftMs() > 2 * first) whole->Profile();
  Say("memory: %ld MB less free at the lowest point, %ld MB peak in the program itself", free0 - g_min_free.load(),
      ProcMb("/proc/self/status", "VmHWM:"));
  if (o.check) {
    const auto c0 = Clock::now();
    const Vec want = CpuRun(in, rope, o.blocks);
    Vec swapped = want;  // a control: the right numbers one token out of place must score badly
    std::rotate(swapped.begin(), swapped.begin() + kDim, swapped.end());
    const double db = SnrDb(want, got, in.x);
    Say("the GPU's answer is %s", db > 30 ? "RIGHT" : "WRONG");
    Say("against the CPU in 32 bit (%.1f s): %.1f dB; control, one token out of place: %.1f dB", Ms(c0) / 1000, db,
        SnrDb(want, swapped, in.x));
  }
  Say("DONE");
  fflush(stdout);
  _exit(0);
}

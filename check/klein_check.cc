// FLUX.2 Klein 4B on ML Drift, against the ggml engine's own numbers for the same picture.
//   klein_check model=<neutral .safetensors> in=<folder> type=.. [steps=4] [sum=] [parts=3 swap=|store=] [kernels=] [save=] [watch=1]
//   klein_check model=.. words=<prepared words> decoder=<taef2 .safetensors> png=<file> type=.. [..]
//     a whole picture with nothing of the ggml engine beside it
//     <folder> holds what the engine's model saw and gave as .f32: latent, timestep, text, rope, output, and for a whole run latent.1 and so on, and final
#include "ml_drift/samples/check/klein.h"
#include "ml_drift/samples/check/picture.h"

int main(int argc, char** argv) {
  if (FILE* f = fopen("/proc/self/oom_score_adj", "w")) {  // as in gpu_check.cc: the program goes before the phone does
    fputs("1000", f);
    fclose(f);
  }
  Options o;
  o.real = o.lift = true, o.passes = 0, o.profile = false, o.tokens = 1024, o.steps = 1, o.heads = klein::kHeads;
  for (int i = 1; i < argc; ++i) {
    const std::string a = argv[i];
    const size_t eq = a.find('=');
    if (eq == std::string::npos || !Take(a.substr(0, eq), a.substr(eq + 1), &o)) {
      Say("unknown argument %s", a.c_str());
      return 1;
    }
  }
  const int side = static_cast<int>(std::lround(std::sqrt(static_cast<double>(o.tokens))));
  const bool alone = o.in.empty();  // a picture out of prepared words
  if (o.model.empty() || (alone && (o.words.empty() || o.decoder.empty() || o.png.empty())) || side * side != o.tokens || o.steps < 1 || o.parts < 1 || (o.parts != 1 && o.parts != 2 && o.parts != 3 && o.parts != 5 && o.parts != 15)) {
    Say("klein_check model= in=, or model= words= decoder= png= [tokens=a square] [steps=] [parts=1, 2, 3, 5 or 15]");
    return 1;
  }
  if ((!o.swap.empty() && (o.parts < 2 || !o.Int8())) || (o.watch && o.parts > 1) || (!o.round.empty() && !o.F32())) {
    Say("swap= and store= need parts and 8-bit weights; watch= needs the model in one; round= a 32-bit type");
    return 1;
  }
  const long free0 = ProcMb("/proc/meminfo", "MemAvailable:");
  Guard();
  MUST(md::cl::LoadOpenCL());
  md::cl::Environment env;
  md::cl::EnvironmentOptions eo;
  eo.priority = o.low ? md::cl::PriorityHint::kLow : md::cl::PriorityHint::kNormal;
  MUST(md::cl::CreateEnvironment(&env, eo));
  Say("GPU %s, %ld MB free; %d tokens (%dx%d picture), %s, %d parts", Chip(env).c_str(), free0, o.tokens, side * 16, side * 16, o.type.c_str(), o.parts);

  WeightsFile file;
  const std::string bad = file.Open(o.model);
  if (!bad.empty()) Stop("weights", bad);
  g_file = &file, g_name = klein::Name;
  const size_t points = static_cast<size_t>(o.tokens) * klein::kPoints;
  Vec latent, read;  // the words as the text model gives them
  WeightsFile decoder;
  if (alone) {
    WeightsFile from;
    std::string wrong = decoder.Open(o.decoder);
    if (wrong.empty() && !SmallDecoder::Flux2(decoder)) wrong = "this decoder is not FLUX.2's";
    if (wrong.empty()) wrong = from.Open(o.words);
    if (wrong.empty()) wrong = from.Read("noise", {klein::kPoints, side, side}, &latent);
    if (wrong.empty()) wrong = from.Read("text", {klein::kTextTokens, klein::kText}, &read);
    if (!wrong.empty()) Stop("words", wrong);
  } else {
    latent = ReadFloats(o.in + "/latent.f32", points);
    read = ReadFloats(o.in + "/text.f32", static_cast<size_t>(klein::kTextTokens) * klein::kText);
  }
  const Vec none(points, 0.0f);
  const klein::Rope rope = klein::MakeRope(side);
  if (!alone) {  // the engine's own table: [cos, -sin, sin, cos] for every pair
    const Vec r = ReadFloats(o.in + "/rope.f32", 4 * rope.c.size());
    float off = 0;
    for (size_t i = 0; i < rope.c.size(); ++i) off = std::max({off, std::fabs(rope.c[i] - r[4 * i]), std::fabs(rope.s[i] - r[4 * i + 2])});
    Say("positions: at most %.1e away from the engine's", off);
    if (off > 1e-3f) Stop("positions", "not the engine's");
  }
  auto t0 = Clock::now();
  const Vec words = klein::Words(read, o.sum);
  Vec().swap(read);
  std::vector<Vec> numbers;
  const std::vector<float> at = klein::Times(o.tokens, alone || o.steps > 1 ? o.steps : 4);
  for (int i = 0; i < o.steps; ++i) {
    if (!alone) {
      const float there = ReadFloats(o.in + "/timestep" + (i ? "." + std::to_string(i) : "") + ".f32", 1)[0];
      if (std::fabs(there - at[i]) > 1e-4f) Stop("schedule", "step " + std::to_string(i) + " is at " + std::to_string(at[i]) + ", the engine's at " + std::to_string(there));
    }
    numbers.push_back(klein::StepNumbers(at[i], o.sum));
  }
  Say("words and step numbers on the processor: %.1f s", Ms(t0) / 1000);

  std::unique_ptr<Swap> swap;  // before the parts that point into it
  std::vector<std::unique_ptr<klein::Gpu>> kept;
  if (!o.swap.empty()) swap = std::make_unique<Swap>(&env, o.swap, o.parts, o.store ? StoreKey(env, o, file) : "", file.RowBytes());
  std::unique_ptr<Kernels> kernels;
  if (!o.kernels.empty()) kernels = std::make_unique<Kernels>(&env, o.kernels, KernelsKey(env));
  std::unique_ptr<klein::Gpu> whole;
  g_working = true;
  for (int i = 0; i < o.steps; ++i) {
    Vec x = klein::Turn(latent, klein::kPoints);
    double ms;
    if (o.parts == 1) {
      if (!whole) {
        whole = std::make_unique<klein::Gpu>(&env, o);
        whole->Load(x, words, numbers[i], rope, 0, klein::kUnits);
      } else {
        whole->Next(x, numbers[i]);
      }
      ms = whole->Pass();
      x = whole->Output();
      Looks(x);
      if (o.watch) whole->Ranges();
    } else {
      ms = InParts<klein::Gpu>(&env, o, klein::kUnits, swap.get(), &kept, &x, [&](klein::Gpu& p, int from, int to) { p.Load(x, words, numbers[i], rope, from, to); },
                               [&](klein::Gpu& p) { p.Next(x, numbers[i]); });
    }
    if (i == 0 && kernels) kernels->Finish();
    const Vec v = klein::Turn(x, o.tokens);
    if (i == 0 && !alone) {
      const Vec want = ReadFloats(o.in + "/output.f32", points);
      Vec turned = v;  // a control: one point to the side must score badly
      std::rotate(turned.begin(), turned.begin() + 1, turned.end());
      const double db = SnrDb(want, v, none);
      Say("the first step against the ggml engine: %.1f dB; control, one point to the side: %.1f dB", db, SnrDb(want, turned, none));
    }
    for (size_t j = 0; j < points; ++j) latent[j] += (at[i + 1] - at[i]) * v[j];
    for (float n : latent)
      if (!std::isfinite(n)) Stop("the picture", "step " + std::to_string(i + 1) + " gave numbers that are not finite");
    Say("step %d of %d, %.0f ms", i + 1, o.steps, ms);
    if (alone) continue;
    const std::string next = o.in + (i + 1 < o.steps ? "/latent." + std::to_string(i + 1) : std::string("/final")) + ".f32";
    if (o.steps > 1) Say("after it, against the ggml engine: %.1f dB", SnrDb(ReadFloats(next, points), latent, none));
  }
  if (!o.save.empty()) {
    FILE* f = fopen(o.save.c_str(), "wb");
    if (!f || fwrite(latent.data(), 4, points, f) != points || fclose(f) != 0) Stop("save", "cannot write " + o.save);
  }
  if (alone) {
    whole.reset(), kept.clear(), swap.reset();  // the GPU gives everything back before the picture is made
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

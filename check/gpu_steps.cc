// The program that another one starts to have a model's steps calculated on the GPU, and that says whether this GPU can do it at all.
//
//   gpu_steps test [type=int8]
//     One line on the output, everything else on the error output:
//       right way=1     the answers are right with the chip's own 8-bit kernels; way=2: only without them (i8conv=0)
//       wrong answers   the GPU calculates wrong;  wrong small: it loses small numbers
//       failed <why>    it could not be tried: no driver, a crash, out of time or memory
//     Exit code 0, 10 or 20. Every way runs in a process of its own, so a driver that crashes takes only that one with it.
//
//   gpu_steps model=<rows file of Anima or FLUX.2 Klein> type=int8 lift=1 sum32=1 sum=0.0625 [parts= store=|swap= kernels= seconds=<for one step>]
//     "ready <mark>" when it can be asked: which weights file it has. Then line by line, until the input closes or "quit":
//       dit <folder>    the folder holds x.f32 (the latent, channel by channel), x.shape ("width height channels"), t.f32 (the time, 1 to 0), text.f32,
//                       and, where the picture has LoRAs, loras.txt: one a line, "<strength> <file>"
//         -> done <ms>  the answer is in <folder>/out.f32, of x's shape
//         -> stopped    a "stop" came; it is looked for between the short pieces that the GPU gets its work in
//         -> error <why>, and the program ends
//     A "stop" that comes too late, when the answer is out, is not answered. The model stays loaded; another size or other LoRAs load it again, other words do not.
#include <cerrno>
#include <signal.h>
#include <sys/wait.h>

#include "ml_drift/samples/check/anima.h"
#include "ml_drift/samples/check/klein.h"

namespace {

// Lines from the input, without waiting for one where that is asked.
class Lines {
 public:
  bool Next(std::string* line, bool wait) {
    for (;;) {
      const size_t end = have_.find('\n');
      if (end != std::string::npos) {
        *line = have_.substr(0, end);
        have_.erase(0, end + 1);
        return true;
      }
      pollfd in = {0, POLLIN, 0};
      const int r = poll(&in, 1, wait ? -1 : 0);
      if (r < 0 && errno == EINTR) continue;
      if (r <= 0) return false;
      char b[4096];
      const ssize_t n = read(0, b, sizeof b);
      if (n <= 0) ClearMarks(), _exit(0);  // nobody asks any more
      have_.append(b, n);
    }
  }

 private:
  std::string have_;
};

int g_units = 0;  // the blocks an Anima file has: 28, or 40 in the larger one

// What each family makes of the same four files.
struct Anima {
  using Model = AnimaGpu;
  static constexpr int kChannels = 16, kCell = 2;
  int units = g_units;
  static constexpr size_t kTextSize = static_cast<size_t>(kTextTokens) * ::kText;
  static constexpr const char* kFirst = "set0.self.q";
  Rope rope;
  Inputs in;
  int wide = 0, high = 0;
  void Size(int w, int h) { wide = w, high = h, rope = MakeRope(w * h, std::pow(4.0, 42.0 / 40), w); }
  void Text(const Vec& v, float) { in.text = v; }
  void Time(float t, float) { in.t = TimeWave(t); }
  Vec In(const Vec& z) const { return Patches(z, wide, high); }
  Vec Out(const Vec& x) const { return Unpatch(x, wide, high); }
  void Load(Model& m, const Vec& x, int from, int to) {
    in.x = x;
    m.Load(in, rope, from, to);
  }
  void Next(Model& m, const Vec& x) { m.Next(x, in.t); }
  void Words(Model& m) { m.Words(in.text); }
};
struct Klein {
  using Model = klein::Gpu;
  static constexpr int units = klein::kUnits, kChannels = klein::kPoints, kCell = 1;
  static constexpr size_t kTextSize = static_cast<size_t>(klein::kTextTokens) * klein::kText;
  static constexpr const char* kFirst = "set0.qkv";
  klein::Rope rope;
  Vec words, now;
  std::map<float, Vec> numbers;  // of every time asked for so far: the next picture asks for the same ones
  int wide = 0, high = 0;
  void Size(int w, int h) { wide = w, high = h, rope = klein::MakeRope(w, h); }
  void Text(const Vec& v, float sum) { words = klein::Words(v, sum); }
  void Time(float t, float sum) {
    auto it = numbers.find(t);
    if (it == numbers.end()) {
      if (numbers.size() > 64) numbers.clear();
      it = numbers.emplace(t, klein::StepNumbers(t, sum)).first;
    }
    now = it->second;
  }
  Vec In(const Vec& z) const { return klein::Turn(z, kChannels); }
  Vec Out(const Vec& x) const { return klein::Turn(x, static_cast<size_t>(wide) * high); }
  void Load(Model& m, const Vec& x, int from, int to) { m.Load(x, words, now, rope, from, to); }
  void Next(Model& m, const Vec& x) { m.Next(x, now); }
  void Words(Model& m) { m.Words(words); }
};

template <typename Family>
void Serve(md::cl::Environment* env, Options o, const WeightsFile& file) {
  using Model = typename Family::Model;
  Family f;
  Lines lines;
  std::unique_ptr<Kernels> kernels;
  if (!o.kernels.empty()) kernels = std::make_unique<Kernels>(env, o.kernels, KernelsKey(*env));
  std::unique_ptr<Swap> swap;  // before the parts that point into it
  std::vector<std::unique_ptr<Model>> kept;
  std::unique_ptr<Model> whole;
  Vec text;
  int words = 0;  // counts the changes of the text
  std::string beside;  // the LoRAs that are loaded, as they were asked for
  std::unique_ptr<Loras> loras;
  auto Stopped = [&] {
    std::string l;
    if (!lines.Next(&l, false)) return false;
    if (l == "quit") ClearMarks(), _exit(0);
    if (l != "stop") StopOwn("asked", "\"" + l + "\" while a step is running");
    return true;
  };
  auto Fresh = [&](Model& m) {  // a loaded part may still hold the words of the picture before
    if (m.words != words) f.Words(m), m.words = words;
  };
  g_idle = true;
  Answer("ready " + file.Mark());
  for (std::string line; lines.Next(&line, true);) {
    if (line == "quit") ClearMarks(), _exit(0);
    if (line == "stop") continue;
    if (line.rfind("dit ", 0) != 0) Stop("asked", "\"" + line + "\" is not known");
    g_since = Ms(g_start), g_idle = false;
    const auto t0 = Clock::now();
    const std::string dir = line.substr(4), out = dir + "/out.f32";
    unlink(out.c_str());
    int w = 0, h = 0, c = 0;
    if (FILE* s = fopen((dir + "/x.shape").c_str(), "r")) {
      if (fscanf(s, "%d %d %d", &w, &h, &c) != 3) w = 0;
      fclose(s);
    }
    if (c != Family::kChannels || w < 4 || h < 4 || w > 1024 || h > 1024 || w % Family::kCell || h % Family::kCell)
      Stop("size", std::to_string(w) + " x " + std::to_string(h) + " x " + std::to_string(c) + " is not one this program draws");
    const Vec z = ReadFloats(dir + "/x.f32", static_cast<size_t>(w) * h * c);
    const float t = ReadFloats(dir + "/t.f32", 1)[0];
    Vec now = ReadFloats(dir + "/text.f32", Family::kTextSize);
    for (const Vec* v : {&z, static_cast<const Vec*>(&now)})
      for (float n : *v)
        if (!std::isfinite(n)) Stop("input", "numbers that are not finite");
    if (!(t >= 0 && t <= 1)) Stop("input", "the time " + std::to_string(t) + " is not between 0 and 1");
    const int wide = w / Family::kCell, high = h / Family::kCell;
    std::string list;
    if (FILE* s = fopen((dir + "/loras.txt").c_str(), "rb")) {
      char b[4096];
      for (size_t n; (n = fread(b, 1, sizeof b, s)) > 0;) list.append(b, n);
      fclose(s);
    }
    const bool other = list != beside;
    if (other) {
      kept.clear(), whole.reset(), swap.reset();
      g_lora = nullptr, loras = std::make_unique<Loras>(), beside = list;
      if (const std::string bad = loras->Open(list, file); !bad.empty()) Stop("lora", bad);
      if (loras->Count()) g_lora = loras.get();
      Say("LoRA: %zu layers have one", loras->Count());
    }
    if (other || wide != f.wide || high != f.high) {
      kept.clear(), whole.reset(), swap.reset();
      f.Size(wide, high);
      o.tokens = wide * high;
      if (!o.swap.empty()) swap = std::make_unique<Swap>(env, o.swap, o.parts, o.store ? StoreKey(*env, o, file) : "", file.RowBytes());
    }
    if (now != text) text = std::move(now), f.Text(text, o.sum), ++words;
    f.Time(t, o.sum);
    g_working = true;
    Vec x = f.In(z);
    double ms = 0;
    if (o.parts == 1) {
      if (!whole) {
        whole = std::make_unique<Model>(env, o);
        f.Load(*whole, x, 0, f.units);
        whole->words = words;
      } else {
        Fresh(*whole);
        f.Next(*whole, x);
      }
      whole->stop = Stopped;
      ms = whole->Pass();
      if (ms >= 0) x = whole->Output();
    } else {
      ms = InParts<Model>(env, o, f.units, swap.get(), &kept, &x, [&](Model& m, int from, int to) { f.Load(m, x, from, to), m.words = words; },
                          [&](Model& m) { Fresh(m), f.Next(m, x); }, Stopped);
    }
    g_working = false;
    if (ms < 0) {
      Say("stopped after %.1f s", Ms(t0) / 1000);
      g_idle = true;
      Answer("stopped");
      continue;
    }
    const Vec v = f.Out(x);
    if (!Looks(v)) {  // before what was kept is called good
      if (kernels) kernels->Bad();
      ReadyPart::Bad();
      Stop("the answer", "numbers that are not finite, or nearly all zero");
    }
    if (kernels) kernels->Finish(), kernels.reset();
    ReadyPart::Good();
    FILE* to = fopen(out.c_str(), "wb");
    const bool whole_file = to && fwrite(v.data(), 4, v.size(), to) == v.size();
    if (!to || fclose(to) != 0 || !whole_file) Stop("the answer", "cannot write " + out);
    Say("step at %.4f, %d x %d: %.0f ms on the GPU, %.0f in all", t, w, h, ms, Ms(t0));
    g_idle = true;
    Answer("done " + std::to_string(static_cast<long>(Ms(t0))));
  }
}

md::cl::Environment* Open(const Options& o) {
  MUST(md::cl::LoadOpenCL());
  auto* env = new md::cl::Environment;  // until the program ends
  md::cl::EnvironmentOptions eo;
  eo.priority = o.low ? md::cl::PriorityHint::kLow : md::cl::PriorityHint::kNormal;
  MUST(md::cl::CreateEnvironment(env, eo));
  Say("GPU %s, %ld MB free", Chip(*env).c_str(), ProcMb("/proc/meminfo", "MemAvailable:"));
  return env;
}

constexpr int kRight = 0, kWrongAnswers = 10, kWrongSmall = 11, kFailed = 20;

// One way of calculating, tried to the end: made-up numbers against the processor, then the smallest scales the models use.
int Try(const Options& o) {
  Guard();
  md::cl::Environment* env = Open(o);
  const Inputs in = MakeInputs(o.tokens);
  const Rope rope = MakeRope(o.tokens);
  Vec got;
  {
    AnimaGpu gpu(env, o);
    gpu.Load(in, rope, 0, o.blocks);
    Say("one pass: %.0f ms", gpu.Pass());
    got = gpu.Output();
  }
  const Vec want = CpuRun(in, rope, o.blocks);
  Vec aside = want;  // the right numbers one token out of place must not pass
  std::rotate(aside.begin(), aside.begin() + kDim, aside.end());
  const double db = SnrDb(want, got, in.x), control = SnrDb(want, aside, in.x);
  Say("against the processor: %.1f dB; control, one token out of place: %.1f dB", db, control);
  if (!(control < 30)) Stop("the test", "its own control passes");
  if (!(db > 30)) return kWrongAnswers;
  for (int tokens : {o.tokens, 1})  // one token takes another kernel
    if (Gpu(env, o).Proof(tokens) != 0) return kWrongSmall;
  return kRight;
}

int Test(Options o) {
  bool answers = false, small = false;
  std::string why;
  for (int way = 1; way <= 2; ++way) {
    o.i8conv = way == 1;
    Say("way %d: 8-bit weights, %s", way, o.i8conv ? "the chip's own 8-bit kernels" : "no 8-bit kernels");
    const pid_t child = fork();
    if (child < 0) Stop("the test", "no second process");
    if (child == 0) {
      g_answer = -1;  // only the first process answers
      g_since = Ms(g_start);  // every way has the whole time
      const int r = Try(o);
      fflush(stdout);
      _exit(r);
    }
    int state = 0;
    pid_t ended = 0;
    for (const auto t0 = Clock::now(); (ended = waitpid(child, &state, WNOHANG)) == 0 && Ms(t0) < (g_max_seconds + 10) * 1000;) usleep(20000);
    if (ended == 0) {  // its own clock did not end it: stuck in the driver
      kill(child, SIGKILL);
      why = "no answer in time";
      continue;  // not waited for: a process stuck in a driver may never go
    }
    const int code = ended == child && WIFEXITED(state) ? WEXITSTATUS(state) : -1;
    Say("way %d: %s %d", way, code < 0 ? "signal" : "exit", code < 0 ? WTERMSIG(state) : code);
    if (code == kRight) {
      Answer("right way=" + std::to_string(way));
      return 0;
    }
    if (code == kWrongAnswers) answers = true;
    else if (code == kWrongSmall) small = true;
    else why = code < 0 ? "crashed, signal " + std::to_string(WTERMSIG(state)) : code == 3 ? "memory" : code == 4 ? "no answer in time" : "the driver could not be used";
  }
  if (answers || small) {
    Answer(answers ? "wrong answers" : "wrong small");
    return 10;
  }
  Answer("failed " + why);
  return kFailed;
}

}  // namespace

int main(int argc, char** argv) {
  g_answer = dup(1);
  if (g_answer < 0 || dup2(2, 1) < 0) return 1;  // what is said goes to the log, only answers to the output
  if (FILE* f = fopen("/proc/self/oom_score_adj", "w")) {  // as in gpu_check.cc: this program goes before the phone does
    fputs("1000", f);
    fclose(f);
  }
  Options o;
  const bool test = argc > 1 && std::string(argv[1]) == "test";
  o.passes = 0, o.profile = false, o.head = false, o.lift = o.sum32 = true;
  if (test) o.tokens = 1024, o.blocks = o.sets = 1, o.check = true;
  else o.real = o.tanh = true, o.sum = 0.0625f;
  for (int i = test ? 2 : 1; i < argc; ++i) {
    const std::string a = argv[i];
    const size_t eq = a.find('=');
    if (eq == std::string::npos || !Take(a.substr(0, eq), a.substr(eq + 1), &o)) Stop("argument", a);
  }
  if (test) {
    const int r = Test(o);
    fflush(stdout);
    _exit(r);
  }
  if (o.model.empty() || o.parts < 1) Stop("argument", "model= is needed");
  if ((!o.swap.empty() && (o.parts < 2 || !o.Int8())) || (!o.round.empty() && !o.F32())) Stop("argument", "swap= and store= need parts= and 8-bit weights; round= a 32-bit type");
  WeightsFile file;
  if (const std::string bad = file.Open(o.model); !bad.empty()) Stop("weights", bad);
  const bool anima = file.Has(AnimaName(Anima::kFirst));
  if (!anima && !file.Has(klein::Name(Klein::kFirst))) Stop("weights", "neither Anima nor FLUX.2 Klein");
  while (anima && file.Has(AnimaName("set" + std::to_string(g_units) + ".self.q"))) ++g_units;
  if (anima && g_units != 28 && g_units != 40) Stop("weights", "Anima with " + std::to_string(g_units) + " blocks, 28 or 40 are known");
  if (anima ? g_units % o.parts != 0 : o.parts != 1 && o.parts != 2 && o.parts != 3 && o.parts != 5 && o.parts != 15) Stop("argument", "parts= must cut the model into equal parts");
  g_file = &file, g_name = anima ? AnimaName : klein::Name;
  if (anima) o.blocks = o.sets = g_units;
  else o.heads = klein::kHeads;
  Guard(true);
  md::cl::Environment* env = Open(o);
  Say("%s, %d blocks, %s, %d parts", anima ? "Anima" : "FLUX.2 Klein", anima ? g_units : klein::kUnits, o.type.c_str(), o.parts);
  if (anima) Serve<Anima>(env, o, file);
  else Serve<Klein>(env, o, file);
  _exit(0);
}

// Host test: which DiT progress callbacks move the bar (DitStepCount.hpp, TG-052).
//
//   bash backend/tests/run.sh
//
// The streams below are the engine's callbacks as they come with the weights streamed from disk
// (`all=disk`): before each sampler step the loader reports every graph segment, (0, n) polls then
// (n, n). A segment whose tensor count equals the steps asked for must not count as the last step
// (the S25, MOSS 4-step at 4 steps with `all=disk`: the bar sat at 4/4 from the first step to the end).
#include <cstdio>
#include <vector>

#include "../src/DitStepCount.hpp"

namespace {

int failures = 0;

void expect(bool ok, const char *what) {
  if (!ok) {
    std::printf("FAIL %s\n", what);
    ++failures;
  }
}

struct Ev {
  int step, total;
};

// What the bar shows after each callback: the step counted, or -1 before the sampler started.
std::vector<int> run(const std::vector<Ev> &evs, int expected, int requested, bool jumps = false) {
  DitStepCount c;
  c.jumps = jumps;
  std::vector<int> shown;
  for (const Ev &e : evs) {
    c.offer(e.step, e.total, expected, requested);
    shown.push_back(c.started ? c.sampled : -1);
  }
  return shown;
}

// One streamed step of MOSS: segments of 4, 10 and 12 tensors (the S25's log), then the sampler's report.
void streamedStep(std::vector<Ev> &evs, int sampler_step, int steps) {
  for (int seg : {4, 12, 10, 12, 10}) {
    evs.push_back({0, seg});
    evs.push_back({seg, seg});
  }
  evs.push_back({sampler_step, steps});
}

}  // namespace

int main() {
  // ⭐ The reproduction: 4 steps asked, a 4-tensor segment before every step.
  {
    std::vector<Ev> evs{{0, 4}};  // the sampler's start
    for (int k = 1; k <= 4; ++k) streamedStep(evs, k, 4);
    const auto shown = run(evs, 4, 4);
    // After the first step's loads, before the sampler reported step 1: still 0.
    expect(shown[10] == 0, "a 4-tensor segment is not step 4 of 4");
    int prev = 0;
    bool monotone = true;
    for (size_t i = 0; i < evs.size(); ++i) {
      if (evs[i].total == 4 && evs[i].step == 0) continue;
      if (shown[i] < prev) monotone = false;
      prev = shown[i];
    }
    expect(monotone, "the bar never goes back");
    // Each sampler report lands as itself.
    int k = 0;
    for (size_t i = 0; i < evs.size(); ++i)
      if (evs[i].total == 4 && i % 11 == 0 && i > 0) expect(shown[i] == ++k, "sampler step counted in turn");
    expect(shown.back() == 4, "ends at 4 of 4");
  }

  // The same at 8 steps with an 8-tensor segment (a LoRA's block, TG-052's 8-step render).
  {
    std::vector<Ev> evs{{0, 8}, {0, 8}, {8, 8}};
    const auto shown = run(evs, 8, 8);
    expect(shown.back() == 0, "an 8-tensor segment before step 1 leaves the bar at 0");
    evs = {{0, 8}, {1, 8}, {2, 8}, {0, 8}, {8, 8}, {3, 8}};
    const auto later = run(evs, 8, 8);
    expect(later[4] == 2 && later[5] == 3, "a segment mid-render does not jump to 8");
  }

  // Unstreamed renders are unchanged: every step in turn, then the end.
  {
    std::vector<Ev> evs{{0, 8}};
    for (int k = 1; k <= 8; ++k) evs.push_back({k, 8});
    const auto shown = run(evs, 8, 8);
    for (int k = 0; k <= 8; ++k) expect(shown[k] == k, "plain steps 0..8");
  }

  // A repeated report (Heun's paired calls, the closing call) is fine.
  {
    const auto shown = run({{0, 4}, {1, 4}, {1, 4}, {2, 4}, {3, 4}, {4, 4}, {4, 4}}, 4, 4);
    expect(shown.back() == 4, "repeats count once");
  }

  // An img2img's trimmed schedule (denoise 0.5 of 8: 5 sampler steps) still counts.
  {
    const auto shown = run({{0, 5}, {1, 5}, {2, 5}, {3, 5}, {4, 5}, {5, 5}}, 5, 8);
    expect(shown.back() == 5, "trimmed schedule");
  }

  // A total that is not the schedule's (a 20-tensor Anima block, VAE tiles) never counts.
  {
    const auto shown = run({{0, 20}, {20, 20}, {3, 3}}, 8, 8);
    expect(shown.back() == -1, "other totals ignored");
  }

  // TG-019: a reference or img2img encode of exactly `steps` tiles runs before sampling, and the engine wrapper routes
  // its tiles as total 0 (outside "generating image:"). This block only pins that offer() drops a total of 0 and the
  // sampler then counts from 0; it cannot fail for a pin that moves "generating image:" before the encodes (the tiles
  // would then come as k of steps). The real guard is the wrapper's window and the engine's log order, not this test.
  {
    std::vector<Ev> evs;
    for (int t = 0; t <= 4; ++t) evs.push_back({t, 0});  // 4 tiles of the encode
    evs.push_back({4, 0});                                // the tiler's closing report
    const size_t encoded = evs.size();
    evs.push_back({0, 4});  // the sampler's start
    for (int k = 1; k <= 4; ++k) evs.push_back({k, 4});
    const auto shown = run(evs, 4, 4);
    expect(shown[encoded - 1] == -1, "an encode's tiles do not start the bar");
    expect(shown[encoded] == 0, "the sampler starts at 0 after the encode");
    for (int k = 1; k <= 4; ++k) expect(shown[encoded + k] == k, "each step after the encode counts in turn");
  }

  // ⚠ dit/116's mossrun shows a 4-step pack asked for 8 as 2, 4, 6, 8: that route keeps the jumps.
  {
    const auto shown = run({{0, 8}, {2, 8}, {4, 8}, {6, 8}, {8, 8}}, 8, 8, /*jumps=*/true);
    expect(shown[1] == 2 && shown.back() == 8, "the scaled route moves");
  }

  if (failures) {
    std::printf("dit_step_count_test: %d failure(s)\n", failures);
    return 1;
  }
  std::printf("dit_step_count_test: ok\n");
  return 0;
}

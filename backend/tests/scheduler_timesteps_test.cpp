// Host test: the SD/SDXL schedulers' timesteps against diffusers 0.40.0.
//
//   bash backend/tests/run.sh          (needs backend/3rdparty, from fetch_deps.sh)
//
// The expected lists were printed by diffusers' own schedulers (SD/SDXL betas:
// 1000 steps, scaled_linear 0.00085 to 0.012):
//   EulerDiscreteScheduler / EulerAncestralDiscreteScheduler /
//   DPMSolverMultistepScheduler(timestep_spacing="trailing")   -> kTrailing
//   EulerDiscreteScheduler(timestep_spacing="leading", steps_offset=0)
//                                                              -> kLeading
//   LCMScheduler(original_inference_steps=50)                  -> kLcm
// SDXL uses trailing and SD 1.5 leading (Pipeline.hpp). 16 and 48 steps pin
// numpy's rounding (half to even, and arange's delta), which a plain
// std::round gets wrong by 1.
//
// `scheduler_timesteps_test --dump` prints the trailing list for 1 to 50 steps,
// for a full comparison with numpy.
#include <cmath>
#include <cstdio>
#include <cstring>
#include <map>
#include <memory>
#include <string>
#include <vector>

#include "../src/DPMSolverMultistepScheduler.hpp"
#include "../src/DPMSolverSDEScheduler.hpp"
#include "../src/EulerAncestralDiscreteScheduler.hpp"
#include "../src/EulerDiscreteScheduler.hpp"
#include "../src/LCMScheduler.hpp"

using List = std::vector<int>;

static const std::map<int, List> kTrailing = {
    {4, {999, 749, 499, 249}},
    {8, {999, 874, 749, 624, 499, 374, 249, 124}},
    {16, {999, 937, 874, 811, 749, 687, 624, 561, 499, 437, 374, 311, 249, 187,
          124, 61}},
    {20, {999, 949, 899, 849, 799, 749, 699, 649, 599, 549, 499, 449, 399, 349,
          299, 249, 199, 149, 99, 49}},
    {48, {999, 978, 957, 936, 916, 895, 874, 853, 832, 811, 791, 770,
          749, 728, 707, 686, 666, 645, 624, 603, 582, 561, 541, 520,
          499, 478, 457, 436, 416, 395, 374, 353, 332, 311, 291, 270,
          249, 228, 207, 186, 166, 145, 124, 103, 82,  61,  41,  20}},
};

static const std::map<int, List> kLeading = {
    {4, {750, 500, 250, 0}},
    {8, {875, 750, 625, 500, 375, 250, 125, 0}},
    {20, {950, 900, 850, 800, 750, 700, 650, 600, 550, 500, 450, 400, 350, 300,
          250, 200, 150, 100, 50, 0}},
};

static const std::map<int, List> kLcm = {
    {4, {999, 759, 499, 259}},
    {8, {999, 879, 759, 639, 499, 379, 259, 139}},
    {20, {999, 959, 899, 859, 799, 759, 699, 659, 599, 559, 499, 459, 399, 359,
          299, 259, 199, 159, 99, 59}},
};

static int failures = 0;

static List toList(const xt::xarray<float> &t) {
  List out;
  for (size_t i = 0; i < t.size(); ++i) out.push_back(int(std::lround(t(i))));
  return out;
}

static std::string str(const List &l) {
  std::string s;
  for (size_t i = 0; i < l.size(); ++i)
    s += (i ? ", " : "") + std::to_string(l[i]);
  return s;
}

static void expectList(const char *what, int n, const List &got,
                       const List &want) {
  if (got == want) return;
  ++failures;
  std::printf("FAIL %s, %d steps\n  got  %s\n  want %s\n", what, n,
              str(got).c_str(), str(want).c_str());
}

static void expectNear(const char *what, int n, double got, double want,
                       double tol) {
  if (std::fabs(got - want) <= tol) return;
  ++failures;
  std::printf("FAIL %s, %d steps: got %.6f, want %.6f\n", what, n, got, want);
}

template <class S>
static std::unique_ptr<S> euler(const char *spacing) {
  return std::make_unique<S>(1000, 0.00085f, 0.012f, "scaled_linear", "epsilon",
                             spacing, 0, false, false);
}

static std::unique_ptr<LCMScheduler> lcm(bool trailing) {
  auto s = std::make_unique<LCMScheduler>(1000, 0.00085f, 0.012f,
                                          "scaled_linear", "epsilon", 50, 10.0f,
                                          true, false);
  s->set_trailing(trailing);
  return s;
}

int main(int argc, char **argv) {
  if (argc > 1 && std::strcmp(argv[1], "--dump") == 0) {
    for (int n = 1; n <= 50; ++n) {
      List l;
      for (float t : trailing_timesteps(1000, n)) l.push_back(int(t));
      std::printf("%d: %s\n", n, str(l).c_str());
    }
    return 0;
  }

  int checks = 0;
  for (const auto &[n, want] : kTrailing) {
    auto e = euler<EulerDiscreteScheduler>("trailing");
    e->set_timesteps(n);
    expectList("Euler trailing", n, toList(e->get_timesteps()), want);
    // diffusers: init_noise_sigma = max sigma = sigma(999) for trailing.
    expectNear("Euler trailing init sigma", n, e->get_init_noise_sigma(),
               14.614647, 1e-3);

    auto a = euler<EulerAncestralDiscreteScheduler>("trailing");
    a->set_timesteps(n);
    expectList("Euler A trailing", n, toList(a->get_timesteps()), want);
    expectNear("Euler A trailing init sigma", n, a->get_init_noise_sigma(),
               14.614647, 1e-3);

    DPMSolverMultistepScheduler d(1000, 0.00085f, 0.012f, "scaled_linear", 2,
                                  "epsilon", "trailing", false, "dpmsolver++");
    d.set_timesteps(n);
    expectList("DPM++ 2M trailing", n, toList(d.get_timesteps()), want);

    // DPM++ SDE interleaves midpoints; each step's first model call is at the
    // step's own timestep (read back from its sigma, so within 0.05).
    DPMSolverSDEScheduler sde("trailing", false);
    sde.set_timesteps(n);
    List firsts;
    for (int k = 0; k < n; ++k)
      firsts.push_back(int(std::lround(
          sde.get_timesteps()(size_t(sde.first_eval_of_step(k))))));
    expectList("DPM++ SDE trailing (step timesteps)", n, firsts, want);
    expectNear("DPM++ SDE trailing init sigma", n, sde.get_init_noise_sigma(),
               14.614647, 1e-3);

    auto l = lcm(true);
    l->set_timesteps(n);
    expectList("LCM trailing", n, toList(l->get_timesteps()), want);
    checks += 9;
  }

  // Euler trailing sigmas at 4 steps (diffusers: interp of the training sigmas).
  {
    auto e = euler<EulerDiscreteScheduler>("trailing");
    e->set_timesteps(4);
    const double want[] = {14.61465, 4.08173, 1.61289, 0.69321};
    const xt::xarray<float> x = xt::zeros<float>({1});
    for (int k = 0; k < 4; ++k) {
      const int t = int(e->get_timesteps()(size_t(k)));
      (void)e->scale_model_input(x, t);
      expectNear("Euler trailing sigma", 4, e->get_current_sigma(), want[k],
                 1e-3);
      e->step(x, t, x);
      ++checks;
    }
  }

  // SD 1.5 (leading, steps_offset 0) is unchanged by 060.
  for (const auto &[n, want] : kLeading) {
    auto e = euler<EulerDiscreteScheduler>("leading");
    e->set_timesteps(n);
    expectList("Euler leading", n, toList(e->get_timesteps()), want);
    auto a = euler<EulerAncestralDiscreteScheduler>("leading");
    a->set_timesteps(n);
    expectList("Euler A leading", n, toList(a->get_timesteps()), want);
    checks += 2;
  }

  // Plain LCM keeps its own schedule.
  for (const auto &[n, want] : kLcm) {
    auto l = lcm(false);
    l->set_timesteps(n);
    expectList("LCM", n, toList(l->get_timesteps()), want);
    ++checks;
  }

  if (failures) {
    std::printf("%d of %d checks failed\n", failures, checks);
    return 1;
  }
  std::printf("all %d checks passed\n", checks);
  return 0;
}

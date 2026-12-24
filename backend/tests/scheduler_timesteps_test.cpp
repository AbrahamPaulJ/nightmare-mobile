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
// It also runs DPM++ multistep the way the pipeline does img2img, from every
// step the denoise setting can name (native review 4).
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

// One img2img run as Pipeline.hpp makes it: the picture is given the noise of
// step `start`, then a step is taken at every timestep from there on. The model
// is one that knows the clean picture, so the last step has to return it.
struct Img2Img {
  int first_index = 0;  // the scheduler's place after the first step
  bool in_step = true;  // it stays the loop's own place all the way
  bool clean = true;    // the last step returns the picture (never so for a NaN)
};

static Img2Img img2img(DPMSolverMultistepScheduler &s, int n, int start) {
  const std::vector<float> picture = {0.7f, -0.4f, 0.1f};
  const std::vector<float> noise = {0.3f, 1.1f, -0.8f};
  const std::vector<size_t> shape = {1, 1, 1, 3};
  const xt::xarray<float> x0 = xt::adapt(picture, shape);
  s.set_timesteps(n);
  s.set_begin_index(start);
  const List ts = toList(s.get_timesteps());
  const xt::xarray<int> t = {ts[size_t(start)]};
  xt::xarray<float> x = s.add_noise(x0, xt::adapt(noise, shape), t);
  Img2Img r;
  for (int i = start; i < n; ++i) {
    const float sigma = s.get_sigmas()(size_t(i));
    const float alpha = 1.0f / std::sqrt(sigma * sigma + 1.0f);
    const xt::xarray<float> eps = (x - alpha * x0) / (sigma * alpha);
    x = xt::eval(s.step(eps, ts[size_t(i)], x).prev_sample);
    if (i == start) r.first_index = int(s.get_step_index());
    if (int(s.get_step_index()) != i + 1) r.in_step = false;
  }
  for (size_t k = 0; k < picture.size(); ++k)
    if (!(std::fabs(x(0, 0, 0, k) - picture[k]) <= 1e-3f)) r.clean = false;
  return r;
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

  // DPM++ multistep in img2img starts at the step the pipeline names (native
  // review 4). Karras and exponential timesteps are rounded, so the last ones
  // repeat. Looked up by its timestep, a start among them was taken one step
  // off, and the last step ran past the end of the schedule: a broken picture.
  {
    DPMSolverMultistepScheduler d(1000, 0.00085f, 0.012f, "scaled_linear", 2,
                                  "epsilon", "leading", false, "dpmsolver++");
    d.set_exponential_sigmas(true);
    d.set_timesteps(30);
    const List all = toList(d.get_timesteps());
    // The repeat this is about: without one the runs below would prove nothing.
    expectList("DPM++ 2M Exponential, the last four", 30,
               List(all.end() - 4, all.end()), {3, 1, 1, 0});
    ++checks;
  }
  struct Sampler {
    const char *name;
    int order;
    const char *algorithm;
  };
  struct Schedule {
    const char *name;
    bool karras, exponential;
  };
  const std::vector<Sampler> samplers = {
      {"DPM++ 2M", 2, "dpmsolver++"},
      {"DPM++ 2M SDE", 2, "sde-dpmsolver++"},
      {"DPM++ 3M", 3, "dpmsolver++"},
      {"DPM++ 3M SDE", 3, "sde-dpmsolver++"}};
  const std::vector<Schedule> schedules = {{"", false, false},
                                           {" Karras", true, false},
                                           {" Exponential", false, true}};
  for (const Sampler &a : samplers) {
    for (const Schedule &b : schedules) {
      for (const char *spacing : {"leading", "trailing"}) {
        DPMSolverMultistepScheduler d(1000, 0.00085f, 0.012f, "scaled_linear",
                                      a.order, "epsilon", spacing, b.karras,
                                      a.algorithm);
        d.set_exponential_sigmas(b.exponential);
        const std::string what =
            std::string(a.name) + b.name + " (" + spacing + ")";
        for (int n : {20, 29, 30, 40, 45, 50, 60}) {
          int wrong = 0;
          for (int start = 0; start < n; ++start) {
            const Img2Img r = img2img(d, n, start);
            if (r.in_step && r.clean) continue;
            if (wrong++ == 0) {
              ++failures;
              std::printf(
                  "FAIL %s img2img, %d steps from step %d: the scheduler is at "
                  "%d after one step, want %d; the last step %s the picture\n",
                  what.c_str(), n, start, r.first_index, start + 1,
                  r.clean ? "returns" : "does not return");
            }
          }
          if (wrong > 1)
            std::printf("     and from %d other steps of the %d\n", wrong - 1,
                        n);

          // Text to image names no start, and begins at the first step.
          d.set_timesteps(n);
          const xt::xarray<float> x = xt::ones<float>({1, 1, 1, 3});
          d.step(x, int(std::lround(d.get_timesteps()(0))), x);
          expectNear((what + " text to image, place after one step").c_str(), n,
                     double(d.get_step_index()), 1, 0);
          checks += 2;
        }
      }
    }
  }

  if (failures) {
    std::printf("%d of %d checks failed\n", failures, checks);
    return 1;
  }
  std::printf("all %d checks passed\n", checks);
  return 0;
}

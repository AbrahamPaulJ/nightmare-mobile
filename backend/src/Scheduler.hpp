// Base class for diffusion schedulers
#ifndef SCHEDULER_HPP
#define SCHEDULER_HPP

#include <optional>
#include <string>
#include <xtensor/xarray.hpp>

class Scheduler {
 public:
  struct SchedulerOutput {
    xt::xarray<float> prev_sample;
    xt::xarray<float> pred_original_sample;
  };

  virtual ~Scheduler() = default;

  // Set the number of inference steps
  virtual void set_timesteps(int num_inference_steps) = 0;

  // Scale the model input (required for some schedulers like Euler)
  virtual xt::xarray<float> scale_model_input(const xt::xarray<float> &sample,
                                              int timestep) = 0;

  // Perform one step of the diffusion process
  virtual SchedulerOutput step(const xt::xarray<float> &model_output,
                               int timestep,
                               const xt::xarray<float> &sample) = 0;

  // Add noise to original samples
  virtual xt::xarray<float> add_noise(
      const xt::xarray<float> &original_samples, const xt::xarray<float> &noise,
      const xt::xarray<int> &timesteps) const = 0;

  // Set the begin index for img2img operations
  virtual void set_begin_index(int begin_index) = 0;

  // Set prediction type (epsilon, v_prediction, sample)
  virtual void set_prediction_type(const std::string &prediction_type) = 0;

  // nightmare (029): use an EXPONENTIAL sigma schedule instead of the default
  // or Karras one. A no-op on schedulers that have no sigma choice (LCM).
  virtual void set_exponential_sigmas(bool) {}

  // nightmare (058): the index into get_timesteps() of step k's first model
  // call. One call per step everywhere but DPM++ SDE, which runs two
  // (DPMSolverSDEScheduler), so its img2img start is not the step number.
  virtual int first_eval_of_step(int step) const { return step; }

  // Get the timesteps array
  virtual const xt::xarray<float> &get_timesteps() const = 0;

  // Get current step index
  virtual size_t get_step_index() const = 0;

  // Get current sigma value
  virtual float get_current_sigma() const = 0;

  // Get initial noise sigma (for scaling initial latents)
  virtual float get_init_noise_sigma() const = 0;
};
// nightmare (029): diffusers' _convert_to_exponential: exp(linspace(log
// sigma_max, log sigma_min, n)) over a DESCENDING sigma list, the same input
// the Karras converters take. 'Exponential' is what turbo / hyper SDXL
// checkpoints recommend.
#include <cmath>
#include <vector>
inline std::vector<float> exponential_sigmas_vec(const std::vector<float> &in_desc,
                                                int n) {
  std::vector<float> out(n);
  const double hi = std::log(double(in_desc.front()));
  const double lo = std::log(double(in_desc.back()));
  for (int i = 0; i < n; ++i) {
    double t = n == 1 ? 0.0 : double(i) / double(n - 1);
    out[i] = float(std::exp(hi + (lo - hi) * t));
  }
  return out;
}

// nightmare (060): diffusers' "trailing" timestep spacing, exactly:
//   np.arange(N, 0, -N / n).round() - 1
// e.g. 999, 749, 499, 249 at 4 steps (SDXL-Lightning, DMD2, Turbo). Before
// 060 Euler, Euler A and DPM++ SDE computed round(N - (i + 1) * N / n - 1),
// which is the same list shifted one place: 749, 499, 249, -1. That dropped
// the t = 999 step (initial sigma 4.08 instead of 14.61 at 4 steps) and sent
// timestep -1 to the UNet. Two numpy details are reproduced, because each
// moves one timestep by 1 at some step counts (16, 32, 48 in 1 to 50):
// np.arange fills start + i * delta with delta = (start + step) - start, and
// np.round rounds half to even. The product is kept in a volatile so the
// compiler cannot fuse the multiply-add into an FMA (clang's default
// -ffp-contract=on does that on arm64, and the rounding then differs).
inline double round_half_even(double v) {
  const double f = std::floor(v);
  const double d = v - f;
  if (d > 0.5) return f + 1.0;
  if (d < 0.5) return f;
  return std::fmod(f, 2.0) == 0.0 ? f : f + 1.0;
}

inline std::vector<float> trailing_timesteps(int num_train_timesteps, int n) {
  std::vector<float> out(n > 0 ? n : 0);
  const double start = double(num_train_timesteps);
  const double delta = (start - start / double(n)) - start;
  for (int i = 0; i < n; ++i) {
    volatile double step = double(i) * delta;
    out[i] = float(round_half_even(start + step) - 1.0);
  }
  return out;
}

#endif  // SCHEDULER_HPP
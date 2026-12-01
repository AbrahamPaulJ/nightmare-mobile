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
// nightmare (029): diffusers' _convert_to_exponential — exp(linspace(log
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

#endif  // SCHEDULER_HPP
// Host test: when an image's VAE pass is cut into tiles (VaeTileBudget.hpp).
//
//   bash backend/tests/run.sh
#include <cstdio>

#include "../src/VaeTileBudget.hpp"

int main() {
  int failures = 0;
  auto expect = [&](bool ok, const char *what) {
    if (!ok) {
      std::printf("FAIL %s\n", what);
      ++failures;
    }
  };
  const std::string npu = "diffusion=HTP0,te=HTP0,vae=HTP0", cpu_vae = "diffusion=HTP0,te=HTP0,vae=CPU",
                    all_cpu = "diffusion=CPU,te=CPU,vae=CPU", gpu = "diffusion=GPUOpenCL,te=CPU,vae=CPU";
  const long long gb8 = 7LL << 30, gb12 = 11LL << 30;
  const long mp1 = 1024L * 1024, small = 512L * 512, edit = 640L * 640;
  auto tiled = [](long px, size_t passes, long long ram, const std::string &b, bool heavy, bool tiny) {
    return px > vae_tiles::budget(passes, ram, b, heavy, tiny);
  };

  // The run of 2026-12-23: Anima's full decoder on the CPU of a 12 GB phone, 1024x1024.
  expect(tiled(mp1, 1, gb12, cpu_vae, true, false), "a full Anima decode on the CPU at 1024x1024 is tiled on 12 GB");
  expect(tiled(mp1, 1, gb12, all_cpu, true, false), "and with the whole model on the CPU");
  expect(tiled(mp1, 1, 0, cpu_vae, true, false), "and where the RAM is unknown");
  expect(!tiled(small, 1, gb12, cpu_vae, true, false), "512x512 stays whole");
  expect(tiled(edit, 2, gb12, cpu_vae, true, false), "an input picture too: 640x640 is tiled");

  // What must not change.
  expect(!tiled(mp1, 1, gb12, npu, true, false), "the same model on the NPU stays whole");
  expect(!tiled(mp1, 1, gb12, cpu_vae, true, true), "the tiny decoder stays whole");
  expect(!tiled(mp1, 1, gb12, cpu_vae, false, false), "another family's decode on the CPU stays whole");
  expect(!tiled(mp1, 1, gb12, gpu, false, false), "the GPU route stays whole");
  expect(!tiled(edit, 2, gb12, npu, true, false), "an input picture on the NPU keeps 640x640");
  expect(tiled(mp1, 2, gb12, npu, true, false), "and is tiled above it");
  expect(tiled(mp1, 1, gb8, npu, false, false), "under 10 GiB: tiled as before");

  expect(!vae_tiles::vae_on_cpu("diffusion=CPU,te=CPU,vae=HTP0") && !vae_tiles::vae_on_cpu(""), "only vae= counts");
  if (failures == 0) std::printf("vae_tile_budget_test: OK\n");
  return failures == 0 ? 0 : 1;
}

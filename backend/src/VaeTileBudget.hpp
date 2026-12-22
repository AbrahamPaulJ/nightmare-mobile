// How many pixels one VAE pass of an image may have before it is cut into tiles (PipelineDit::generate).
//
// A whole pass grows with the picture's area. The limits below were measured on the NPU, except the last one:
// ⚠⚠ Anima's full decoder (the Wan / Qwen Image VAE, causal 3D convolutions) on the CPU took 3,964 MB for 768x704
// and 1,922 MB for 512x512 (an 8 GB 8 Gen 1, 2026-10-23), which was read as a limit for small phones only. On a
// 12 GB phone 1024x1024 went in whole, and the phone was at 1.3 GB free after 107 s of decoding, the engine at 4.0 GB
// (S25 on the 8s Gen 3's route, 2026-12-23). ⇒ On the CPU that decoder is cut above 512x512 whatever the RAM.
// ⚠ Only that one: the app names it (NM_VAE_CPU_TILES=1, by family). The FLUX decoders' group norm takes its
// statistics from the tile, so tiles shift their colours (dit/180), and a tiny decoder needs no tiles.
#ifndef VAETILEBUDGET_HPP
#define VAETILEBUDGET_HPP

#include <algorithm>
#include <string>

namespace vae_tiles {

// 1536x1536 still decodes whole on the devices this runs on; 2048 does not.
constexpr long kAbove = 1536L * 1536L;
// ⚠ The multi-pass budget, just above 512x512: that size was reliable all day at 288 MB a pass, and
// 1024x1024 at 1536 MB a pass was not. A request that runs the VAE more than once uses this instead.
constexpr long kAboveMultiPass = 640L * 640L;
// ⚠ Below 10 GiB (an 8 GB phone reports ~7.5): tile above 512x512, the largest whole decode measured alive on one.
constexpr long long kLowRamBytes = 10LL << 30;
constexpr long kAboveSmall = 512L * 512L;

// Does this device spec ("diffusion=HTP0,te=HTP0,vae=CPU") put the VAE on the CPU?
inline bool vae_on_cpu(const std::string &backend) {
  return ("," + backend + ",").find(",vae=CPU,") != std::string::npos;
}

// `heavy_on_cpu`: the app says this model's decoder needs tiles on the CPU. `tiny`: a tiny decoder decodes instead.
// `ram_bytes` 0 = unknown.
inline long budget(size_t passes, long long ram_bytes, const std::string &backend, bool heavy_on_cpu, bool tiny) {
  const long px = passes > 1 ? kAboveMultiPass : kAbove;
  const bool low_ram = ram_bytes > 0 && ram_bytes < kLowRamBytes;
  const bool heavy = heavy_on_cpu && !tiny && vae_on_cpu(backend);
  return low_ram || heavy ? std::min(px, kAboveSmall) : px;
}

}  // namespace vae_tiles

#endif  // VAETILEBUDGET_HPP

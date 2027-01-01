// decode taew2_1.safetensors|taef2.safetensors LATENT.f32 OUT.png [OUT.f32] : a finished latent into a picture on the processor.
#include <chrono>

#include "picture.h"

int main(int argc, char** argv) {
  auto bad = [](const std::string& why) {
    fprintf(stderr, "STOPPED: %s\n", why.c_str());
    return 1;
  };
  if (argc < 4) return bad("decode DECODER.safetensors LATENT.f32 OUT.png [OUT.f32]");
  WeightsFile w;
  std::string why = w.Open(argv[1]);
  if (!why.empty()) return bad(why);
  FILE* f = fopen(argv[2], "rb");
  if (!f) return bad(std::string("cannot open ") + argv[2]);
  std::vector<float> z(32 * 256 * 256 + 1), rgb;
  z.resize(fread(z.data(), 4, z.size(), f));
  fclose(f);
  const double channels = SmallDecoder::Flux2(w) ? 32 : 16;  // at eight points a place
  const int side = static_cast<int>(std::lround(std::sqrt(z.size() / channels)));
  if (side < 8 || static_cast<size_t>(side) * side * static_cast<size_t>(channels) != z.size()) return bad("that is no square latent");
  const auto t = std::chrono::steady_clock::now();
  if (!(why = SmallDecoder().Decode(w, z, side, &rgb)).empty()) return bad(why);
  const double s = std::chrono::duration<double>(std::chrono::steady_clock::now() - t).count();
  if (!(why = WritePng(argv[3], rgb, 8 * side, 8 * side)).empty()) return bad(why);
  if (argc > 4) {
    f = fopen(argv[4], "wb");
    if (!f || fwrite(rgb.data(), 4, rgb.size(), f) != rgb.size() || fclose(f) != 0) return bad(std::string("cannot write ") + argv[4]);
  }
  printf("%d x %d in %.2f s on %u cores\n", 8 * side, 8 * side, s, std::thread::hardware_concurrency());
}

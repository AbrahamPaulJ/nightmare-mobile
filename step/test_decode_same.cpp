// What the decoders give for a saved shape latent (--dump-slat), as one number each, and the most memory held: for a build before and one after a change.
//   trellis-test-decode-same <models> <slat.bin> [backend]      PHONE=1: with the sizes of piece a phone uses (--progress)
#include "shape_decoder.h"
#include "trellis_model.h"
#include "trellis_args.h"
#include "run_report.h"
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>
static unsigned long long sum(const void* p, size_t n, unsigned long long h = 1469598103934665603ull) { for (size_t i = 0; i < n; ++i) h = (h ^ ((const unsigned char*)p)[i]) * 1099511628211ull; return h; }
static long most() { long kb = 0; char l[256]; if (FILE* f = fopen("/proc/self/status", "r")) { while (fgets(l, sizeof l, f)) if (!strncmp(l, "VmHWM:", 6)) sscanf(l + 6, "%ld", &kb); fclose(f); } return kb / 1024; }
int main(int argc, char** argv) {
    if (argc < 3) return 2;
    const int gpu = argc > 3 ? 0 : -1; if (argc > 3) { trellis::g_backend = argv[3]; trellis::g_fa_fast = 1; }
    trellis::g_report.on = getenv("PHONE") != nullptr;
    FILE* f = fopen(argv[2], "rb"); int n = 0, res = 0;
    if (!f || fread(&n, 4, 1, f) != 1 || fread(&res, 4, 1, f) != 1 || n <= 0) return 2;
    std::vector<std::array<int,3>> c(n); std::vector<float> z((size_t)32 * n);
    if (fread(c.data(), 12, n, f) != (size_t)n || fread(z.data(), 4, z.size(), f) != z.size()) return 2;
    fclose(f);
    const std::string M = argv[1]; long start = most();
    trellis::Model m = trellis::Model::load(M + "/shape_dec.gguf", gpu);
    auto up = trellis::shape_upsample(m, z, c);
    fprintf(stderr, "most %ld MB after upsample (start %ld)\n", most(), start);
    auto s = trellis::shape_decode(m, z, c, res); m.free();
    fprintf(stderr, "most %ld MB after shape\n", most());
    unsigned long long hs = 0; for (auto& v : s.subs) hs = hs * 31 + sum(v.data(), v.size());
    printf("SAME upsample %zu %016llx\nSAME coords %zu %016llx\nSAME masks %016llx\nSAME shape %zu %016llx\n", up.size(), sum(up.data(), up.size() * 12), s.coords.size(), sum(s.coords.data(), s.coords.size() * 12), hs, s.feats7.size(), sum(s.feats7.data(), s.feats7.size() * 4));
    std::vector<float>().swap(s.feats7); fflush(stdout);
    trellis::Model t = trellis::Model::load(M + "/tex_dec.gguf", gpu);
    auto p = trellis::tex_decode(t, z, c, s.subs); t.free();   // the shape latent stands in for a colour one: the sums are the same kind
    printf("SAME colour %zu %016llx\n", p.size(), sum(p.data(), p.size() * 4));
    fprintf(stderr, "most %ld MB after colour\n", most());
}

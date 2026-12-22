// wanconv: makes the Wan 2.2 TI2V 5B pack that wanrun reads from the diffusion GGUF, on the phone or a PC. MIT License.
// Copyright (c) 2026 Nightmare Mobile contributors. The int8 tile format and the ConvRot rule are HexAnima's
// (github.com/ayanoby/hexanima, MIT, Copyright (c) 2026 ayanoby: flux3/hexagon/mega/blk.c modes 90 and 92, h3/H256.npy).
//
//   wanconv DIT.gguf OUTDIR [--threads N] [--only glue|blk:N]     -> "progress <done> <total>", then "done"; or "error <text>"
//
// OUTDIR: glue.bin (mossconv's MGL1 container: embeddings, head, modulations, norm3) and blk00..blkNN.bin, each
//   [self attention][cross attention][feed-forward], every part zero padded to 4096 bytes. Attention: Q K V O as rotated int8,
//   q gain / sqrt(128), k gain (f32), biases q k v o (fp16, each value twice), 256 zero bytes. Feed-forward: W1 W2, b1 b2.
// Rows of Q and K (weights, biases, gains) are permuted inside each head, even channels first: the kernel's RoPE turns
// (d, d + 64), Wan's turns neighbours.
#define MOSSCONV_AS_HEADER
#include "mossconv.cpp"

static const int HEAD = 128;
struct Dims { int D, F, L, H, C, X; };   // width, ffn, blocks, heads, latent channels, text width

static void rot256(float* v) {   // v = v * Hn, Hn = kron(h4, h4, h4, h4) / 16, h4 = {1 1 1 -1; 1 1 -1 1; 1 -1 1 1; -1 1 1 1}
  for (int s = 1; s < 256; s *= 4)
    for (int i = 0; i < 256; i += 4 * s)
      for (int j = i; j < i + s; j++) {
        const float a = v[j], b = v[j + s], c = v[j + 2 * s], d = v[j + 3 * s];
        v[j] = a + b + c - d; v[j + s] = a + b - c + d; v[j + 2 * s] = a - b + c + d; v[j + 3 * s] = b + c + d - a;
      }
  for (int i = 0; i < 256; i++) v[i] *= 0.0625f;
}
static int perm(int r) { const int h = r / HEAD, i = r % HEAD; return h * HEAD + (i < HEAD / 2 ? 2 * i : 2 * (i - HEAD / 2) + 1); }

static void put_mat(Out& o, const Mat& m, bool permuted) {   // n-panels of 32 rows: 64 halfwords of scale, then K x 32 offset-binary int8
  if (m.K % 256 || m.N % 32) fail(fmt("a matrix of %lld x %lld cannot be packed", (long long)m.N, (long long)m.K));
  const int nb = (int)(m.N / 32), K = (int)m.K; const size_t P = 128 + (size_t)K * 32; const int group = g_threads * 4;
  std::vector<Bytes> out(group, Bytes(P)); std::vector<std::vector<float>> row(g_threads, std::vector<float>(K));
  for (int b0 = 0; b0 < nb; b0 += group) {
    const int n = std::min(group, nb - b0);
    par_for(n, [&](int g, int w) {
      uint8_t* p = out[g].data(); float* R = row[w].data();
      for (int c = 0; c < 32; c++) {
        const int r = (b0 + g) * 32 + c; m.rows(permuted ? perm(r) : r, 1, R);
        float mx = 1e-8f; for (int k = 0; k < K; k += 256) rot256(R + k);
        for (int k = 0; k < K; k++) mx = std::max(mx, std::fabs(R[k]));
        const uint16_t h = f2h(std::max(mx / 127.f, 6.2e-5f)); const float s = h2f(h);
        memcpy(p + c * 4, &h, 2); memcpy(p + c * 4 + 2, &h, 2);
        for (int k = 0; k < K; k++) { const float q = std::nearbyintf(R[k] / s); p[128 + (k / 2) * 64 + c * 2 + (k & 1)] = (uint8_t)((int)std::max(-127.f, std::min(127.f, q)) + 128); }
      }
    });
    for (int g = 0; g < n; g++) o.put(out[g].data(), P);
  }
}
static std::vector<float> vec(const GG& g, const std::string& n, int want) {
  std::vector<float> v = gfloats(g, n); if ((int)v.size() != want) fail(n + fmt(": %zu values, expected %d", v.size(), want)); return v;
}
static void put_bias(Out& o, const std::vector<float>& b, bool permuted) {
  for (size_t i = 0; i < b.size(); i++) { const uint16_t h = f2h(b[permuted ? perm((int)i) : i]), t[2] = {h, h}; o.put(t, 4); }
}
static void pad4k(Out& o) { o.zeros((4096 - o.n % 4096) % 4096); }

static void write_attn(Out& o, const GG& g, const std::string& p, int D) {
  for (const char* m : {"q", "k", "v", "o"}) { TMat t(g, p + m + ".weight"); if (t.N != D || t.K != D) fail(p + m + ": unexpected shape"); put_mat(o, t, *m == 'q' || *m == 'k'); }
  std::vector<float> q = vec(g, p + "norm_q.weight", D), k = vec(g, p + "norm_k.weight", D), a(D), b(D);
  for (int i = 0; i < D; i++) { a[i] = (float)(q[perm(i)] / std::sqrt((double)HEAD)); b[i] = k[perm(i)]; }
  o.put(a.data(), D * 4); o.put(b.data(), D * 4);
  for (const char* m : {"q", "k", "v", "o"}) put_bias(o, vec(g, p + m + ".bias", D), *m == 'q' || *m == 'k');
  o.zeros(256); pad4k(o);
}
static void write_blk(const GG& g, const Dims& d, int i, const std::string& path) {
  const std::string p = fmt("blocks.%d.", i); Out o(path);
  write_attn(o, g, p + "self_attn.", d.D); write_attn(o, g, p + "cross_attn.", d.D);
  { TMat t(g, p + "ffn.0.weight"); put_mat(o, t, false); } { TMat t(g, p + "ffn.2.weight"); put_mat(o, t, false); }
  put_bias(o, vec(g, p + "ffn.0.bias", d.F), false); put_bias(o, vec(g, p + "ffn.2.bias", d.D), false); pad4k(o); o.close();
}
static void write_wan_glue(const GG& g, const Dims& d, const std::string& path) {
  struct T { std::string name; int dt; std::vector<float> v; }; std::vector<T> ts;
  auto add = [&](const char* n, int dt, const std::string& src) { ts.push_back({n, dt, gfloats(g, src)}); };
  ts.push_back({"dims", 0, {(float)d.D, (float)d.F, (float)d.L, (float)d.H, (float)d.C, (float)d.X}});
  const char* lin[][2] = {{"patch", "patch_embedding"}, {"text0", "text_embedding.0"}, {"text2", "text_embedding.2"}, {"time0", "time_embedding.0"},
                          {"time2", "time_embedding.2"}, {"tproj", "time_projection.1"}, {"head", "head.head"}};
  for (auto& l : lin) { add((std::string(l[0]) + ".w").c_str(), 1, std::string(l[1]) + ".weight"); add((std::string(l[0]) + ".b").c_str(), 0, std::string(l[1]) + ".bias"); }
  add("head.mod", 0, "head.modulation");
  T mod{"mod", 0, {}}, nw{"n3w", 0, {}}, nb{"n3b", 0, {}};
  for (int i = 0; i < d.L; i++) { const std::string p = fmt("blocks.%d.", i);
    auto app = [&](T& t, const std::string& n, int want) { auto v = vec(g, p + n, want); t.v.insert(t.v.end(), v.begin(), v.end()); };
    app(mod, "modulation", 6 * d.D); app(nw, "norm3.weight", d.D); app(nb, "norm3.bias", d.D); }
  ts.push_back(mod); ts.push_back(nw); ts.push_back(nb);
  Out o(path); int32_t n = (int32_t)ts.size(); o.put("MGL1", 4); o.put(&n, 4); uint64_t off = (8 + ts.size() * 76 + 127) / 128 * 128; std::vector<uint64_t> offs;
  for (auto& t : ts) {
    uint8_t e[76] = {0}; memcpy(e, t.name.data(), t.name.size()); int32_t v[5] = {t.dt, 1, (int32_t)t.v.size(), 1, 1}; memcpy(e + 40, v, 20);
    const uint64_t b = t.v.size() * (t.dt ? 2 : 4); int64_t ob[2] = {(int64_t)off, (int64_t)b}; memcpy(e + 60, ob, 16); o.put(e, 76); offs.push_back(off); off = (off + b + 127) / 128 * 128;
  }
  for (size_t i = 0; i < ts.size(); i++) {
    o.zeros(offs[i] - o.n); const auto& v = ts[i].v;
    if (!ts[i].dt) o.put(v.data(), v.size() * 4); else { std::vector<uint16_t> h(v.size()); for (size_t k = 0; k < v.size(); k++) h[k] = f2h(v[k]); o.put(h.data(), h.size() * 2); }
  }
  o.close();
}
int main(int argc, char** argv) {
  setvbuf(stdout, nullptr, _IOLBF, 0);
  if (argc < 3) { fprintf(stderr, "usage: wanconv DIT.gguf OUTDIR [--threads N] [--only glue|blk:N]\n"); return 2; }
  try {
    g_threads = (int)std::max(1u, std::min(8u, std::thread::hardware_concurrency())); std::string only, out = argv[2];
    for (int a = 3; a + 1 < argc; a += 2) { const std::string s = argv[a]; if (s == "--threads") g_threads = std::max(1, atoi(argv[a + 1])); else if (s == "--only") only = argv[a + 1]; else fail("unknown argument " + s); }
    GG g; g.open(argv[1]); Dims d;
    d.D = (int)g.get("patch_embedding.bias").K(); d.F = (int)g.get("blocks.0.ffn.0.bias").K(); d.H = d.D / HEAD; d.X = (int)g.get("text_embedding.0.weight").K();
    d.C = (int)(g.get("head.head.bias").K() / 4); d.L = 0; while (g.has(fmt("blocks.%d.modulation", d.L))) d.L++;
    if (d.D % 256 || d.F % 256 || !d.L) fail(fmt("not a Wan model this can pack (width %d, ffn %d, %d blocks)", d.D, d.F, d.L));
    if (gfloats(g, "patch_embedding.weight").size() != (size_t)d.D * d.C * 4) fail("only text to video (48 latent channels in) is supported");
    mkdirs(out); int done = 0; const int total = only.empty() ? d.L + 1 : 1; printf("progress 0 %d\n", total);
    if (only.empty() || only == "glue") { write_wan_glue(g, d, out + "/glue.bin"); printf("progress %d %d\n", ++done, total); }
    for (int i = 0; i < d.L; i++) if (only.empty() || only == fmt("blk:%d", i)) { write_blk(g, d, i, out + fmt("/blk%02d.bin", i)); printf("progress %d %d\n", ++done, total); }
    printf("done\n"); return 0;
  } catch (const Fail& f) { printf("error %s\n", f.msg.c_str()); return 1; } catch (const std::bad_alloc&) { printf("error out of memory\n"); return 1; }
}

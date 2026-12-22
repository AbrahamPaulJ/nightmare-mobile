// wanrun: one denoising step of Wan 2.2 TI2V 5B at a time on HexAnima's flux3 kernels (Hexagon v69 and up). MIT License.
// Copyright (c) 2026 Nightmare Mobile contributors. The FastRPC buffers, file streaming and tile helpers are HexAnima's
// flux3/runner/base.inc (github.com/ayanoby/hexanima, MIT, Copyright (c) 2026 ayanoby), used from its clone at build time.
//
// The caller keeps the text encoder, the sampler and the decoder. stdin:
//   load PACK                      wanconv's OUTDIR                              -> "loaded <s>"
//   ctx FILE ROWS                  text features, f32 [ROWS][text width]         -> "ctx <ms>"
//   step W H T TIMESTEP IN OUT     latent f32 [C][T][H][W], TIMESTEP 0 .. 1000   -> "done <ms>" (OUT: the model's output, same shape)
//   step W H T TIMESTEP IN OUT FIRST   image to video: the first latent frame (the start image) has the timestep FIRST
//   quit
// First line out: "ready". A failure: "error <what>". WAN_KEEP=N keeps the first N blocks' pages cached between steps.
// NM_WAN_BLOCKS=N runs only the first N blocks (dit/230 limits the engine the same way, for a check block by block).
#include "base.inc"

static int D, F, L, H, C, X; static const int HD = 128, MAXROWS = 6016;   // above it one mapped buffer no longer holds the activations
static std::vector<std::string> g_blk; static std::vector<f32> g_ctx; static int g_ctxn = 0; static size_t ATTN;

static void rows_h16(const f32* rows, int nrows, int cols, uint16_t* dst, int ns) {   // fp16 tiles [slab][cols/32][r/2][c][r&1]
  const int ncb = cols / 32;
  par_for(ns, [&](int s) { for (int cb = 0; cb < ncb; cb++) { uint16_t* t = dst + ((size_t)s * ncb + cb) * 1024;
    for (int r = 0; r < 32; r++) { const int row = s * 32 + r; for (int c = 0; c < 32; c++) { __fp16 h = row < nrows ? (__fp16)rows[(size_t)row * cols + cb * 32 + c] : (__fp16)0.f; memcpy(&t[(r >> 1) * 64 + c * 2 + (r & 1)], &h, 2); } } } });
}
static void hn_tiles(uint16_t* out) {   // the 256-point rotation as fp16 weight tiles (as ltx/runner/gemma.inc gm_hn lays them out)
  static const int h4[4][4] = {{1, 1, 1, -1}, {1, 1, -1, 1}, {1, -1, 1, 1}, {-1, 1, 1, 1}};
  for (int r = 0; r < 256; r++) for (int c = 0; c < 256; c++) {
    int s = 1; for (int k = 0; k < 8; k += 2) s *= h4[(r >> k) & 3][(c >> k) & 3];
    const __fp16 v = (__fp16)(s * 0.0625f); memcpy(&out[((((size_t)(c / 32) * 8 + r / 32) * 16 + (r % 32) / 2) * 32 + c % 32) * 2 + (r & 1)], &v, 2); }
}
static void linear(const char* n, const f32* x, int rows, int in, int out, std::vector<f32>& y) {
  const std::string s = n; y.resize((size_t)rows * out); gemm_f16(g_glue.h((s + ".w").c_str()), x, y.data(), rows, out, in);
  const f32* b = g_glue.f((s + ".b").c_str()); par_for(rows, [&](int t) { for (int i = 0; i < out; i++) y[(size_t)t * out + i] += b[i]; });
}
static bool write_file(const std::string& p, const void* d, size_t n) { FILE* f = fopen(p.c_str(), "wb"); if (!f) return false; const bool ok = fwrite(d, 1, n, f) == n; return fclose(f) == 0 && ok; }
static bool read_file(const std::string& p, std::vector<f32>& v, size_t n) { v.resize(n); FILE* f = fopen(p.c_str(), "rb"); if (!f) return false; const bool ok = fread(v.data(), 4, n, f) == n && fgetc(f) == EOF; fclose(f); return ok; }

static bool load(const std::string& dir) {
  g_blk.clear(); g_ctxn = 0; if (!g_glue.load(dir + "/glue.bin")) return false;
  const f32* d = g_glue.f("dims"); D = (int)d[0]; F = (int)d[1]; L = (int)d[2]; H = (int)d[3]; C = (int)d[4]; X = (int)d[5];
  const size_t nd = (size_t)D * (128 + (size_t)D * 32) / 32; ATTN = up4k(4 * nd + (size_t)D * 8 + (size_t)D * 16 + 256);
  const size_t ff = up4k((size_t)F * (4 + D) + (size_t)D * (4 + F) + (size_t)(F + D) * 4), want = 2 * ATTN + ff;
  for (int i = 0; i < L; i++) { char p[32]; snprintf(p, sizeof p, "/blk%02d.bin", i); struct stat st; if (stat((dir + p).c_str(), &st) || (size_t)st.st_size != want) { fprintf(stderr, "%s%s: %lld bytes, expected %zu\n", dir.c_str(), p, (long long)st.st_size, want); return false; } g_blk.push_back(dir + p); }
  for (Buf& b : g_te) { if (b.p) { unmap_buf(b); rpcmem_free(b.p); } else g_all.push_back(&b); b = make_buf(want); if (!b.p) return false; }
  return true;
}
static bool set_ctx(const std::string& f, int rows) {   // the text embedding: once per prompt, not once per step
  std::vector<f32> in, h; if (rows < 1 || rows > 1024 || !read_file(f, in, (size_t)rows * X)) return false;
  linear("text0", in.data(), rows, X, D, h); par_for(rows, [&](int t) { for (int i = 0; i < D; i++) { f32& v = h[(size_t)t * D + i]; v = 0.5f * v * (1.f + tanhf(0.7978845608f * (v + 0.044715f * v * v * v))); } });
  linear("text2", h.data(), rows, D, D, g_ctx); g_ctxn = rows; return true;
}
static void rope(f32* cs, f32* sn, int T, int hh, int ww, int ns) {   // [slab][head][HD/64][row][32]: 44 / 42 / 42 of 128 for time, height, width, theta 10000
  const int dim[3] = {44, 42, 42}, half = HD / 2; memset(cs, 0, (size_t)ns * H * half * 128); memset(sn, 0, (size_t)ns * H * half * 128);
  par_for(ns, [&](int s) { for (int r = 0; r < 32; r++) { const int t = s * 32 + r; if (t >= T * hh * ww) break; const int pos[3] = {t / (hh * ww), t / ww % hh, t % ww}; int k = 0;
    for (int a = 0; a < 3; a++) for (int i = 0; i < dim[a]; i += 2, k++) { const double w = pos[a] * pow(10000.0, -(double)i / dim[a]); const f32 c = (f32)cos(w), z = (f32)sin(w);
      for (int h = 0; h < H; h++) { const size_t at = (((size_t)s * H + h) * (half / 32) + k / 32) * 1024 + r * 32 + k % 32; cs[at] = c; sn[at] = z; } } } });
}
static bool step(int W2, int H2, int T, double ts, const std::string& inf, const std::string& outf, double first) {   // first < 0: one timestep for all
  const int ww = W2 / 2, hh = H2 / 2, nt = T * hh * ww, ns = (nt + 31) / 32, nr = ns * 32, cs = (g_ctxn + 31) / 32, K = std::max(nr, cs * 32), PC = C * 4, sp = first >= 0 && T > 1 ? hh * ww : 0; if (first >= 0 && T == 1) ts = first;
  if (!g_ctxn || (W2 | H2) & 1 || nt < 1) { fprintf(stderr, "no context, or an odd latent size\n"); return false; }
  if (nr > MAXROWS) { fprintf(stderr, "%d tokens: the limit is %d\n", nt, MAXROWS); return false; }
  std::vector<f32> z; if (!read_file(inf, z, (size_t)C * T * H2 * W2)) { fprintf(stderr, "cannot read %s\n", inf.c_str()); return false; }
  auto at = [&](int c, int f, int y, int x) { return (((size_t)c * T + f) * H2 + y) * W2 + x; };
  static Buf blob; static Layout lay; static size_t oCtx, oKin; static int key[4] = {0, 0, 0, 0};
  if (key[0] != T || key[1] != hh || key[2] != ww || key[3] != cs || !blob.p) {
    if (blob.p) { unmap_buf(blob); rpcmem_free(blob.p); blob = Buf(); }
    memset(&lay, 0, sizeof lay); size_t off = 0; const size_t tbl = (size_t)ns * H * (HD / 64) * 4096;
    auto add = [&](size_t b) { const size_t o = off; off += up4k(b); return o; }; auto ent = [&](int id, size_t b) { lay.meta[id] = (int)add(b); };
    ent(M_X, (size_t)nr * D * 4); ent(M_COS, tbl); ent(M_SIN, tbl); ent(M_HN, 131072); ent(M_H, (size_t)nr * D * 2); ent(M_HR, (size_t)nr * F * 2);
    ent(M_Q, (size_t)K * D * 2); ent(M_K, (size_t)K * D * 2); ent(M_V, (size_t)K * D * 2); ent(M_O, (size_t)K * D * 2); ent(M_T, (size_t)nr * D * 2); ent(M_MID, (size_t)nr * F * 2); ent(M_LQ, (size_t)nr * 128);
    for (int id : {M_ROWS, M_CS, M_LO, M_LU, M_LD}) ent(id, 4096);
    oCtx = add((size_t)cs * 32 * D * 2); oKin = add((size_t)K * D * 2);
    blob = make_buf(off, true); if (!blob.p) { fprintf(stderr, "cannot allocate %.0f MB\n", off / 1048576.0); return false; }
    memset(blob.p, 0, off); rope((f32*)(blob.p + lay.meta[M_COS]), (f32*)(blob.p + lay.meta[M_SIN]), T, hh, ww, ns); hn_tiles((uint16_t*)(blob.p + lay.meta[M_HN]));
    key[0] = T; key[1] = hh; key[2] = ww; key[3] = cs;
  }
  // embeddings
  std::vector<f32> px((size_t)nt * PC), x, e[2], e0[2];   // set 0: the rows below sp (all of them without a start image); set 1: the others
  par_for(nt, [&](int t) { const int f = t / (hh * ww), y = t / ww % hh, w = t % ww; for (int c = 0; c < C; c++) for (int p = 0; p < 4; p++) px[(size_t)t * PC + c * 4 + p] = z[at(c, f, 2 * y + p / 2, 2 * w + p % 2)]; });
  linear("patch", px.data(), nt, PC, D, x);
  auto silu = [](std::vector<f32>& v) { for (f32& a : v) a = a / (1.f + expf(-a)); };
  const int sets = sp ? 2 : 1;
  for (int k = 0; k < sets; k++) { std::vector<f32> emb(256), sil; for (int i = 0; i < 128; i++) { const double a = (sp && !k ? first : ts) * pow(10000.0, -i / 128.0); emb[i] = (f32)cos(a); emb[128 + i] = (f32)sin(a); }
    linear("time0", emb.data(), 1, 256, D, sil); silu(sil); linear("time2", sil.data(), 1, D, D, e[k]); sil = e[k]; silu(sil); linear("tproj", sil.data(), 1, D, 6 * D, e0[k]); }
  rows_to_x32(x.data(), nt, D, (f32*)(blob.p + lay.meta[M_X]), ns); rows_h16(g_ctx.data(), g_ctxn, D, (uint16_t*)(blob.p + oCtx), cs); sync_clean(blob);
  // blocks
  static const int keep = getenv("WAN_KEEP") ? atoi(getenv("WAN_KEEP")) : 0; const std::vector<f32> ones(D, 1.f); const f32 *mod = g_glue.f("mod"), *n3w = g_glue.f("n3w"), *n3b = g_glue.f("n3b");
  static const int nb = getenv("NM_WAN_BLOCKS") ? std::max(0, std::min(L, atoi(getenv("NM_WAN_BLOCKS")))) : L; const std::vector<std::string> files(g_blk.begin(), g_blk.begin() + nb);
  g_waitio = 0; const double tb = now();
  const bool ok = stream_files(files, g_te, [&](int b, Buf& w) {
    int m[M_NMETA]; std::vector<f32> v((size_t)12 * D), mn(4 * D), gt(2 * D); for (int k = 0; k < sets; k++) for (int i = 0; i < 6 * D; i++) v[(size_t)k * 6 * D + i] = mod[(size_t)b * 6 * D + i] + e0[k][i];
    auto base = [&](int mode) { memcpy(m, lay.meta, sizeof m); m[M_MODE] = mode; m[M_NW] = 3; m[M_NCB] = D / 32; m[M_NTOK] = nr; m[M_NVALID] = nr; m[M_A0] = lay.meta[M_H]; };
    auto norm = [&](const f32* scale, const f32* shift, float one, bool head, int n = 1) { base(91); m[M_OPT] = 1; m[M_FIRST] = head; m[M_SPLIT] = n > 1 ? sp : 0;
      for (int k = 0; k < n; k++) for (int i = 0; i < D; i++) { mn[(size_t)2 * k * D + i] = one + scale[(size_t)k * 6 * D + i]; mn[(size_t)(2 * k + 1) * D + i] = shift[(size_t)k * 6 * D + i]; } return call(lay, m, w, 0, blob, mn.data(), 2 * n * D) == 0; };
    auto gate = [&](int i) { for (int k = 0; k < sets; k++) memcpy(&gt[(size_t)k * D], &v[(size_t)(k * 6 + i) * D], (size_t)D * 4); return gt.data(); };
    auto attn = [&](bool self, const f32* g, int n) { base(90); m[M_SPLIT] = n > 1 ? sp : 0; m[M_A1] = self ? lay.meta[M_H] : (int)oCtx; if (!self) m[M_NVALID] = cs * 32; m[M_KVALID] = self ? nt : g_ctxn; m[M_HEADS] = H; m[M_A2] = m[M_A3] = D / 32; m[M_A4] = self ? 3 : 0;
      m[M_A5] = lay.meta[M_COS]; m[M_A6] = lay.meta[M_SIN]; m[M_A7] = (int)oKin; return call(lay, m, w, self ? 0 : ATTN, blob, g, n * D) == 0; };
    const f32* q = v.data(); const size_t o3 = (size_t)b * D;
    if (!norm(q + D, q, 1.f, b == 0, sets) || !attn(true, gate(2), sets) || !norm(n3w + o3, n3b + o3, 0.f, false) || !attn(false, ones.data(), 1) || !norm(q + 4 * D, q + 3 * D, 1.f, false, sets)) return false;
    base(92); m[M_A1] = F / 32; m[M_OPT] = 2; m[M_REL] = b == nb - 1; m[M_SPLIT] = sp; return call(lay, m, w, 2 * ATTN, blob, gate(5), sets * D) == 0; }, keep);
  const double te = now(); if (!ok) return false; sync_inval(blob); x32_to_rows((const f32*)(blob.p + lay.meta[M_X]), nt, D, x.data());
  // head
  const f32* hm = g_glue.f("head.mod");
  par_for(nt, [&](int t) { f32* r = &x[(size_t)t * D]; const f32* ek = e[sp && t >= sp ? 1 : 0].data(); double mu = 0, ss = 0; for (int i = 0; i < D; i++) mu += r[i]; mu /= D; for (int i = 0; i < D; i++) { const double a = r[i] - mu; ss += a * a; }
    const f32 rs = 1.f / sqrtf((f32)(ss / D) + 1e-6f); for (int i = 0; i < D; i++) r[i] = (f32)(r[i] - mu) * rs * (1.f + hm[D + i] + ek[i]) + hm[i] + ek[i]; });
  linear("head", x.data(), nt, D, PC, px); double bad = 0;
  for (int t = 0; t < nt; t++) { const int f = t / (hh * ww), y = t / ww % hh, w = t % ww; for (int p = 0; p < 4; p++) for (int c = 0; c < C; c++) { const f32 a = px[(size_t)t * PC + p * C + c]; bad += !std::isfinite(a); z[at(c, f, 2 * y + p / 2, 2 * w + p % 2)] = a; } }
  fprintf(stderr, "step t=%.1f %dx%dx%d %d tokens: blocks %.0f ms (waited %.0f ms for storage), head %.0f ms\n", ts, W2, H2, T, nt, (te - tb) * 1e3, g_waitio * 1e3, (now() - te) * 1e3);
  if (bad) { fprintf(stderr, "%.0f values are not finite\n", bad); return false; }
  return write_file(outf, z.data(), z.size() * 4);
}
int main() {
  setvbuf(stdout, nullptr, _IOLBF, 0); rpcmem_init();
  struct remote_rpc_control_unsigned_module ud = {CDSP_DOMAIN_ID, 1}; remote_session_control(DSPRPC_CONTROL_UNSIGNED_MODULE, &ud, sizeof ud);
  if (const int r = mega_open(mega_URI CDSP_DOMAIN, &g_h)) { printf("error the NPU did not open (0x%x)\n", r); return 1; }
  printf("ready\n"); std::string line;
  while (std::getline(std::cin, line)) {
    std::istringstream ss(line); std::string cmd, a, b; ss >> cmd; const double t0 = now();
    if (cmd == "quit") break;
    if (cmd == "load") { ss >> a; if (load(a)) printf("loaded %.1f\n", now() - t0); else printf("error load %s\n", a.c_str()); }
    else if (cmd == "ctx") { int n = 0; ss >> a >> n; if (L && set_ctx(a, n)) printf("ctx %.0f\n", (now() - t0) * 1e3); else printf("error ctx\n"); }
    else if (cmd == "step") { int w = 0, h = 0, t = 0; double ts = 0, first = -1; ss >> w >> h >> t >> ts >> a >> b; const bool ok = !!ss; if (!(ss >> first)) first = -1; if (L && ok && step(w, h, t, ts, a, b, first)) printf("done %.0f\n", (now() - t0) * 1e3); else printf("error step\n"); }
    else if (!cmd.empty()) printf("error unknown command\n");
  }
  mega_close(g_h); return 0;
}

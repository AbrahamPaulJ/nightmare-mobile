// wanvae: Wan 2.2's tiny decoder (TAEHV taew2_2) on a Hexagon NPU through ONE fixed-size QNN context, any clip size. MIT License.
// Copyright (c) 2026 Nightmare Mobile contributors. The QNN set-up and the burst power profile follow HexAnima's chainrun/vaerun.cpp
// (github.com/ayanoby/hexanima, MIT, Copyright (c) 2026 ayanoby).
//
// The context (export_vae_wan.py) decodes one latent frame of S x S and its 9 states: in z, s0..s8; out img (4 pictures), n0..n8. A frame larger
// than S is cut into tiles that overlap by OV latents, each with its own states; a smaller one has its last row and column repeated out to S and is cropped. One latent frame
// is held at a time, so memory does not grow with the clip.
//   usage: wanvae BACKEND.so SYSTEM.so CONTEXT.bin          first line out: "ready S"
//   decode W H T IN OUT   IN: latent f32 [48][T][H][W]; OUT: u8 [4T-3][3][16H][16W], round(255 v)   -> "done <ms> in <tiles> tiles"
//   quit
// A failure: "error <what>". A NaN or an infinity in any picture or state is a failure.
#include <dlfcn.h>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <iostream>
#include <map>
#include <sstream>
#include <string>
#include <vector>

#include "HTP/QnnHtpDevice.h"
#include "HTP/QnnHtpPerfInfrastructure.h"
#include "QnnInterface.h"
#include "System/QnnSystemInterface.h"

#if defined(__aarch64__)
typedef __fp16 f16;
#else
typedef _Float16 f16;
#endif
static const int CH = 48, UP = 16, NST = 9, OV = 8, MARGIN = 3;   // latent channels, pixels a latent, states, tile overlap, the overlap's unused rim
static QNN_INTERFACE_VER_TYPE qi; static QNN_SYSTEM_INTERFACE_VER_TYPE qsi;
static Qnn_GraphHandle_t graph; static std::vector<Qnn_Tensor_t> tin, tout; static int S = 0, at_z = -1, at_img = -1, at_s[NST], at_n[NST];
typedef std::vector<f16> Half;

static bool check(Qnn_ErrorHandle_t e, const char* what) { if (e == QNN_SUCCESS) return true; fprintf(stderr, "ERROR %s: 0x%lx\n", what, (unsigned long)e); return false; }
static double now_ms() { return std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now().time_since_epoch()).count(); }
template <class T> static bool read_file(const std::string& p, std::vector<T>& v) {
  FILE* f = fopen(p.c_str(), "rb"); if (!f) return false; fseek(f, 0, SEEK_END); const long n = ftell(f); fseek(f, 0, SEEK_SET);
  v.resize(n > 0 ? n / sizeof(T) : 0); const bool ok = n > 0 && fread(v.data(), sizeof(T), v.size(), f) == v.size(); fclose(f); return ok;
}
#define FIELD(t, f) ((t).version == QNN_TENSOR_VERSION_1 ? (t).v1.f : (t).v2.f)
static size_t elems(const Qnn_Tensor_t& t) { size_t n = 1; for (uint32_t i = 0; i < FIELD(t, rank); i++) n *= FIELD(t, dimensions)[i]; return n; }
static void bind(Qnn_Tensor_t& t, Half& b) {
  Qnn_ClientBuffer_t c; c.data = b.data(); c.dataSize = (uint32_t)(b.size() * 2);
  if (t.version == QNN_TENSOR_VERSION_1) { t.v1.memType = QNN_TENSORMEMTYPE_RAW; t.v1.clientBuf = c; } else { t.v2.memType = QNN_TENSORMEMTYPE_RAW; t.v2.clientBuf = c; }
}

static void burst() {   // what qnn-net-run --perf_profile burst does
  QnnDevice_Infrastructure_t infra = nullptr; if (!qi.deviceGetInfrastructure || qi.deviceGetInfrastructure(&infra) != QNN_SUCCESS || !infra) return;
  auto* hi = (QnnHtpDevice_Infrastructure_t*)infra; uint32_t pid = 0; if (hi->infraType != QNN_HTP_DEVICE_INFRASTRUCTURE_TYPE_PERF || hi->perfInfra.createPowerConfigId(0, 0, &pid) != QNN_SUCCESS) return;
  QnnHtpPerfInfrastructure_PowerConfig_t dc = QNN_HTP_PERF_INFRASTRUCTURE_POWER_CONFIG_INIT, rc = dc; dc.option = QNN_HTP_PERF_INFRASTRUCTURE_POWER_CONFIGOPTION_DCVS_V3;
  auto& d = dc.dcvsV3Config; d.contextId = pid; d.setDcvsEnable = 1; d.dcvsEnable = 0; d.powerMode = QNN_HTP_PERF_INFRASTRUCTURE_POWERMODE_PERFORMANCE_MODE;
  d.setSleepLatency = 1; d.sleepLatency = 40; d.setSleepDisable = 1; d.sleepDisable = 1;
  d.setBusParams = 1; d.busVoltageCornerMin = d.busVoltageCornerTarget = d.busVoltageCornerMax = DCVS_VOLTAGE_VCORNER_MAX_VOLTAGE_CORNER;
  d.setCoreParams = 1; d.coreVoltageCornerMin = d.coreVoltageCornerTarget = d.coreVoltageCornerMax = DCVS_VOLTAGE_VCORNER_MAX_VOLTAGE_CORNER;
  rc.option = QNN_HTP_PERF_INFRASTRUCTURE_POWER_CONFIGOPTION_RPC_CONTROL_LATENCY; rc.rpcControlLatencyConfig = 100;
  const QnnHtpPerfInfrastructure_PowerConfig_t* cfgs[] = {&dc, &rc, nullptr}; hi->perfInfra.setPowerConfig(pid, cfgs);
}

static bool load(const char* backend_so, const char* system_so, const char* path) {
  void *hb = dlopen(backend_so, RTLD_NOW | RTLD_LOCAL), *hs = hb ? dlopen(system_so, RTLD_NOW | RTLD_LOCAL) : nullptr; if (!hb || !hs) { fprintf(stderr, "dlopen: %s\n", dlerror()); return false; }
  typedef Qnn_ErrorHandle_t (*GetB)(const QnnInterface_t***, uint32_t*); typedef Qnn_ErrorHandle_t (*GetS)(const QnnSystemInterface_t***, uint32_t*);
  auto gb = (GetB)dlsym(hb, "QnnInterface_getProviders"); auto gs = (GetS)dlsym(hs, "QnnSystemInterface_getProviders");
  const QnnInterface_t** pb = nullptr; const QnnSystemInterface_t** ps = nullptr; uint32_t n = 0;
  if (!gb || !gs || !check(gb(&pb, &n), "getProviders") || !n || !check(gs(&ps, &n), "getSystemProviders") || !n) return false;
  qi = pb[0]->QNN_INTERFACE_VER_NAME; qsi = ps[0]->QNN_SYSTEM_INTERFACE_VER_NAME;
  Qnn_BackendHandle_t backend = nullptr; Qnn_DeviceHandle_t device = nullptr;
  if (!check(qi.backendCreate(nullptr, nullptr, &backend), "backendCreate") || !check(qi.deviceCreate(nullptr, nullptr, &device), "deviceCreate")) return false;
  burst();
  static std::vector<uint8_t> bin;   // the tensors' names and shapes point into it
  if (!read_file(path, bin)) { fprintf(stderr, "cannot read %s\n", path); return false; }
  QnnSystemContext_Handle_t sh = nullptr; const QnnSystemContext_BinaryInfo_t* bi = nullptr; Qnn_ContextBinarySize_t bs = 0;
  if (!check(qsi.systemContextCreate(&sh), "systemContextCreate") || !check(qsi.systemContextGetBinaryInfo(sh, bin.data(), bin.size(), &bi, &bs), "getBinaryInfo")) return false;
  const QnnSystemContext_GraphInfo_t* g = bi->version == QNN_SYSTEM_CONTEXT_BINARY_INFO_VERSION_1 ? bi->contextBinaryInfoV1.graphs : bi->version == QNN_SYSTEM_CONTEXT_BINARY_INFO_VERSION_2 ? bi->contextBinaryInfoV2.graphs : bi->contextBinaryInfoV3.graphs;
  const char* name; uint32_t ni, no; Qnn_Tensor_t *gi, *go;
#define TAKE(v) { name = v.graphName; ni = v.numGraphInputs; gi = v.graphInputs; no = v.numGraphOutputs; go = v.graphOutputs; }
  if (g->version == QNN_SYSTEM_CONTEXT_GRAPH_INFO_VERSION_1) TAKE(g->graphInfoV1) else if (g->version == QNN_SYSTEM_CONTEXT_GRAPH_INFO_VERSION_2) TAKE(g->graphInfoV2) else TAKE(g->graphInfoV3)
  tin.assign(gi, gi + ni); tout.assign(go, go + no); std::fill(at_s, at_s + NST, -1); std::fill(at_n, at_n + NST, -1);
  for (int i = 0; i < (int)ni; i++) { const std::string s = FIELD(tin[i], name); if (s == "z") at_z = i; else if (s.size() == 2 && s[0] == 's' && s[1] >= '0' && s[1] < '0' + NST) at_s[s[1] - '0'] = i; }
  for (int i = 0; i < (int)no; i++) { const std::string s = FIELD(tout[i], name); if (s == "img") at_img = i; else if (s.size() == 2 && s[0] == 'n' && s[1] >= '0' && s[1] < '0' + NST) at_n[s[1] - '0'] = i; }
  bool ok = ni == NST + 1 && no == NST + 1 && at_z >= 0 && at_img >= 0; for (int i = 0; ok && i < NST; i++) ok = at_s[i] >= 0 && at_n[i] >= 0 && elems(tin[at_s[i]]) == elems(tout[at_n[i]]);
  for (auto& t : tin) ok = ok && FIELD(t, dataType) == QNN_DATATYPE_FLOAT_16; for (auto& t : tout) ok = ok && FIELD(t, dataType) == QNN_DATATYPE_FLOAT_16;
  if (ok) { const uint32_t* d = FIELD(tin[at_z], dimensions); S = (int)d[2]; ok = FIELD(tin[at_z], rank) == 4 && (int)d[1] == CH && d[2] == d[3] && S > OV && elems(tout[at_img]) == (size_t)12 * S * S * UP * UP; }
  if (!ok) { fprintf(stderr, "%s is not a square Wan decoder with %d states\n", path, NST); return false; }
  Qnn_ContextHandle_t ctx = nullptr;
  return check(qi.contextCreateFromBinary(backend, device, nullptr, bin.data(), bin.size(), &ctx, nullptr), "contextCreateFromBinary") && check(qi.graphRetrieve(ctx, name, &graph), "graphRetrieve");
}

static std::vector<int> starts(int L) {   // where each tile begins along a side of L latents, evenly spread, overlapping by OV or more
  if (L <= S) return {0};
  const int n = std::max(2, (L - OV + S - OV - 1) / (S - OV)); std::vector<int> s; for (int i = 0; i < n; i++) s.push_back((int)lround((double)i * (L - S) / (n - 1))); return s;
}
static std::vector<float> weights(const std::vector<int>& s, size_t i) {   // a tile's weight along one side: 0 on the overlap's rim, then a straight ramp
  std::vector<float> w((size_t)S * UP, 1.f); const int g = MARGIN * UP;
  for (int e = 0; e < 2; e++) {
    const int o = e ? (i + 1 < s.size() ? s[i] + S - s[i + 1] : 0) : (i ? s[i - 1] + S - s[i] : 0); if (!o) continue;
    for (int p = 0; p < S * UP; p++) { float& v = w[e ? S * UP - 1 - p : p]; v = std::min(v, std::min(1.f, std::max(0.f, (p - g + 1.f) / (o * UP - 2 * g + 1.f)))); }
  }
  return w;
}
static bool finite(const Half& v) { uint32_t bad = 0; const uint16_t* p = (const uint16_t*)v.data(); for (size_t i = 0; i < v.size(); i++) bad |= (p[i] & 0x7c00) == 0x7c00; return !bad; }

static std::string decode(int W, int H, int T, const std::string& in, const std::string& out, int& tiles) {
  std::vector<float> z; if (W < 1 || H < 1 || T < 1 || !read_file(in, z) || z.size() != (size_t)CH * T * H * W) return "the latent file";
  auto edge = [](int i, int L) { return std::min(i, L - 1); };   // 36.5 dB in the last 16 pixels' picture; mirrored 33.7
  const std::vector<int> ys = starts(std::max(H, S)), xs = starts(std::max(W, S)); tiles = (int)(ys.size() * xs.size());
  const int PW = W * UP, PH = H * UP, P = S * UP; Half img(elems(tout[at_img])), tz(elems(tin[at_z])), next[NST]; std::vector<std::vector<Half>> st(tiles, std::vector<Half>(NST));
  for (int i = 0; i < NST; i++) { next[i].resize(elems(tin[at_s[i]])); for (auto& t : st) t[i].assign(next[i].size(), (f16)0.f); }
  std::vector<float> sum((size_t)PW * PH, 0.f), acc; std::vector<std::vector<float>> wy, wx; for (size_t i = 0; i < ys.size(); i++) wy.push_back(weights(ys, i)); for (size_t i = 0; i < xs.size(); i++) wx.push_back(weights(xs, i));
  for (size_t a = 0; a < ys.size(); a++) for (size_t b = 0; b < xs.size(); b++) for (int y = 0; y < P && ys[a] * UP + y < PH; y++) for (int x = 0; x < P && xs[b] * UP + x < PW; x++) sum[(size_t)(ys[a] * UP + y) * PW + xs[b] * UP + x] += wy[a][y] * wx[b][x];
  FILE* f = fopen(out.c_str(), "wb"); if (!f) return "opening the output"; std::vector<uint8_t> row((size_t)PW * PH * 3); std::string bad;
  for (int t = 0; t < T && bad.empty(); t++) {
    acc.assign((size_t)12 * PW * PH, 0.f);
    for (int k = 0; k < tiles && bad.empty(); k++) {
      const size_t a = k / xs.size(), b = k % xs.size(); const int y0 = ys[a], x0 = xs[b];
      for (int c = 0; c < CH; c++) for (int y = 0; y < S; y++) for (int x = 0; x < S; x++) tz[((size_t)c * S + y) * S + x] = (f16)z[(((size_t)c * T + t) * H + edge(y0 + y, H)) * W + edge(x0 + x, W)];
      bind(tin[at_z], tz); bind(tout[at_img], img); for (int i = 0; i < NST; i++) { bind(tin[at_s[i]], st[k][i]); bind(tout[at_n[i]], next[i]); }
      if (!check(qi.graphExecute(graph, tin.data(), tin.size(), tout.data(), tout.size(), nullptr, nullptr), "graphExecute")) { bad = "the NPU"; break; }
      bool fine = finite(img); for (int i = 0; i < NST; i++) { fine = fine && finite(next[i]); st[k][i].swap(next[i]); } if (!fine) { bad = "a value that is not a number"; break; }
      for (int c = 0; c < 12; c++) for (int y = 0; y < P && y0 * UP + y < PH; y++) {
        const f16* s = &img[((size_t)c * P + y) * P]; float* d = &acc[((size_t)c * PH + y0 * UP + y) * PW + x0 * UP]; const float v = wy[a][y]; const float* w = wx[b].data(); const int n = std::min(P, PW - x0 * UP);
        for (int x = 0; x < n; x++) d[x] += v * w[x] * (float)s[x];
      }
    }
    for (int p = t ? 0 : 3; p < 4 && bad.empty(); p++) {   // the first latent frame makes one picture, every other one four
      for (int c = 0; c < 3; c++) { const float* s = &acc[(size_t)(p * 3 + c) * PW * PH]; uint8_t* d = &row[(size_t)c * PW * PH]; for (size_t i = 0; i < (size_t)PW * PH; i++) d[i] = (uint8_t)(std::min(1.f, std::max(0.f, s[i] / sum[i])) * 255.f + 0.5f); }
      if (fwrite(row.data(), 1, row.size(), f) != row.size()) bad = "writing the pictures";
    }
    // nobody reads this any more: the engine ended (it ignores the broken pipe, and so do we), and a long clip would keep the NPU busy for no one
    if (bad.empty() && (printf("frame %d\n", t) < 0 || fflush(stdout) != 0)) bad = "the engine is gone";
  }
  if (fclose(f) && bad.empty()) bad = "writing the pictures"; return bad;
}

int main(int argc, char** argv) {
  if (argc < 4) { fprintf(stderr, "usage: wanvae BACKEND SYSTEM CONTEXT.bin\n"); return 2; }
  if (!load(argv[1], argv[2], argv[3])) { printf("error loading the decoder\n"); fflush(stdout); return 1; }
  printf("ready %d\n", S); fflush(stdout); std::string line;
  while (std::getline(std::cin, line)) {
    std::istringstream ss(line); std::string cmd, in, out; int W = 0, H = 0, T = 0; ss >> cmd; if (cmd == "quit") break; if (cmd != "decode") continue; ss >> W >> H >> T >> in >> out;
    const double t0 = now_ms(); int tiles = 0; const std::string bad = decode(W, H, T, in, out, tiles);
    if (bad.empty()) printf("done %.0f in %d tiles\n", now_ms() - t0, tiles); else printf("error %s\n", bad.c_str()); fflush(stdout);
  }
  return 0;
}

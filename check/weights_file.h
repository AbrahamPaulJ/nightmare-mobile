// Reads a .safetensors file one tensor at a time, as 32-bit floats, and rounds rows to 8 bit.
#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <map>
#include <string>
#include <vector>

class WeightsFile {
 public:
  struct Entry {
    std::string type;
    std::vector<long> shape;
    long long from = 0, to = 0;
  };
  ~WeightsFile() {
    if (f_) fclose(f_);
  }
  // An empty answer means it worked.
  std::string Open(const std::string& path) {
    f_ = fopen(path.c_str(), "rb");
    if (!f_) return "cannot open " + path;
    uint64_t n = 0;
    if (fseeko(f_, 0, SEEK_END) != 0) return "cannot read " + path;
    const long long size = ftello(f_);
    rewind(f_);
    if (fread(&n, 8, 1, f_) != 1 || n < 2 || n > 100u << 20 || static_cast<long long>(n) + 8 > size) return "not a safetensors file";
    std::string h(n, 0);
    if (fread(&h[0], 1, n, f_) != n) return "the header is cut short";
    base_ = 8 + static_cast<long long>(n);
    size_t at = h.find('{') + 1;
    for (;;) {
      const size_t a = h.find('"', at);
      if (a == std::string::npos) break;
      const size_t b = h.find('"', a + 1), open = h.find('{', b), close = h.find('}', open);
      if (b == std::string::npos || open == std::string::npos || close == std::string::npos) return "the header makes no sense";
      const std::string name = h.substr(a + 1, b - a - 1), body = h.substr(open, close - open + 1);
      at = close + 1;
      if (name == "__metadata__") continue;
      Entry e;
      const size_t t = body.find("\"dtype\""), s = body.find("\"shape\""), d = body.find("\"data_offsets\"");
      if (t == std::string::npos || s == std::string::npos || d == std::string::npos) return "no type, shape or place for " + name;
      const size_t q = body.find('"', body.find(':', t));
      e.type = body.substr(q + 1, body.find('"', q + 1) - q - 1);
      const std::vector<long long> shape = Numbers(body, s), place = Numbers(body, d);
      e.shape.assign(shape.begin(), shape.end());
      long long count = 1;
      for (long long v : shape) count *= v;
      if (place.size() != 2) return "no place for " + name;
      e.from = place[0], e.to = place[1];
      const int bytes = e.type == "F32" ? 4 : e.type == "BF16" || e.type == "F16" ? 2 : 0;
      if (!bytes) return name + " is " + e.type;
      if (e.from < 0 || e.to - e.from != count * bytes || base_ + e.to > size) return "the wrong size for " + name;
      all_[name] = e;
    }
    return all_.empty() ? "no tensors in it" : "";
  }
  size_t Count() const { return all_.size(); }
  bool Has(const std::string& name) const { return all_.count(name) != 0; }
  // An empty answer means it worked.
  std::string Read(const std::string& name, const std::vector<long>& shape, std::vector<float>* out) const {
    auto it = all_.find(name);
    if (it == all_.end()) return "no " + name + " in the file";
    const Entry& e = it->second;
    if (e.shape != shape) return name + " has another shape";
    std::vector<uint8_t> raw(e.to - e.from);
    if (fseeko(f_, base_ + e.from, SEEK_SET) != 0 || fread(raw.data(), 1, raw.size(), f_) != raw.size()) return name + " is cut short";
    if (e.type == "F32") {
      out->resize(raw.size() / 4);
      memcpy(out->data(), raw.data(), raw.size());
      return "";
    }
    out->resize(raw.size() / 2);
    const bool brain = e.type == "BF16";
    for (size_t i = 0; i < out->size(); ++i) {
      uint16_t v;
      memcpy(&v, &raw[2 * i], 2);
      (*out)[i] = brain ? Bits(static_cast<uint32_t>(v) << 16) : Half(v);
    }
    return "";
  }

 private:
  static std::vector<long long> Numbers(const std::string& s, size_t at) {
    std::vector<long long> v;
    size_t i = s.find('[', at) + 1;
    while (i < s.size() && s[i] != ']') {
      if (s[i] >= '0' && s[i] <= '9') {
        char* end;
        v.push_back(strtoll(&s[i], &end, 10));
        i = end - s.data();
      } else {
        ++i;
      }
    }
    return v;
  }
  static float Bits(uint32_t v) {
    float f;
    memcpy(&f, &v, 4);
    return f;
  }
  static float Half(uint16_t v) {
    const int e = (v >> 10) & 31, m = v & 1023;
    const float x = e == 31 ? (m ? NAN : INFINITY) : e ? std::ldexp(1024.0f + m, e - 25) : std::ldexp(static_cast<float>(m), -24);
    return v >> 15 ? -x : x;
  }
  FILE* f_ = nullptr;
  long long base_ = 0;
  std::map<std::string, Entry> all_;
};

// One symmetric scale a row, whole numbers from -127 to 127. A scale under `least` is lifted to it, and its row uses fewer of the numbers:
// phone GPUs take a half number under 6.1e-5 as 0, and the whole row with it.
inline void RoundRows(const std::vector<float>& w, int rows, std::vector<int8_t>* q, std::vector<float>* scale, float least = 0) {
  const size_t n = w.size() / rows;
  q->resize(w.size());
  scale->resize(rows);
  for (int r = 0; r < rows; ++r) {
    const float* x = &w[r * n];
    float most = 0;
    for (size_t i = 0; i < n; ++i) most = std::max(most, std::fabs(x[i]));
    const float s = most > 0 ? std::max(least, most / 127) : 1.0f;
    (*scale)[r] = s;
    for (size_t i = 0; i < n; ++i) (*q)[r * n + i] = static_cast<int8_t>(std::max(-127.0f, std::min(127.0f, std::nearbyint(x[i] / s))));
  }
}

// "set3.self.q" is "blocks.3.self_attn.q_proj" in Anima's file; the layers outside the blocks keep their own names.
inline std::string AnimaName(const std::string& name) {
  const std::string root = "model.diffusion_model.";
  if (name.rfind("set", 0) != 0) return root + name + ".weight";
  const size_t dot = name.find('.');
  static const std::map<std::string, std::string> kNames = {
      {"ada_self.1", "adaln_modulation_self_attn.1"},   {"ada_self.2", "adaln_modulation_self_attn.2"},
      {"ada_cross.1", "adaln_modulation_cross_attn.1"}, {"ada_cross.2", "adaln_modulation_cross_attn.2"},
      {"ada_mlp.1", "adaln_modulation_mlp.1"},          {"ada_mlp.2", "adaln_modulation_mlp.2"},
      {"self.q", "self_attn.q_proj"},   {"self.k", "self_attn.k_proj"},   {"self.v", "self_attn.v_proj"},
      {"self.o", "self_attn.output_proj"}, {"self.qn", "self_attn.q_norm"}, {"self.kn", "self_attn.k_norm"},
      {"cross.q", "cross_attn.q_proj"}, {"cross.k", "cross_attn.k_proj"}, {"cross.v", "cross_attn.v_proj"},
      {"cross.o", "cross_attn.output_proj"}, {"cross.qn", "cross_attn.q_norm"}, {"cross.kn", "cross_attn.k_norm"},
      {"fc1", "mlp.layer1"}, {"fc2", "mlp.layer2"}};
  auto it = kNames.find(name.substr(dot + 1));
  return it == kNames.end() ? name : root + "blocks." + name.substr(3, dot - 3) + "." + it->second + ".weight";
}

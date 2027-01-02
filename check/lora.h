// LoRAs beside a model's layers: each one is two small layers, `down` to its rank and `up` again, whose answer is added to the layer's own.
// The model's 8-bit rows stay as they are, so the stored file serves every picture.
#pragma once
#include <memory>
#include <set>

#include "ml_drift/samples/check/common.h"

namespace {

class Loras {
 public:
  struct Pair {
    int rank = 0;
    std::vector<float> down, up;  // rank x in, out x rank; the strength is in them
  };
  // list: one a line, "<strength> <file>". `model` says which layers there are. An empty answer means it worked.
  std::string Open(const std::string& list, const WeightsFile& model) {
    std::map<std::string, std::vector<long>> layers;
    for (const auto& e : model.All())
      if (e.second.shape.size() == 2)
        if (const std::string l = Layer(e.first); !l.empty()) layers[l] = e.second.shape;
    for (size_t at = 0; at < list.size();) {
      const size_t end = std::min(list.find('\n', at), list.size());
      const std::string line = list.substr(at, end - at);
      at = end + 1;
      if (line.empty()) continue;
      char* rest;
      const float strength = std::strtof(line.c_str(), &rest);
      if (rest == line.c_str() || *rest != ' ' || !std::isfinite(strength)) return "\"" + line + "\" is not a strength and a file";
      const std::string path = rest + 1, of = path.substr(path.rfind('/') + 1) + ": ";  // which of several it is
      files_.push_back(std::make_unique<WeightsFile>());
      const WeightsFile& f = *files_.back();
      if (const std::string bad = files_.back()->Open(path); !bad.empty()) return of + bad;
      std::map<std::string, Part> parts;
      bool dora = false;
      for (const auto& e : f.All()) {
        const size_t dot = Ending(e.first);
        if (dot == std::string::npos) return of + e.first + " is of a kind this program does not know";
        const std::string what = e.first.substr(dot + 1);
        if (what == "dora_scale") {  // as in the engine: the rest works without it
          if (!dora) Say("LoRA: %sits dora_scale is left out", of.c_str());
          dora = true;
          continue;
        }
        Part& p = parts[Key(e.first.substr(0, dot))];
        (what == "alpha" ? p.alpha : what.rfind("lora_A", 0) == 0 || what.rfind("lora_down", 0) == 0 ? p.down : p.up) = e.first;
      }
      for (auto& e : parts) {
        Part& p = e.second;
        auto l = layers.find(e.first);
        if (l == layers.end()) return of + e.first + " is no layer of this model";
        if (p.down.empty() || p.up.empty()) return of + e.first + " has only one half";
        const std::vector<long>&d = f.All().at(p.down).shape, &u = f.All().at(p.up).shape;
        if (d.size() != 2 || u.size() != 2 || d[0] != u[1] || d[0] < 1 || d[1] != l->second[1] || u[0] != l->second[0]) return of + e.first + " has another shape";
        p.file = &f, p.of = of, p.rank = static_cast<int>(d[0]), p.strength = strength;
        if (!p.alpha.empty()) {
          std::vector<float> a;
          const WeightsFile::Entry& e = f.All().at(p.alpha);
          if (e.to - e.from > 8) return of + p.alpha + " makes no sense";  // one number, before it is read
          if (const std::string bad = f.Read(p.alpha, e.shape, &a); !bad.empty()) return of + bad;
          if (a.size() != 1 || !std::isfinite(a[0])) return of + p.alpha + " makes no sense";
          p.strength *= a[0] / p.rank;
        }
        if (p.strength != 0) at_[e.first].push_back(p);
      }
    }
    return "";
  }
  // What shapes the graph: which layers, and how wide.
  std::string Shape() const {
    std::string s;
    for (const auto& e : at_) s += e.first + " " + std::to_string(Rank(e.second)) + " ";
    return s;
  }
  size_t Count() const { return at_.size(); }
  // All LoRAs of one layer as one: their ranks lie side by side. Nothing where the layer has none.
  Pair At(const std::string& weight, int out, int in) const {
    Pair all;
    auto it = at_.find(Layer(weight));
    if (it == at_.end()) return all;
    all.rank = Rank(it->second);
    all.down.reserve(static_cast<size_t>(all.rank) * in);
    all.up.resize(static_cast<size_t>(out) * all.rank);
    int from = 0;
    for (const Part& p : it->second) {
      std::vector<float> d, u;
      for (const auto& bad : {p.file->Read(p.down, {p.rank, in}, &d), p.file->Read(p.up, {out, p.rank}, &u)})
        if (!bad.empty()) StopOwn("lora", p.of + bad);
      for (float& v : u) v *= p.strength;
      const double a = Size(d), b = Size(u);
      if (!std::isfinite(a) || !std::isfinite(b)) StopOwn("lora", p.of + it->first + " holds numbers that are not finite");
      // Files keep one half large and the other tiny; a phone GPU's half numbers end at 6.1e-5, so both get the same size.
      const float f = a > 0 && b > 0 ? static_cast<float>(std::sqrt(b / a)) : 1.0f;
      for (float v : d) all.down.push_back(v * f);
      for (int o = 0; o < out; ++o)
        for (int r = 0; r < p.rank; ++r) all.up[static_cast<size_t>(o) * all.rank + from + r] = u[static_cast<size_t>(o) * p.rank + r] / f;
      from += p.rank;
    }
    return all;
  }

 private:
  struct Part {
    const WeightsFile* file = nullptr;
    std::string of;  // the file's name, for a message
    std::string down, up, alpha;
    int rank = 0;
    float strength = 0;
  };
  static int Rank(const std::vector<Part>& all) {
    int n = 0;
    for (const Part& p : all) n += p.rank;
    return n;
  }
  static double Size(const std::vector<float>& v) {
    double s = 0;
    for (float x : v) s += static_cast<double>(x) * x;
    return std::sqrt(s / std::max<size_t>(v.size(), 1));
  }
  // Where the name of a layer ends and the kind of its half begins.
  static size_t Ending(const std::string& name) {
    for (const char* e : {".lora_A.weight", ".lora_B.weight", ".lora_A.default.weight", ".lora_B.default.weight", ".lora_down.weight", ".lora_up.weight", ".alpha", ".dora_scale"}) {
      const size_t n = strlen(e);
      if (name.size() > n && name.compare(name.size() - n, n, e) == 0) return name.size() - n;
    }
    return std::string::npos;
  }
  // One spelling for all: "diffusion_model.blocks.3.self_attn.q_proj" and "lora_unet_blocks_3_self_attn_q_proj" are the same layer.
  static std::string Key(std::string l) {
    for (const char* p : {"base_model.model.", "model.diffusion_model.", "diffusion_model.", "transformer.", "lora_unet_"})
      if (l.rfind(p, 0) == 0) l = l.substr(strlen(p));
    for (char& c : l)
      if (c == '.') c = '_';
    return l;
  }
  // The model's own name of a weight in that spelling; nothing for one that is not among the layers this program calculates.
  static std::string Layer(const std::string& weight) {
    const size_t n = weight.size();
    if (n < 7 || weight.compare(n - 7, 7, ".weight") != 0) return "";
    const std::string k = Key(weight.substr(0, n - 7));
    for (const char* p : {"blocks_", "x_embedder_", "t_embedder_", "final_layer_"})
      if (k.rfind(p, 0) == 0) return k;
    return "";
  }
  std::vector<std::unique_ptr<WeightsFile>> files_;
  std::map<std::string, std::vector<Part>> at_;
};
Loras* g_lora = nullptr;

}  // namespace

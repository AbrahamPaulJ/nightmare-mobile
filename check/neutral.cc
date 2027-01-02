// neutral IN.safetensors OUT.safetensors [TEXT.safetensors] : Anima's blocks as 8-bit rows with one scale each, in the order of the public file, for any GPU.
// Rounded once here, by the same code that the check program uses (RoundRows), so that a phone never rounds and every phone begins from the same
// numbers. The layers around the blocks are copied as they are; the text layers stay out, or go as they are
// into TEXT, for the program that reads the words (anima/prompt.cpp). The same input gives the same file.
#include <unistd.h>

#include "weights_file.h"

namespace {
// The model's licence asks for these words beside every copy, and for the word that it was changed.
const char* kNotice =
    "The CircleStone Model is licensed by CircleStone Labs LLC under the CircleStone Non-Commercial License. Copyright CircleStone Labs LLC. IN NO EVENT SHALL CIRCLESTONE LABS LLC BE LIABLE "
    "FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH USE OF THIS MODEL.";
int Bad(const std::string& why) {
  fprintf(stderr, "STOPPED: %s\n", why.c_str());
  return 1;
}
struct Out {
  std::string name, type;
  std::vector<long> shape;
  long long bytes;
};
const std::string kAnima = "; not an official product of CircleStone Labs\",\"notice\":\"" + std::string(kNotice);
// The head of a file: its words, then every layer's place.
std::string Head(const std::string& format, const std::string& changed, const std::vector<const std::vector<Out>*>& parts, long long* bytes, const std::string& about = kAnima) {
  std::string h = "{\"__metadata__\":{" + format + "\"changed\":\"" + changed + about + "\"}";
  long long at = 0;
  for (const auto* part : parts)
    for (const Out& o : *part) {
      std::string dims;
      for (long v : o.shape) dims += (dims.empty() ? "" : ",") + std::to_string(v);
      h += ",\"" + o.name + "\":{\"dtype\":\"" + o.type + "\",\"shape\":[" + dims + "],\"data_offsets\":[" + std::to_string(at) + "," + std::to_string(at + o.bytes) + "]}";
      at += o.bytes;
    }
  h += "}";
  while (h.size() % 8) h += ' ';
  *bytes = at + 8 + static_cast<long long>(h.size());
  return h;
}
// Written beside its name and moved there when it is whole.
struct Part {
  std::string name;
  FILE* f;
  bool ok;
  Part(const std::string& to, const std::string& head) : name(to), f(fopen((to + ".part").c_str(), "wb")), ok(f != nullptr) {
    const uint64_t n = head.size();
    Put(&n, 8), Put(head.data(), head.size());
  }
  void Put(const void* p, size_t n) { ok = ok && fwrite(p, 1, n, f) == n; }
  bool Done() {
    if (!f) return false;
    ok = fflush(f) == 0 && fsync(fileno(f)) == 0 && ok;
    ok = fclose(f) == 0 && ok;
    return ok && rename((name + ".part").c_str(), name.c_str()) == 0;
  }
};
// FLUX.2 Klein 4B, from its maker's 16-bit file or FP8 file, as the 30 units that klein.h runs: a joined block's two wide layers are cut where their parts meet.
// The rows of q and k, and their norms, are put in another order inside each head: first the even ones, then the odd, so that the GPU turns one half of a head
// against the other. An attention's scores are sums over the head, so the order changes nothing.
struct Piece {
  std::string from;
  long rows, cols, row, col, turned;  // the source's size, the place in it, and how many rows from there are put in the new order
};
void Turned(const float* x, size_t width, long rows, float* y) {
  for (long r = 0; r < rows; ++r) {
    const long in = r % 128, old = r - in + (in < 64 ? 2 * in : 2 * (in - 64) + 1);
    std::copy(x + old * width, x + (old + 1) * width, y + r * width);
  }
}
int Klein(const WeightsFile& in, const char* to) {
  const std::string root = "model.diffusion_model.";
  const long dim = 3072, mlp = 9216;
  std::vector<Out> scales, norms, whole, rows;
  std::vector<Piece> pieces;
  std::vector<std::string> norm_from;
  auto layer = [&](const std::string& name, long r, long c, const Piece& p) {
    scales.push_back({WeightsFile::ScaleName(name), "F32", {r}, r * 4});
    rows.push_back({name, "I8", {r, c}, static_cast<long long>(r) * c});
    pieces.push_back(p);
  };
  for (int u = 0; u < 30; ++u) {
    const std::string n = root + "blocks." + std::to_string(u) + ".";
    std::string norm;
    if (u < 10) {
      const std::string b = "double_blocks." + std::to_string(u / 2) + (u % 2 ? ".txt_" : ".img_");
      norm = b + "attn.norm.";
      layer(n + "qkv.weight", 3 * dim, dim, {b + "attn.qkv.weight", 3 * dim, dim, 0, 0, 2 * dim});
      layer(n + "proj.weight", dim, dim, {b + "attn.proj.weight", dim, dim, 0, 0, 0});
      layer(n + "mlp1.weight", 2 * mlp, dim, {b + "mlp.0.weight", 2 * mlp, dim, 0, 0, 0});
      layer(n + "mlp2.weight", dim, mlp, {b + "mlp.2.weight", dim, mlp, 0, 0, 0});
    } else {
      const std::string b = "single_blocks." + std::to_string(u - 10) + ".";
      norm = b + "norm.";
      layer(n + "qkv.weight", 3 * dim, dim, {b + "linear1.weight", 3 * dim + 2 * mlp, dim, 0, 0, 2 * dim});
      layer(n + "proj.weight", dim, dim, {b + "linear2.weight", dim, dim + mlp, 0, 0, 0});
      layer(n + "mlp1.weight", 2 * mlp, dim, {b + "linear1.weight", 3 * dim + 2 * mlp, dim, 3 * dim, 0, 0});
      layer(n + "mlp2.weight", dim, mlp, {b + "linear2.weight", dim, dim + mlp, 0, dim, 0});
    }
    norms.push_back({n + "qn.weight", "F32", {128}, 512}), norm_from.push_back(norm + "query_norm.scale");
    norms.push_back({n + "kn.weight", "F32", {128}, 512}), norm_from.push_back(norm + "key_norm.scale");
  }
  for (const auto& e : in.All())
    if (e.first.find("_blocks.") == std::string::npos) whole.push_back({root + e.first, e.second.type, e.second.shape, e.second.to - e.second.from});
  if (whole.size() != 9) return Bad("not Klein 4B: " + std::to_string(whole.size()) + " layers around its blocks, 9 expected");
  long long bytes = 0;
  Part out(to, Head("\"format\":\"rows8 klein 1\",\"least_scale\":\"6.2e-05\",", "rounded to 8 bit, one scale a row, the joined blocks' layers cut in two", {&scales, &norms, &whole, &rows}, &bytes,
                    "; FLUX.2 klein 4B by Black Forest Labs, Apache License 2.0; not an official product of Black Forest Labs"));
  std::string bad;
  std::vector<float> all, w, y, scale;
  std::vector<int8_t> q;
  std::vector<uint8_t> raw;
  for (int pass = 0; pass < 2; ++pass) {  // the scales stand in front
    for (size_t i = 0; i < rows.size(); ++i) {
      const Piece& p = pieces[i];
      const long r = rows[i].shape[0], c = rows[i].shape[1];
      if (!(bad = in.Read(p.from, {p.rows, p.cols}, &all)).empty()) return Bad(bad);
      w.resize(static_cast<size_t>(r) * c);
      for (long k = 0; k < r; ++k) std::copy_n(&all[static_cast<size_t>(p.row + k) * p.cols + p.col], c, &w[static_cast<size_t>(k) * c]);
      std::vector<float>().swap(all);
      for (float v : w)
        if (!std::isfinite(v)) return Bad(p.from + " holds a number that is not finite");
      if (p.turned) {
        y.resize(static_cast<size_t>(p.turned) * c);
        Turned(w.data(), c, p.turned, y.data());
        std::copy(y.begin(), y.end(), w.begin());
      }
      RoundRows(w, r, &q, &scale, kLeastScale);
      pass ? out.Put(q.data(), q.size()) : out.Put(scale.data(), scale.size() * 4);
    }
    if (pass) break;
    for (const std::string& from : norm_from) {
      if (!(bad = in.Read(from, {128}, &w)).empty()) return Bad(bad);
      y.resize(128);
      Turned(w.data(), 1, 128, y.data());
      out.Put(y.data(), 512);
    }
    for (const Out& o : whole) {
      if (!(bad = in.Raw(o.name.substr(root.size()), &raw)).empty()) return Bad(bad);
      out.Put(raw.data(), raw.size());
    }
  }
  if (!out.Done()) return Bad("cannot write " + std::string(to));
  printf("Klein 4B: %zu layers in 8 bit, %zu as they were, %lld bytes\n", rows.size(), whole.size(), bytes);
  return 0;
}
}  // namespace

int main(int argc, char** argv) {
  if (argc != 3 && argc != 4) return Bad("neutral IN.safetensors OUT.safetensors [TEXT.safetensors]");
  WeightsFile in;
  std::string bad = in.Open(argv[1]);
  if (!bad.empty()) return Bad(bad);
  if (in.Has("double_blocks.0.img_attn.qkv.weight")) return argc == 3 ? Klein(in, argv[2]) : Bad("Klein has no text layers of its own");
  // A model that others made from Anima may name its layers otherwise; the file that comes out has the makers' names.
  const std::string root = "model.diffusion_model.";
  std::string had;
  bool found = false;
  for (const char* r : {"model.diffusion_model.", "diffusion_model.", "net.", ""})
    if (!found && in.Has(std::string(r) + "blocks.0.self_attn.q_proj.weight")) had = r, found = true;
  if (!found) return Bad("not Anima: no blocks in it");
  std::map<std::string, std::string> from;  // the name in the new file, and in this one
  std::vector<Out> scales, whole, rows, text;  // in this order, so that every number lies where its size wants it
  for (const auto& e : in.All()) {
    if (e.first.rfind(had, 0) != 0) continue;
    const std::string rest = e.first.substr(had.size()), name = root + rest;
    bool ours = false;
    for (const char* p : {"blocks.", "llm_adapter.", "x_embedder.", "t_embedder.", "t_embedding_norm.", "final_layer."}) ours = ours || rest.rfind(p, 0) == 0;
    if (!ours) continue;  // a whole checkpoint brings its decoder and its text reader along
    from[name] = e.first;
    const auto& s = e.second.shape;
    if (rest.rfind("llm_adapter.", 0) == 0) {
      text.push_back({name, e.second.type, s, e.second.to - e.second.from});
      continue;
    }
    if (rest.rfind("blocks.", 0) == 0 && s.size() == 2) {
      if (e.second.type == "I8" || e.second.type == "F8_E4M3") return Bad(e.first + " is rounded already");
      scales.push_back({WeightsFile::ScaleName(name), "F32", {s[0]}, s[0] * 4});
      rows.push_back({name, "I8", s, static_cast<long long>(s[0]) * s[1]});
    } else {
      whole.push_back({name, e.second.type, s, e.second.to - e.second.from});
    }
  }
  if (rows.size() != 28 * 16 && rows.size() != 40 * 16) return Bad("not Anima: " + std::to_string(rows.size()) + " layers in its blocks, 448 or 640 expected");
  if (whole.size() != rows.size() / 4 + 7) return Bad("not Anima: " + std::to_string(whole.size()) + " layers beside those, " + std::to_string(rows.size() / 4 + 7) + " expected");
  std::vector<uint8_t> raw;
  long long bytes = 0;
  if (argc == 4) {
    if (text.empty()) return Bad("this file has no text layers");
    Part t(argv[3], Head("", "the text layers alone, as they were", {&text}, &bytes));
    for (const Out& o : text) {
      if (!(bad = in.Raw(from[o.name], &raw)).empty()) return Bad(bad);
      t.Put(raw.data(), raw.size());
    }
    if (!t.Done()) return Bad("cannot write " + std::string(argv[3]));
    printf("%zu text layers as they were, %lld bytes\n", text.size(), bytes);
  }
  Part out(argv[2], Head("\"format\":\"rows8 1\",\"least_scale\":\"6.2e-05\",", "rounded to 8 bit, one scale a row; the text layers left out", {&scales, &whole, &rows}, &bytes));
  std::vector<float> w, scale;
  std::vector<int8_t> q;
  for (int pass = 0; pass < 2; ++pass) {  // the rows are read twice: the scales stand in front
    for (const Out& o : rows) {
      if (!(bad = in.Read(from[o.name], o.shape, &w)).empty()) return Bad(bad);
      for (float v : w)
        if (!std::isfinite(v)) return Bad(o.name + " holds a number that is not finite");
      RoundRows(w, o.shape[0], &q, &scale, kLeastScale);
      pass ? out.Put(q.data(), q.size()) : out.Put(scale.data(), scale.size() * 4);
    }
    for (const Out& o : whole) {
      if (pass) break;
      if (!(bad = in.Raw(from[o.name], &raw)).empty()) return Bad(bad);
      out.Put(raw.data(), raw.size());
    }
  }
  if (!out.Done()) return Bad("cannot write " + std::string(argv[2]));
  printf("%zu layers in 8 bit, %zu as they were, %lld bytes\n", rows.size(), whole.size(), bytes);
  return 0;
}

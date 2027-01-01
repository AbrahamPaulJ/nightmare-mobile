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
// The head of a file: its words, then every layer's place.
std::string Head(const std::string& format, const std::string& changed, const std::vector<const std::vector<Out>*>& parts, long long* bytes) {
  std::string h = "{\"__metadata__\":{" + format + "\"changed\":\"" + changed + "; not an official product of CircleStone Labs\",\"notice\":\"" + std::string(kNotice) + "\"}";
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
}  // namespace

int main(int argc, char** argv) {
  if (argc != 3 && argc != 4) return Bad("neutral IN.safetensors OUT.safetensors [TEXT.safetensors]");
  WeightsFile in;
  std::string bad = in.Open(argv[1]);
  if (!bad.empty()) return Bad(bad);
  const std::string root = "model.diffusion_model.";
  std::vector<Out> scales, whole, rows, text;  // in this order, so that every number lies where its size wants it
  for (const auto& e : in.All()) {
    if (e.first.rfind(root, 0) != 0) continue;
    const auto& s = e.second.shape;
    if (e.first.rfind(root + "llm_adapter.", 0) == 0) {
      text.push_back({e.first, e.second.type, s, e.second.to - e.second.from});
      continue;
    }
    if (e.first.rfind(root + "blocks.", 0) == 0 && s.size() == 2) {
      if (e.second.type == "I8") return Bad(e.first + " is rounded already");
      scales.push_back({WeightsFile::ScaleName(e.first), "F32", {s[0]}, s[0] * 4});
      rows.push_back({e.first, "I8", s, static_cast<long long>(s[0]) * s[1]});
    } else {
      whole.push_back({e.first, e.second.type, s, e.second.to - e.second.from});
    }
  }
  if (rows.size() != 448) return Bad("not Anima: " + std::to_string(rows.size()) + " layers in its blocks, 448 expected");
  std::vector<uint8_t> raw;
  long long bytes = 0;
  if (argc == 4) {
    if (text.empty()) return Bad("this file has no text layers");
    Part t(argv[3], Head("", "the text layers alone, as they were", {&text}, &bytes));
    for (const Out& o : text) {
      if (!(bad = in.Raw(o.name, &raw)).empty()) return Bad(bad);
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
      if (!(bad = in.Read(o.name, o.shape, &w)).empty()) return Bad(bad);
      for (float v : w)
        if (!std::isfinite(v)) return Bad(o.name + " holds a number that is not finite");
      RoundRows(w, o.shape[0], &q, &scale, kLeastScale);
      pass ? out.Put(q.data(), q.size()) : out.Put(scale.data(), scale.size() * 4);
    }
    for (const Out& o : whole) {
      if (pass) break;
      if (!(bad = in.Raw(o.name, &raw)).empty()) return Bad(bad);
      out.Put(raw.data(), raw.size());
    }
  }
  if (!out.Done()) return Bad("cannot write " + std::string(argv[2]));
  printf("%zu layers in 8 bit, %zu as they were, %lld bytes\n", rows.size(), whole.size(), bytes);
  return 0;
}

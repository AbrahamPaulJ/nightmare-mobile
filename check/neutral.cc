// neutral IN.safetensors OUT.safetensors : Anima's blocks as 8-bit rows with one scale each, in the order of the public file, for any GPU.
// Rounded once here, by the same code that the check program uses (RoundRows), so that a phone never rounds and every phone begins from the same
// numbers. The layers around the blocks are copied as they are; the text layers stay out. The same input gives the same file.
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
}  // namespace

int main(int argc, char** argv) {
  if (argc != 3) return Bad("neutral IN.safetensors OUT.safetensors");
  WeightsFile in;
  std::string bad = in.Open(argv[1]);
  if (!bad.empty()) return Bad(bad);
  const std::string root = "model.diffusion_model.";
  std::vector<Out> scales, whole, rows;  // in this order, so that every number lies where its size wants it
  for (const auto& e : in.All()) {
    if (e.first.rfind(root, 0) != 0 || e.first.rfind(root + "llm_adapter.", 0) == 0) continue;
    const auto& s = e.second.shape;
    if (e.first.rfind(root + "blocks.", 0) == 0 && s.size() == 2) {
      if (e.second.type == "I8") return Bad(e.first + " is rounded already");
      scales.push_back({WeightsFile::ScaleName(e.first), "F32", {s[0]}, s[0] * 4});
      rows.push_back({e.first, "I8", s, static_cast<long long>(s[0]) * s[1]});
    } else {
      whole.push_back({e.first, e.second.type, s, e.second.to - e.second.from});
    }
  }
  if (rows.size() != 448) return Bad("not Anima: " + std::to_string(rows.size()) + " layers in its blocks, 448 expected");
  std::string h = "{\"__metadata__\":{\"format\":\"rows8 1\",\"least_scale\":\"6.2e-05\",\"changed\":\"rounded to 8 bit, one scale a row; the text layers left out; not an official product of CircleStone Labs\",\"notice\":\"" +
                  std::string(kNotice) + "\"}";
  long long at = 0;
  for (const auto* part : {&scales, &whole, &rows})
    for (const Out& o : *part) {
      std::string dims;
      for (long v : o.shape) dims += (dims.empty() ? "" : ",") + std::to_string(v);
      h += ",\"" + o.name + "\":{\"dtype\":\"" + o.type + "\",\"shape\":[" + dims + "],\"data_offsets\":[" + std::to_string(at) + "," + std::to_string(at + o.bytes) + "]}";
      at += o.bytes;
    }
  h += "}";
  while (h.size() % 8) h += ' ';
  const std::string part = std::string(argv[2]) + ".part";
  FILE* f = fopen(part.c_str(), "wb");
  if (!f) return Bad("cannot write " + part);
  auto Put = [&](const void* p, size_t n) { return fwrite(p, 1, n, f) == n; };
  const uint64_t n = h.size();
  bool ok = Put(&n, 8) && Put(h.data(), h.size());
  std::vector<float> w, scale;
  std::vector<int8_t> q;
  std::vector<uint8_t> raw;
  for (int pass = 0; pass < 2; ++pass) {  // the rows are read twice: the scales stand in front
    for (const Out& o : rows) {
      if (!(bad = in.Read(o.name, o.shape, &w)).empty()) return Bad(bad);
      for (float v : w)
        if (!std::isfinite(v)) return Bad(o.name + " holds a number that is not finite");
      RoundRows(w, o.shape[0], &q, &scale, kLeastScale);
      ok = ok && (pass ? Put(q.data(), q.size()) : Put(scale.data(), scale.size() * 4));
    }
    for (const Out& o : whole) {
      if (pass) break;
      if (!(bad = in.Raw(o.name, &raw)).empty()) return Bad(bad);
      ok = ok && Put(raw.data(), raw.size());
    }
  }
  ok = fflush(f) == 0 && fsync(fileno(f)) == 0 && ok;
  if (fclose(f) != 0 || !ok || rename(part.c_str(), argv[2]) != 0) return Bad("cannot write " + part);
  printf("%zu layers in 8 bit, %zu as they were, %lld bytes\n", rows.size(), whole.size(), at + 8 + static_cast<long long>(h.size()));
  return 0;
}

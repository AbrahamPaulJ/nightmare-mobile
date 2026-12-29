// Host test: float values into and out of a QNN tensor's client buffer by its data type
// (TensorIo.hpp), as the SD 1.5 and SDXL VAE, the SDXL UNet and the named-input writers use it.
//
//   bash backend/tests/run.sh
//
// The SDXL VAE encode/decode and the plain SDXL UNet copied float32 blindly. With the integer
// (UFIXED_POINT_16) IO an NPU without fp16 needs (soc 85), that wrote elems * 4 bytes into a buffer
// of elems * 2 and read the output past its end. A View is what QnnModel::ioView copies out of a
// Qnn_Tensor_t (type, client buffer and its dataSize, element count, scale and offset), so these
// fake tensors are what the backend sees, without the QNN headers.
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <vector>

#include "../src/TensorIo.hpp"

namespace {

int failures = 0;

void expect(bool ok, const char *what) {
  if (!ok) {
    std::printf("FAIL %s\n", what);
    ++failures;
  }
}

using tensorio::Kind;
using tensorio::Status;
using tensorio::View;

View view(Kind k, void *data, size_t bytes, size_t elems, float scale = 0.0f, int32_t offset = 0) {
  View v;
  v.kind = k;
  v.rawType = k == Kind::Float32 ? 0x0232 : k == Kind::UFixed16 ? 0x0416 : k == Kind::UFixed8 ? 0x0408
            : k == Kind::Int32 ? 0x0032 : 0x0216;
  v.data = data;
  v.bytes = bytes;
  v.elems = elems;
  v.scaleOffset = true;
  v.scale = scale;
  v.offset = offset;
  return v;
}

// QNN SampleApp's datautil::floatToTfN / tfNToFloat (DataUtil.cpp, QAIRT 2.50), as written there,
// for inputs whose rounded value fits an int (no conversion past INT_MAX).
template <typename Q>
void sdkFloatToTfN(Q *out, const float *in, int32_t offset, float scale, size_t n) {
  size_t bitWidth = sizeof(Q) * 8;
  double trueBitWidthMax = pow(2, bitWidth) - 1;
  double encodingMin = offset * scale;
  double encodingMax = (trueBitWidthMax + offset) * scale;
  double encodingRange = encodingMax - encodingMin;
  for (size_t i = 0; i < n; ++i) {
    int quantizedValue = round(trueBitWidthMax * (in[i] - encodingMin) / encodingRange);
    if (quantizedValue < 0)
      quantizedValue = 0;
    else if (quantizedValue > (int)trueBitWidthMax)
      quantizedValue = (int)trueBitWidthMax;
    out[i] = static_cast<Q>(quantizedValue);
  }
}

template <typename Q>
void sdkTfNToFloat(float *out, const Q *in, int32_t offset, float scale, size_t n) {
  for (size_t i = 0; i < n; i++) {
    double quantizedValue = static_cast<double>(in[i]);
    double offsetDouble = static_cast<double>(offset);
    out[i] = static_cast<double>((quantizedValue + offsetDouble) * scale);
  }
}

}  // namespace

int main() {
  // FLOAT_32 in and out: a memcpy, the same bytes (what a float SDXL VAE got before).
  {
    const float src[6] = {-1.0f, 0.25f, 3.5e-8f, -0.0f, 1e30f, 0.1f};
    float buf[6] = {};
    View v = view(Kind::Float32, buf, sizeof buf, 6);
    expect(tensorio::write(v, src, 6) == Status::Ok, "float write ok");
    expect(std::memcmp(buf, src, sizeof src) == 0, "float write is the same bytes");
    float back[6] = {};
    expect(tensorio::read(v, back, 6) == Status::Ok, "float read ok");
    expect(std::memcmp(back, src, sizeof src) == 0, "float read is the same bytes");
  }

  // UFIXED_POINT_16 with a scale and offset: the SDK's codes, byte for byte, over a sweep and three
  // encodings (a symmetric latent range, the AI Hub timestep's 1.5244e-2 at offset 0, a lopsided one).
  {
    struct Enc { float scale; int32_t offset; };
    const Enc encs[3] = {{2.0f / 65535.0f, -32768}, {1.5244e-2f, 0}, {1.2345e-4f, -12000}};
    std::vector<float> in;
    for (int i = -20000; i <= 20000; ++i) in.push_back(i * 1.37e-4f);
    in.push_back(1000.0f);
    in.push_back(-1000.0f);
    for (const Enc &e : encs) {
      std::vector<uint16_t> ours(in.size(), 0xABCD), sdk(in.size(), 0x1234);
      View v = view(Kind::UFixed16, ours.data(), ours.size() * 2, ours.size(), e.scale, e.offset);
      expect(tensorio::write(v, in.data(), in.size()) == Status::Ok, "u16 write ok");
      sdkFloatToTfN(sdk.data(), in.data(), e.offset, e.scale, in.size());
      expect(ours == sdk, "u16 write gives the SDK's codes");
      std::vector<float> back(in.size()), sdkBack(in.size());
      expect(tensorio::read(v, back.data(), back.size()) == Status::Ok, "u16 read ok");
      sdkTfNToFloat(sdkBack.data(), sdk.data(), e.offset, e.scale, sdk.size());
      expect(std::memcmp(back.data(), sdkBack.data(), back.size() * sizeof(float)) == 0,
             "u16 read gives the SDK's floats, bit for bit");
    }
    // Known codes for the latent range: the ends clamp, 0 sits at the middle code.
    const float pts[4] = {-5.0f, 0.0f, 5.0f, 0.5f};
    uint16_t q[4] = {};
    View v = view(Kind::UFixed16, q, sizeof q, 4, 2.0f / 65535.0f, -32768);
    expect(tensorio::write(v, pts, 4) == Status::Ok, "u16 points ok");
    expect(q[0] == 0 && q[1] == 32768 && q[2] == 65535, "u16 clamps both ends, 0 is code 32768");
    float r[4] = {};
    expect(tensorio::read(v, r, 4) == Status::Ok, "u16 points read ok");
    expect(std::fabs(r[3] - 0.5f) <= 1.0f / 65535.0f, "u16 round trip within half a step");
  }

  // UFIXED_POINT_8: one byte a value, scale 1/255 at offset 0.
  {
    const float src[5] = {0.0f, 0.5f, 1.0f, -0.2f, 2.0f};
    uint8_t q[5] = {};
    View v = view(Kind::UFixed8, q, sizeof q, 5, 1.0f / 255.0f, 0);
    expect(tensorio::write(v, src, 5) == Status::Ok, "u8 write ok");
    // 0.5 is 127, not 128: the float scale 1/255 makes the range 1.00000006, so 127.49999 rounds down
    // (the SDK's arithmetic, kept).
    expect(q[0] == 0 && q[1] == 127 && q[2] == 255 && q[3] == 0 && q[4] == 255, "u8 codes");
    uint8_t sdk[5] = {};
    sdkFloatToTfN(sdk, src, 0, 1.0f / 255.0f, 5);
    expect(std::memcmp(q, sdk, 5) == 0, "u8 write gives the SDK's codes");
    float back[5] = {};
    expect(tensorio::read(v, back, 5) == Status::Ok, "u8 read ok");
    expect(back[1] == (float)(127.0 * (double)(1.0f / 255.0f)), "u8 read 127 is 127 * scale");
  }

  // INT_32: the timestep, cast like writeNamedInput always did.
  {
    const float ts = 999.0f;
    int32_t buf = 0;
    View v = view(Kind::Int32, &buf, 4, 1);
    expect(tensorio::write(v, &ts, 1) == Status::Ok && buf == 999, "int32 timestep");
    float back = 0;
    expect(tensorio::read(v, &back, 1) == Status::Ok && back == 999.0f, "int32 read");
  }

  // The bug itself: a float count into a u16 buffer. Laid out with a canary after it, the blind
  // memcpy would have written 12 bytes past it; the guarded write stays inside.
  {
    std::vector<uint16_t> mem(6 + 6, 0x5A5A);  // 6 for the tensor, 6 canary
    const float src[6] = {0.1f, 0.2f, 0.3f, -0.1f, -0.2f, -0.3f};
    View v = view(Kind::UFixed16, mem.data(), 6 * 2, 6, 2.0f / 65535.0f, -32768);
    expect(tensorio::write(v, src, 6) == Status::Ok, "u16 write of 6");
    bool canary = true;
    for (size_t i = 6; i < mem.size(); ++i) canary = canary && mem[i] == 0x5A5A;
    expect(canary, "nothing written past the u16 buffer");
  }

  // Refusals: nothing is touched, and the log line says why.
  {
    uint16_t buf[8];
    for (auto &b : buf) b = 0x7777;
    const float src[8] = {};
    float dst[8];
    for (auto &d : dst) d = 7.0f;
    auto untouched = [&]() {
      bool ok = true;
      for (auto b : buf) ok = ok && b == 0x7777;
      for (auto d : dst) ok = ok && d == 7.0f;
      return ok;
    };
    char msg[256];

    // Wrong size: the graph holds 8, the request is 6 (a size this model was not built for).
    View v = view(Kind::UFixed16, buf, sizeof buf, 8, 1e-4f, 0);
    expect(tensorio::write(v, src, 6) == Status::CountMismatch, "count mismatch refused on write");
    expect(tensorio::read(v, dst, 6) == Status::CountMismatch, "count mismatch refused on read");
    tensorio::explain(Status::CountMismatch, v, 6, "sdxl vae decoder input", msg, sizeof msg);
    expect(std::strstr(msg, "sdxl vae decoder input") && std::strstr(msg, "8 elements") &&
               std::strstr(msg, "request 6"),
           "count log line");

    // A float tensor whose buffer is u16-sized: 8 floats need 32 bytes, it holds 16.
    View f = view(Kind::Float32, buf, sizeof buf, 8);
    expect(tensorio::write(f, src, 8) == Status::BufferTooSmall, "short float buffer refused on write");
    expect(tensorio::read(f, dst, 8) == Status::BufferTooSmall, "short float buffer refused on read");
    tensorio::explain(Status::BufferTooSmall, f, 8, "sdxl unet sample", msg, sizeof msg);
    expect(std::strstr(msg, "16 bytes") && std::strstr(msg, "need 32"), "buffer log line");

    // A u16 tensor one byte short.
    View s = view(Kind::UFixed16, buf, sizeof buf - 1, 8, 1e-4f, 0);
    expect(tensorio::write(s, src, 8) == Status::BufferTooSmall, "u16 one byte short refused");

    // A type it cannot convert (FLOAT_16 here): refused, the type named.
    View h = view(Kind::Other, buf, sizeof buf, 8);
    expect(tensorio::write(h, src, 8) == Status::Unsupported, "unsupported type refused on write");
    expect(tensorio::read(h, dst, 8) == Status::Unsupported, "unsupported type refused on read");
    tensorio::explain(Status::Unsupported, h, 8, "sdxl vae encoder input", msg, sizeof msg);
    expect(std::strstr(msg, "0x0216") != nullptr, "unsupported log line names the type");

    // A quantized tensor with no per-tensor scale/offset, or a NaN scale.
    View e = view(Kind::UFixed16, buf, sizeof buf, 8, 1e-4f, 0);
    e.scaleOffset = false;
    expect(tensorio::write(e, src, 8) == Status::BadEncoding, "per-axis encoding refused");
    View n = view(Kind::UFixed16, buf, sizeof buf, 8, std::nanf(""), 0);
    expect(tensorio::read(n, dst, 8) == Status::BadEncoding, "NaN scale refused");

    // No client buffer.
    View z = view(Kind::Float32, nullptr, 32, 8);
    expect(tensorio::write(z, src, 8) == Status::NoBuffer, "no buffer refused");

    expect(untouched(), "a refusal touches neither buffer");
  }

  // A zero scale (an input calibrated at a constant 0) behaves as the SDK did on the phone:
  // 0 and below give code 0, above gives the top code. Not refused.
  {
    const float src[3] = {0.0f, -1.0f, 1.0f};
    uint16_t q[3] = {1, 1, 1};
    View v = view(Kind::UFixed16, q, sizeof q, 3, 0.0f, 0);
    expect(tensorio::write(v, src, 3) == Status::Ok, "zero scale written");
    expect(q[0] == 0 && q[1] == 0 && q[2] == 65535, "zero scale codes");
  }

  // The values an encoding can hold (nightmare 065): SD 1.5 Swap's UNet output, and what has none.
  {
    uint16_t q[1];
    float lo = 0, hi = 0;
    View v = view(Kind::UFixed16, q, sizeof q, 1, 0.000136999879f, -34225);
    expect(tensorio::encodingRange(v, lo, hi) && std::fabs(lo + 4.6888f) < 1e-3f && std::fabs(hi - 4.2895f) < 1e-3f, "range of a 16-bit tensor");
    expect(!tensorio::encodingRange(view(Kind::Float32, q, 4, 1), lo, hi), "a float tensor shows none");
    v.scale = 0.0f;
    expect(!tensorio::encodingRange(v, lo, hi), "nor does a zero scale");
  }

  if (failures) {
    std::printf("tensor_io_test: %d FAILED\n", failures);
    return 1;
  }
  std::printf("tensor_io_test: all passed\n");
  return 0;
}

#ifndef TENSORIO_HPP
#define TENSORIO_HPP

// Float values into and out of a QNN tensor's client buffer, by the tensor's own data type.
//
// Why: on a chip whose NPU has no fp16 (8s Gen 3, 8s Gen 4 = soc 85) an SDXL UNet and VAE must
// take and give 16-bit integers. The SDXL VAE and plain SDXL UNet paths copied float32 blindly:
// elems * 4 bytes into a client buffer of elems * 2, a heap overrun on the input and an over-read
// on the output, with no error. Every path that writes or reads such a tensor goes through here.
//
// No QNN header is included, so backend/tests/tensor_io_test.cpp runs it on the PC. QnnModel.hpp
// fills a View from a Qnn_Tensor_t (ioView) and logs explain()'s line.
//
// The quantized arithmetic is QNN SampleApp's datautil::floatToTfN / tfNToFloat (DataUtil.cpp,
// QAIRT 2.49 and 2.50), the same expressions in the same order and precision, so a graph that
// went through the SDK functions before gets the same bytes now.

#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstring>

namespace tensorio {

enum class Kind { Float32, UFixed16, UFixed8, Int32, Other };

struct View {
  Kind kind = Kind::Other;
  unsigned rawType = 0;      // the QNN data type, for the log line only
  void *data = nullptr;      // the client buffer
  size_t bytes = 0;          // the client buffer's dataSize
  size_t elems = 0;          // product of the tensor's dimensions
  bool scaleOffset = false;  // per-tensor scale/offset encoding (read for UFixed kinds only)
  float scale = 0.0f;
  int32_t offset = 0;
};

enum class Status { Ok, CountMismatch, NoBuffer, BufferTooSmall, Unsupported, BadEncoding };

inline size_t bytesPerElement(Kind k) {
  switch (k) {
    case Kind::Float32: return 4;
    case Kind::UFixed16: return 2;
    case Kind::UFixed8: return 1;
    case Kind::Int32: return 4;
    default: return 0;
  }
}

inline const char *kindName(Kind k) {
  switch (k) {
    case Kind::Float32: return "FLOAT_32";
    case Kind::UFixed16: return "UFIXED_POINT_16";
    case Kind::UFixed8: return "UFIXED_POINT_8";
    case Kind::Int32: return "INT_32";
    default: return "other";
  }
}

// floatToTfN. `offset * scale` is a float product in the SDK too (int32 * float), widened after.
// The SDK assigns round()'s double to an int and clamps the int; on arm64 that conversion saturates
// and takes NaN to 0, which is what the clamp below does for every input, on any host.
template <typename Q>
inline void quantize(Q *out, const float *in, int32_t offset, float scale, size_t n) {
  const double trueBitWidthMax = std::pow(2, sizeof(Q) * 8) - 1;
  const double encodingMin = offset * scale;
  const double encodingMax = (trueBitWidthMax + offset) * scale;
  const double encodingRange = encodingMax - encodingMin;
  for (size_t i = 0; i < n; ++i) {
    const double r = std::round(trueBitWidthMax * (in[i] - encodingMin) / encodingRange);
    int q;
    if (!(r > 0))  // negative, zero, NaN (a zero scale gives 0/0)
      q = 0;
    else if (r >= trueBitWidthMax)
      q = (int)trueBitWidthMax;
    else
      q = (int)r;
    out[i] = static_cast<Q>(q);
  }
}

// tfNToFloat.
template <typename Q>
inline void dequantize(float *out, const Q *in, int32_t offset, float scale, size_t n) {
  const double offsetDouble = static_cast<double>(offset);
  for (size_t i = 0; i < n; ++i) {
    const double q = static_cast<double>(in[i]);
    out[i] = static_cast<double>((q + offsetDouble) * scale);
  }
}

// Everything that must hold before a single byte moves. `n` is the caller's value count.
inline Status check(const View &v, size_t n) {
  if (v.elems != n) return Status::CountMismatch;
  const size_t bpe = bytesPerElement(v.kind);
  if (bpe == 0) return Status::Unsupported;
  if (v.data == nullptr) return Status::NoBuffer;
  if (v.bytes < n * bpe) return Status::BufferTooSmall;
  if (v.kind == Kind::UFixed16 || v.kind == Kind::UFixed8) {
    // A zero scale is allowed (a constant input calibrated at 0): quantize() then gives what the
    // SDK gave on the phone (0 for 0 and below, the top code above).
    if (!v.scaleOffset || !std::isfinite(v.scale) || v.scale < 0) return Status::BadEncoding;
  }
  return Status::Ok;
}

// The values a quantized tensor can hold; false for one that is not (nightmare 065).
inline bool encodingRange(const View &v, float &lo, float &hi) {
  const double top = v.kind == Kind::UFixed16 ? 65535.0 : v.kind == Kind::UFixed8 ? 255.0 : 0.0;
  if (top == 0.0 || !v.scaleOffset || !std::isfinite(v.scale) || !(v.scale > 0)) return false;
  lo = (float)((double)v.offset * v.scale);
  hi = (float)((top + v.offset) * v.scale);
  return true;
}

inline Status write(const View &v, const float *src, size_t n) {
  const Status s = check(v, n);
  if (s != Status::Ok) return s;
  switch (v.kind) {
    case Kind::Float32:
      std::memcpy(v.data, src, n * sizeof(float));
      break;
    case Kind::UFixed16:
      quantize(static_cast<uint16_t *>(v.data), src, v.offset, v.scale, n);
      break;
    case Kind::UFixed8:
      quantize(static_cast<uint8_t *>(v.data), src, v.offset, v.scale, n);
      break;
    case Kind::Int32: {
      int32_t *dst = static_cast<int32_t *>(v.data);
      for (size_t i = 0; i < n; ++i) dst[i] = static_cast<int32_t>(src[i]);
      break;
    }
    default:
      return Status::Unsupported;
  }
  return Status::Ok;
}

inline Status read(const View &v, float *dst, size_t n) {
  const Status s = check(v, n);
  if (s != Status::Ok) return s;
  switch (v.kind) {
    case Kind::Float32:
      std::memcpy(dst, v.data, n * sizeof(float));
      break;
    case Kind::UFixed16:
      dequantize(dst, static_cast<const uint16_t *>(v.data), v.offset, v.scale, n);
      break;
    case Kind::UFixed8:
      dequantize(dst, static_cast<const uint8_t *>(v.data), v.offset, v.scale, n);
      break;
    case Kind::Int32: {
      const int32_t *src = static_cast<const int32_t *>(v.data);
      for (size_t i = 0; i < n; ++i) dst[i] = static_cast<float>(src[i]);
      break;
    }
    default:
      return Status::Unsupported;
  }
  return Status::Ok;
}

// The log line for a refusal, in the backend's wording ("<what>: ...").
inline void explain(Status s, const View &v, size_t n, const char *what, char *buf, size_t len) {
  switch (s) {
    case Status::Ok:
      std::snprintf(buf, len, "%s: ok", what);
      break;
    case Status::CountMismatch:
      std::snprintf(buf, len, "%s: the graph holds %zu elements, the request %zu", what, v.elems, n);
      break;
    case Status::NoBuffer:
      std::snprintf(buf, len, "%s: the tensor has no client buffer", what);
      break;
    case Status::BufferTooSmall:
      std::snprintf(buf, len, "%s: the %s buffer holds %zu bytes, %zu values need %zu", what,
                    kindName(v.kind), v.bytes, n, n * bytesPerElement(v.kind));
      break;
    case Status::Unsupported:
      std::snprintf(buf, len,
                    "%s: data type 0x%04x cannot be converted to or from float "
                    "(FLOAT_32, UFIXED_POINT_16, UFIXED_POINT_8 and INT_32 can)",
                    what, v.rawType);
      break;
    case Status::BadEncoding:
      std::snprintf(buf, len, "%s: the %s tensor has no per-tensor scale and offset (scale %g)",
                    what, kindName(v.kind), (double)v.scale);
      break;
  }
}

}  // namespace tensorio

#endif  // TENSORIO_HPP

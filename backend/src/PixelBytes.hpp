#ifndef PIXELBYTES_HPP
#define PIXELBYTES_HPP

#include <algorithm>
#include <cmath>
#include <cstdint>

// nightmare (E3-hostvideo-2): float pixels to 8 bits, rounded to the nearest value. A plain cast cuts the fraction off:
// v / 127.5 - 1 and back came out one level lower for 63 of the 256 values, so a picture darkened a little with every
// img2img or edit it went through, and every decoded picture was half a level dark on average.

// a value already on the 0..255 scale (NaN gives 0)
inline uint8_t byteFrom255(double v) {
  return v > 0.0 ? static_cast<uint8_t>(std::lround(std::min(v, 255.0))) : 0;
}

// a pixel in [-1, 1], RequestParser's pixel / 127.5 - 1
inline uint8_t byteFromSigned(double v) { return byteFrom255((v + 1.0) * 127.5); }

#endif  // PIXELBYTES_HPP

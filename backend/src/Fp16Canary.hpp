#ifndef FP16CANARY_HPP
#define FP16CANARY_HPP

#include <cstdio>
#include <filesystem>
#include <string>

#include "QnnRuntime.hpp"

// Asks the HTP whether it can load an fp16-stamped context, by PROVOKING the
// gate rather than reading it.
//
// Why this exists: there are three independent HTP gates
// (docs/DEVICE-SUPPORT.md §2). `--device_info` measures two of them -- VTCM and
// arch -- because `QnnDevice_getPlatformInfo` reports those. It cannot report
// the third. fp16 support is not in the platform info, and the required-feature
// list is not readable out of a context binary either, so *no* amount of
// reading predicts the failure
//
//     Request feature fp16 enable with value 1 unsupported
//
// which is what an SM8735 gives back after a ~1.3 GB download of a model built
// under QAIRT 2.49. Every 2.49 build carries that stamp; 2.28 builds do not.
//
// So we ship two tiny context binaries -- 54 KB built under 2.49, 31 KB built
// under 2.28 -- and try to load them. That is not a proxy for the gate, it IS
// the gate, exercised for kilobytes instead of a gigabyte, and it needs no list
// of unsupported devices, which is the thing nobody has.
//
// ⚠ The 2.28 canary is the CONTROL and is not optional. If BOTH fail, the probe
// is broken (missing libs, no HTP, an unpack that never happened) and the chip
// has told us nothing -- reporting "no fp16" there would warn every user off
// every model. A verification that cannot fail its own control has repeatedly
// reported the opposite of the truth in this project.
//
// ⚠ Both canaries are built `_min` (v68 / 2 MB VTCM) on purpose, so that the
// arch and VTCM gates cannot be what fails. Proving *load*, it does not prove a
// full ~1 GB model clears every other limit.
namespace fp16_canary {

// Loads one context binary and reports only whether the backend accepted it.
//
// Deliberately stops at context creation instead of calling
// qnn_runtime::initializeApp: that helper continues into performance-mode
// setup, and a failure there would be indistinguishable from the rejection we
// are trying to measure.
inline bool tryLoad(const std::string &path, const std::string &name) {
  using qnn::tools::sample_app::StatusCode;
  if (!std::filesystem::exists(path)) return false;

  auto app = qnn_runtime::createModel(path, name);
  if (!app) return false;
  if (StatusCode::SUCCESS != app->initialize()) return false;
  if (StatusCode::SUCCESS != app->initializeBackend()) return false;
  if (StatusCode::FAILURE != app->isDevicePropertySupported()) {
    if (StatusCode::SUCCESS != app->createDevice()) return false;
  }
  if (StatusCode::SUCCESS != app->initializeProfiling()) return false;
  if (StatusCode::SUCCESS != app->registerOpPackages()) return false;
  return StatusCode::SUCCESS == app->createFromBinary();
}

// Prints one line of JSON and returns an exit code. Single-line on purpose: a
// partial read cannot then look like a valid result.
inline int run(const std::string &lib_dir, const std::string &canary_dir) {
  if (lib_dir.empty() || canary_dir.empty()) {
    std::printf(
        "{\"ok\":false,\"error\":\"--fp16_probe requires --lib_dir and a "
        "canary dir\"}\n");
    return EXIT_FAILURE;
  }
  if (!qnn_runtime::init(lib_dir)) {
    std::printf("{\"ok\":false,\"error\":\"cannot init QNN runtime\"}\n");
    return EXIT_FAILURE;
  }

  const std::filesystem::path dir(canary_dir);
  // Load the CONTROL first. If the 2.28 canary cannot load, nothing after it
  // is interpretable, and saying so is the whole point of shipping a control.
  const bool c228 = tryLoad((dir / "canary_228.bin").string(), "canary228");
  const bool c249 = tryLoad((dir / "canary_249.bin").string(), "canary249");

  const char *verdict;
  if (!c228) {
    verdict = "\"inconclusive\"";  // control failed: the probe, not the chip
  } else {
    verdict = c249 ? "true" : "false";
  }

  std::printf(
      "{\"ok\":true,\"fp16\":%s,\"canary_249\":%s,\"canary_228\":%s}\n",
      verdict, c249 ? "true" : "false", c228 ? "true" : "false");
  std::fflush(stdout);

  // A failed control is a failed probe, so the caller can distinguish "measured
  // and the chip lacks fp16" from "could not measure" by exit code alone.
  return c228 ? EXIT_SUCCESS : EXIT_FAILURE;
}

}  // namespace fp16_canary

#endif  // FP16CANARY_HPP

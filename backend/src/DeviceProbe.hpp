#ifndef DEVICEPROBE_HPP
#define DEVICEPROBE_HPP

#include <cstdio>
#include <filesystem>
#include <string>

#include "DynamicLoadUtil.hpp"
#include "HTP/QnnHtpDevice.h"
#include "Logger.hpp"
#include "QnnDevice.h"
#include "SampleApp.hpp"

// Asks the HTP what it actually is, WITHOUT loading a model.
//
// Why this exists: the app inferred VTCM from `Build.SOC_MODEL` against a
// hand-maintained allowlist (`BackendService.SOC_HAS_8MB_VTCM`). Absence from
// that list is a guess, not a measurement, so a chip with the full 8 MB that
// nobody had added silently received the `_min` build and ran ~2.5x slower
// forever -- no error, nothing on screen, and no way for anyone to notice.
// `QnnDevice_getPlatformInfo` reports the real `vtcmSize` and `arch` before a
// single byte of a ~1 GB archive is downloaded.
//
// ⚠ This answers VTCM and arch ONLY. There are THREE independent HTP gates
// (docs/DEVICE-SUPPORT.md §2) and **fp16 is not exposed here** -- a context can
// still be rejected with `Request feature fp16 enable with value 1 unsupported`
// after this probe has reported everything as fine. Do not present a successful
// probe to the user as "this model will work".
namespace device_probe {

// Prints one line of JSON to stdout and returns an exit code. Kotlin parses
// stdout; the JSON is single-line so a partial read cannot look like a valid
// result.
inline int run(const std::string &lib_dir) {
  using namespace qnn::tools;

  if (lib_dir.empty()) {
    std::printf("{\"ok\":false,\"error\":\"--device_info requires --lib_dir\"}\n");
    return EXIT_FAILURE;
  }

  const std::string backendPath =
      (std::filesystem::path(lib_dir) / "libQnnHtp.so").string();

  sample_app::QnnFunctionPointers funcs{};
  void *backendHandle = nullptr;
  // ⚠ The empty modelPath is deliberate and safe: DynamicLoadUtil.cpp only
  // touches it when loadModelLib is true. That is precisely what makes a probe
  // possible on a phone with no model installed at all.
  if (dynamicloadutil::getQnnFunctionPointers(backendPath, "", &funcs,
                                              &backendHandle,
                                              /*loadModelLib=*/false,
                                              nullptr) !=
      dynamicloadutil::StatusCode::SUCCESS) {
    std::printf("{\"ok\":false,\"error\":\"cannot load backend\"}\n");
    return EXIT_FAILURE;
  }

  if (nullptr == funcs.qnnInterface.deviceGetPlatformInfo) {
    std::printf("{\"ok\":false,\"error\":\"backend exposes no "
                "deviceGetPlatformInfo\"}\n");
    return EXIT_FAILURE;
  }

  const QnnDevice_PlatformInfo_t *info = nullptr;
  Qnn_ErrorHandle_t err =
      funcs.qnnInterface.deviceGetPlatformInfo(nullptr, &info);
  if (QNN_SUCCESS != err || nullptr == info) {
    std::printf("{\"ok\":false,\"error\":\"getPlatformInfo failed\",\"code\":%llu}\n",
                static_cast<unsigned long long>(err));
    return EXIT_FAILURE;
  }
  if (QNN_DEVICE_PLATFORM_INFO_VERSION_1 != info->version) {
    std::printf("{\"ok\":false,\"error\":\"unexpected platformInfo version\"}\n");
    if (funcs.qnnInterface.deviceFreePlatformInfo)
      funcs.qnnInterface.deviceFreePlatformInfo(nullptr, info);
    return EXIT_FAILURE;
  }

  // Report EVERY hardware device rather than just the first. On the phones we
  // have seen there is one, but the API is a list and silently reading [0]
  // would be an assumption we cannot check from here.
  std::printf("{\"ok\":true,\"devices\":[");
  const QnnDevice_PlatformInfoV1_t &v1 = info->v1;
  uint32_t printed = 0;
  for (uint32_t i = 0; i < v1.numHwDevices; i++) {
    const QnnDevice_HardwareDeviceInfo_t &hw = v1.hwDevices[i];
    if (QNN_DEVICE_HARDWARE_DEVICE_INFO_VERSION_1 != hw.version) continue;
    const auto *ext = reinterpret_cast<const QnnHtpDevice_DeviceInfoExtension_t *>(
        hw.v1.deviceInfoExtension);
    if (nullptr == ext) continue;
    // Off-chip devices carry no onChipDevice union member; reading it would be
    // reading another member of the union.
    if (QNN_HTP_DEVICE_TYPE_ON_CHIP != ext->devType) continue;

    const QnnHtpDevice_OnChipDeviceInfoExtension_t &chip = ext->onChipDevice;
    if (printed++) std::printf(",");
    // vtcmSize is documented as megabytes; arch is the bare V-number (68/73/79).
    std::printf(
        "{\"device_id\":%u,\"vtcm_mb\":%zu,\"soc_model\":%u,\"arch\":%d,"
        "\"signed_pd\":%s,\"dlbc\":%s}",
        hw.v1.deviceId, chip.vtcmSize, chip.socModel,
        static_cast<int>(chip.arch), chip.signedPdSupport ? "true" : "false",
        chip.dlbcSupport ? "true" : "false");
  }
  std::printf("]}\n");
  std::fflush(stdout);

  if (funcs.qnnInterface.deviceFreePlatformInfo)
    funcs.qnnInterface.deviceFreePlatformInfo(nullptr, info);

  // No on-chip device found is a FAILURE, not an empty success: the caller must
  // be able to tell "measured, and there is nothing" from "could not measure",
  // because only the second one should fall back to the SoC allowlist.
  return printed > 0 ? EXIT_SUCCESS : EXIT_FAILURE;
}

}  // namespace device_probe

#endif  // DEVICEPROBE_HPP

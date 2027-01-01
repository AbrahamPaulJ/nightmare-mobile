"""For a test build on the software GPU only: ML Drift takes it for the chip named in NM_GPU, with the extensions in NM_EXT beside its own, and so picks that
chip's kernels. It shows whether those kernels calculate right, never whether that chip's driver builds them or how fast they are.  disguise.py <ml_drift folder>"""
import pathlib, sys
root = pathlib.Path(sys.argv[1])
def edit(name, pairs, top=''):
    p = root / name; s = p.read_text()
    for a, b in pairs:
        assert s.count(a) == 1, (name, a, s.count(a)); s = s.replace(a, b)
    p.write_text(top + s)
edit('cl/cl_device.cc', [
('  GetGpuInfoFromDeviceDescription(gpu_description, GpuApi::kOpenCl, &info);', '''  if (const char* taken = getenv("NM_GPU")) gpu_description = taken;
  GetGpuInfoFromDeviceDescription(gpu_description, GpuApi::kOpenCl, &info);
  printf("taken for \\"%s\\": Mali %d (G78 %d, G710 %d, G715 %d, G925 %d), AMD %d (Xclipse %d), PowerVR %d, Adreno %d\\n", gpu_description.c_str(), info.IsMali(),
         info.IsMali() && info.mali_info.gpu_version == MaliGpu::kG78, info.IsMali() && info.mali_info.gpu_version == MaliGpu::kG710,
         info.IsMali() && info.mali_info.gpu_version == MaliGpu::kG715, info.IsMali() && info.mali_info.gpu_version == MaliGpu::kG925,
         info.IsAMD(), info.IsAMD() && info.amd_info.IsXclipse(), info.IsPowerVR(), info.IsAdreno());'''),
('  const std::vector<std::string> unsupported_extensions =\n      GetUnsupportedExtensions();', '''  if (const char* more = getenv("NM_EXT")) {
    const std::vector<std::string> added = absl::StrSplit(more, ' ');
    for (const std::string& e : added) {
      auto& all = info.opencl_info.extensions;
      if (e == "-khr_dot") all.erase(std::remove(all.begin(), all.end(), "cl_khr_integer_dot_product"), all.end());
      else if (!e.empty()) all.push_back(e);
    }
  }
  const std::vector<std::string> unsupported_extensions =
      GetUnsupportedExtensions();'''),
], '#include <algorithm>\n#include <cstdio>\n#include <cstdlib>\n')
# The one function of Arm's own that the 8-bit kernels call, in plain OpenCL: a dot product of four small numbers, added to a sum.
edit('common/kernels/conv_generic.cc', [
('''             "cl_arm_integer_dot_product_accumulate_int8 : enable\\n";''', '''             "cl_arm_integer_dot_product_accumulate_int8 : enable\\n"
             "int __attribute__((overloadable)) arm_dot_acc(char4 a, char4 b, int c) { int4 m = convert_int4(a) * convert_int4(b); "
             "return c + m.x + m.y + m.z + m.w; }\\n";'''),
])

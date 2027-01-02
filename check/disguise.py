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
# The software GPU has no fast products of four small numbers, so without this every chip would get the 32-bit kernels. The functions of both extensions in
# plain OpenCL, each program that calls one is named, and NM_BAD=1 forgets one of the four products: the check must notice that.
edit('cl/cl_device.cc', [
('  if (info.SupportsExtension("cl_khr_integer_dot_product")) {\n', '  if (info.SupportsExtension("cl_khr_integer_dot_product") && !getenv("NM_GPU")) {  // this asks the real device\n')])
edit('cl/cl_program.cc', [
('      return "-cl-std=CL2.0";', '      return getenv("NM_GPU") ? "-cl-std=CL3.0" : "-cl-std=CL2.0";  // the software GPU has no 2.0'),
('      return "-cl-uniform-work-group-size";', '      return getenv("NM_GPU") ? "" : "-cl-uniform-work-group-size";  // nor this'),
("""  const char* source = code.c_str();

  cl_program program = clCreateProgramWithSource(context.context(), 1, &source,
""", """  std::string whole = code;
  for (const char* f : {"arm_dot_acc", "dot_4x8packed_ss_int", "dot_4x8packed_uu_uint", "dot_acc_sat_4x8packed_su_int"}) {
    if (!getenv("NM_GPU") || code.find(f) == std::string::npos) continue;
    printf("8-bit program: %s\\n", f);
    const std::string last = getenv("NM_BAD") ? "0" : "m.w";
    const std::string sum = "m.x + m.y + m.z + " + last;
    if (whole.size() == code.size()) whole =
        "int nm_arm(char4 a, char4 b, int c) { int4 m = convert_int4(a) * convert_int4(b); return c + " + sum + "; }\\n"
        "int nm_ss(uint a, uint b) { int4 m = convert_int4(as_char4(a)) * convert_int4(as_char4(b)); return " + sum + "; }\\n"
        "uint nm_uu(uint a, uint b) { uint4 m = convert_uint4(as_uchar4(a)) * convert_uint4(as_uchar4(b)); return " + sum + "; }\\n"
        "int nm_su(uint a, uint b, int c) { int4 m = convert_int4(as_char4(a)) * convert_int4(as_uchar4(b)); return add_sat(c, " + sum + "); }\\n"
        "#define arm_dot_acc nm_arm\\n#define dot_4x8packed_ss_int nm_ss\\n#define dot_4x8packed_uu_uint nm_uu\\n"
        "#define dot_acc_sat_4x8packed_su_int nm_su\\n" + code;
  }
  if (getenv("NM_ROOT"))  // another fault, in every way of calculating: roots a tenth too large
    for (const char* f : {"sqrt", "native_sqrt", "rsqrt", "native_rsqrt", "half_rsqrt"}) whole = "#define " + std::string(f) + "(x) (1.1f * " + f + "(x))\\n" + whole;
  const char* source = whole.c_str();

  cl_program program = clCreateProgramWithSource(context.context(), 1, &source,
"""),
], '#include <cstdio>\n#include <cstdlib>\n#include <string>\n')

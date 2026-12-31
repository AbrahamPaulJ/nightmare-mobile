// dit/325: the engine asks the GPU about fast attention BEFORE it takes any GPU memory, as it does when it plans a picture. A pretend driver
// says it is the Adreno 660 of a Snapdragon 888, and like it refuses subgroups in a program built without -cl-std. The real ggml-opencl.cpp runs.
#define CL_TARGET_OPENCL_VERSION 300
#include <CL/cl.h>
#include <cstdio>
#include <cstring>
#include <map>
#include <string>
#include <vector>
#include "ggml.h"
#include "ggml-backend.h"
#include "ggml-opencl.h"
static std::map<cl_program, std::string> src; static size_t next_id = 0x1000; static int good = 0, bad = 0, buffers = 0;
static void* id() { return (void*)(next_id += 16); }
static cl_int text(const char* s, size_t n, void* v, size_t* r) { if (r) *r = strlen(s) + 1; if (v) { snprintf((char*)v, n, "%s", s); } return CL_SUCCESS; }
template <class T> static cl_int num(T x, size_t n, void* v, size_t* r) { if (r) *r = sizeof x; if (v) { memset(v, 0, n); memcpy(v, &x, n < sizeof x ? n : sizeof x); } return CL_SUCCESS; }
extern "C" {
cl_int clGetPlatformIDs(cl_uint n, cl_platform_id* p, cl_uint* c) { if (p && n) p[0] = (cl_platform_id)0x10; if (c) *c = 1; return CL_SUCCESS; }
cl_int clGetPlatformInfo(cl_platform_id, cl_platform_info w, size_t n, void* v, size_t* r) { return text(w == CL_PLATFORM_VERSION ? "OpenCL 2.0 QUALCOMM build" : "QUALCOMM Snapdragon(TM)", n, v, r); }
cl_int clGetDeviceIDs(cl_platform_id, cl_device_type, cl_uint n, cl_device_id* d, cl_uint* c) { if (d && n) d[0] = (cl_device_id)0x20; if (c) *c = 1; return CL_SUCCESS; }
cl_int clGetDeviceInfo(cl_device_id, cl_device_info w, size_t n, void* v, size_t* r) {
    switch (w) {
        case CL_DEVICE_NAME: return text("QUALCOMM Adreno(TM)", n, v, r);
        case CL_DEVICE_VERSION: return text("OpenCL 2.0 Adreno(TM) 660", n, v, r);
        case CL_DEVICE_OPENCL_C_VERSION: return text("OpenCL C 2.0 Adreno(TM) 660", n, v, r);
        case CL_DRIVER_VERSION: return text("OpenCL 2.0 QUALCOMM build: commit #0 Compiler E031.38.01.08", n, v, r);
        case CL_DEVICE_EXTENSIONS: return text("cl_khr_fp16 cl_khr_subgroups cl_qcom_reqd_sub_group_size cl_qcom_subgroup_shuffle", n, v, r);
        case CL_DEVICE_TYPE: return num<cl_device_type>(CL_DEVICE_TYPE_GPU, n, v, r);
        case CL_DEVICE_MEM_BASE_ADDR_ALIGN: return num<cl_uint>(1024, n, v, r);
        case CL_DEVICE_GLOBAL_MEM_SIZE: return num<cl_ulong>(3679ull << 20, n, v, r);
        case CL_DEVICE_MAX_MEM_ALLOC_SIZE: return num<cl_ulong>(919ull << 20, n, v, r);
        case CL_DEVICE_MAX_WORK_GROUP_SIZE: return num<size_t>(1024, n, v, r);
        case CL_DEVICE_IMAGE_MAX_BUFFER_SIZE: return num<size_t>(134217728, n, v, r);
        case CL_DEVICE_IMAGE2D_MAX_WIDTH: case CL_DEVICE_IMAGE2D_MAX_HEIGHT: return num<size_t>(16384, n, v, r);
        default: return num<cl_ulong>(0, n, v, r);
    }
}
cl_context clCreateContext(const cl_context_properties*, cl_uint, const cl_device_id*, void(CL_CALLBACK*)(const char*, const void*, size_t, void*), void*, cl_int* e) { if (e) *e = 0; return (cl_context)id(); }
cl_command_queue clCreateCommandQueue(cl_context, cl_device_id, cl_command_queue_properties, cl_int* e) { if (e) *e = 0; return (cl_command_queue)id(); }
cl_mem clCreateBuffer(cl_context, cl_mem_flags, size_t, void*, cl_int* e) { ++buffers; if (e) *e = 0; return (cl_mem)id(); }
cl_program clCreateProgramWithSource(cl_context, cl_uint, const char** s, const size_t* n, cl_int* e) { cl_program p = (cl_program)id(); src[p] = std::string(s[0], n[0]); if (e) *e = 0; return p; }
cl_int clBuildProgram(cl_program p, cl_uint, const cl_device_id*, const char* o, void(CL_CALLBACK*)(cl_program, void*), void*) {
    const bool sub = src[p].find("cl_khr_subgroups : enable") != std::string::npos, std2 = strstr(o, "-cl-std=CL2.0") != nullptr;
    printf("a program is built%s, options:%s\n", sub ? " that needs subgroups" : "", o);
    if (sub && !std2) { ++bad; return CL_BUILD_PROGRAM_FAILURE; }
    good += sub; return CL_SUCCESS;
}
cl_int clGetProgramBuildInfo(cl_program, cl_device_id, cl_program_build_info, size_t n, void* v, size_t* r) { return text("unsupported OpenCL extension 'cl_khr_subgroups'", n, v, r); }
cl_int clReleaseProgram(cl_program) { return CL_SUCCESS; }
cl_kernel clCreateKernel(cl_program, const char*, cl_int* e) { if (e) *e = 0; return (cl_kernel)id(); }
cl_int clReleaseKernel(cl_kernel) { return CL_SUCCESS; }
cl_int clGetKernelWorkGroupInfo(cl_kernel, cl_device_id, cl_kernel_work_group_info, size_t n, void* v, size_t* r) { return num<cl_ulong>(1024, n, v, r); }
cl_int clFinish(cl_command_queue) { return CL_SUCCESS; }
}
int main() {
    setvbuf(stdout, nullptr, _IONBF, 0);
    ggml_backend_reg_t reg = ggml_backend_opencl_reg();
    if (!reg || ggml_backend_reg_dev_count(reg) != 1) { printf("the pretend GPU was not taken\n"); return 3; }
    ggml_backend_t be = ggml_backend_dev_init(ggml_backend_reg_dev_get(reg, 0), nullptr);
    if (!be) { printf("the pretend GPU did not start\n"); return 3; }
    ggml_context* c = ggml_init({1 << 20, nullptr, true});  // shapes only, no memory
    ggml_tensor* q = ggml_new_tensor_4d(c, GGML_TYPE_F32, 128, 1536, 24, 1);  // Klein's attention at 512x512
    ggml_tensor* k = ggml_new_tensor_4d(c, GGML_TYPE_F16, 128, 1536, 24, 1);
    ggml_tensor* v = ggml_new_tensor_4d(c, GGML_TYPE_F16, 128, 1536, 24, 1);
    const bool first = ggml_backend_supports_op(be, ggml_flash_attn_ext(c, q, k, v, nullptr, 1.f / 11.3137f, 0, 0));
    const bool again = ggml_backend_supports_op(be, ggml_flash_attn_ext(c, q, k, v, nullptr, 1.f / 11.3137f, 0, 0));
    printf("fast attention before any memory is taken: %s, asked again: %s; its program built %d, refused %d\n", first ? "yes" : "NO", again ? "yes" : "NO", good, bad);
    if (good + bad == 0) { printf("the kernel was not built at all: this test could not look\n"); return 3; }
    return first && again && bad == 0 ? 0 : 1;
}

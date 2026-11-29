# Fetch pinned Khronos OpenCL headers and generate an unversioned link-time stub
# for libOpenCL.so matching Android's vendor library SONAME ("libOpenCL.so").
# The stub is never packaged into the APK (excluded in app/build.gradle.kts), so
# libggml-opencl.so binds to /vendor/lib64/libOpenCL.so at runtime only when present.
FetchContent_Declare(opencl_headers
    URL https://codeload.github.com/KhronosGroup/OpenCL-Headers/tar.gz/refs/tags/v2026.05.29
    URL_HASH SHA256=d9e6c48357de5002da11ce45de600e0c3ffe6ab4f628a3b9fe2b38603161658a
)
FetchContent_MakeAvailable(opencl_headers)

set(_bi_opencl_dir "${CMAKE_CURRENT_BINARY_DIR}/opencl-stub")
file(MAKE_DIRECTORY "${_bi_opencl_dir}")
file(WRITE "${_bi_opencl_dir}/opencl_stub.c" [=[
#define BI_CL_STUB(name) __attribute__((visibility("default"))) int name(void) { return -1; }
BI_CL_STUB(clBuildProgram)
BI_CL_STUB(clCompileProgram)
BI_CL_STUB(clCreateBuffer)
BI_CL_STUB(clCreateBufferWithProperties)
BI_CL_STUB(clCreateCommandQueue)
BI_CL_STUB(clCreateCommandQueueWithProperties)
BI_CL_STUB(clCreateContext)
BI_CL_STUB(clCreateImage)
BI_CL_STUB(clCreateImageWithProperties)
BI_CL_STUB(clCreateKernel)
BI_CL_STUB(clCreateProgramWithBinary)
BI_CL_STUB(clCreateProgramWithSource)
BI_CL_STUB(clCreateSubBuffer)
BI_CL_STUB(clEnqueueBarrierWithWaitList)
BI_CL_STUB(clEnqueueCopyBuffer)
BI_CL_STUB(clEnqueueFillBuffer)
BI_CL_STUB(clEnqueueMapBuffer)
BI_CL_STUB(clEnqueueMarkerWithWaitList)
BI_CL_STUB(clEnqueueNDRangeKernel)
BI_CL_STUB(clEnqueueReadBuffer)
BI_CL_STUB(clEnqueueUnmapMemObject)
BI_CL_STUB(clEnqueueWriteBuffer)
BI_CL_STUB(clFinish)
BI_CL_STUB(clFlush)
BI_CL_STUB(clGetDeviceIDs)
BI_CL_STUB(clGetDeviceInfo)
BI_CL_STUB(clGetEventProfilingInfo)
BI_CL_STUB(clGetExtensionFunctionAddress)
BI_CL_STUB(clGetExtensionFunctionAddressForPlatform)
BI_CL_STUB(clGetKernelInfo)
BI_CL_STUB(clGetKernelSubGroupInfo)
BI_CL_STUB(clGetKernelWorkGroupInfo)
BI_CL_STUB(clGetPlatformIDs)
BI_CL_STUB(clGetPlatformInfo)
BI_CL_STUB(clGetProgramBuildInfo)
BI_CL_STUB(clGetProgramInfo)
BI_CL_STUB(clLinkProgram)
BI_CL_STUB(clReleaseCommandQueue)
BI_CL_STUB(clReleaseContext)
BI_CL_STUB(clReleaseEvent)
BI_CL_STUB(clReleaseKernel)
BI_CL_STUB(clReleaseMemObject)
BI_CL_STUB(clReleaseProgram)
BI_CL_STUB(clRetainCommandQueue)
BI_CL_STUB(clRetainContext)
BI_CL_STUB(clSetKernelArg)
BI_CL_STUB(clUnloadCompiler)
BI_CL_STUB(clUnloadPlatformCompiler)
BI_CL_STUB(clWaitForEvents)
]=])

add_library(opencl_stub SHARED "${_bi_opencl_dir}/opencl_stub.c")
set_target_properties(opencl_stub PROPERTIES
    OUTPUT_NAME "OpenCL"
    VERSION ""
    SOVERSION ""
    NO_SONAME OFF
    LIBRARY_OUTPUT_DIRECTORY "${_bi_opencl_dir}"
    RUNTIME_OUTPUT_DIRECTORY "${_bi_opencl_dir}"
)

set(OpenCL_INCLUDE_DIR "${opencl_headers_SOURCE_DIR}" CACHE PATH "Pinned OpenCL headers" FORCE)
set(OpenCL_INCLUDE_DIRS "${opencl_headers_SOURCE_DIR}")
set(OpenCL_LIBRARY "${_bi_opencl_dir}/libOpenCL.so" CACHE FILEPATH "Unversioned Android OpenCL link stub" FORCE)
set(OpenCL_LIBRARIES "${OpenCL_LIBRARY}")
set(OpenCL_FOUND TRUE)
